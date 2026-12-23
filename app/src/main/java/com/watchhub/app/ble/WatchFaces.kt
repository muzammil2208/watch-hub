package com.watchhub.app.ble

/** The watch's installed faces: [ids] in carousel order, [current] = index of the face shown. */
data class WatchFaceList(val current: Int, val ids: List<Int>, val max: Int) {
    /** The watch says 7, but refuses a seventh face (code 0a): it holds one fewer. */
    val room get() = ids.size < max - 1

    companion object {
        /** Layout: 01, current index, count, max slots, then 4 bytes per face (id, 01, 00, 00). */
        fun parse(p: ByteArray): WatchFaceList? {
            if (p.size < 4) return null
            val count = p[2].toInt() and 0xff
            if (p.size < 4 + count * 4) return null
            val ids = (0 until count).map { p[4 + it * 4].toInt() and 0xff }
            return WatchFaceList(p[1].toInt() and 0xff, ids, p[3].toInt() and 0xff)
        }
    }
}

/** A face file kept in Watch Hub, ready to install. */
data class SavedFace(val file: java.io.File, val name: String, val size: Long)

/** Face files kept on this phone (never in the app's source: faces from Nothing X are Nothing's designs). */
class FaceLibrary(context: android.content.Context) {
    private val dir = java.io.File(context.applicationContext.filesDir, "watchfaces").apply { mkdirs() }

    fun list(): List<SavedFace> = dir.listFiles { f -> f.isFile && f.length() > 0 }.orEmpty()
        .sortedBy { it.name }.map { SavedFace(it, it.nameWithoutExtension, it.length()) }

    fun add(name: String, bytes: ByteArray): SavedFace {
        val safe = name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Face" }
        var f = java.io.File(dir, "$safe.bin")
        var n = 2
        while (f.exists()) f = java.io.File(dir, "$safe $n.bin").also { n++ }
        f.writeBytes(bytes)
        return SavedFace(f, f.nameWithoutExtension, f.length())
    }

    fun delete(face: SavedFace) { face.file.delete() }
}

/** One widget slot: [id] says which widget, [variant] its style (usually 0). */
data class WidgetSlot(val id: Int, val variant: Int = 0)

/** One swipe page of widgets (up to 3). [layout] is kept as the watch sent it. */
data class WidgetPage(val layout: Int, val slots: List<WidgetSlot>)

/**
 * The watch's widget pages. Format (ffff/906d, reply ffff/a06d):
 * 01, 01, page count, then per page: layout, slot count, then per slot: id, variant.
 */
data class WidgetLayout(val head: Int, val pages: List<WidgetPage>) {
    fun encode(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(0x01); out.write(head); out.write(pages.size)
        for (p in pages) {
            out.write(p.layout); out.write(p.slots.size)
            for (s in p.slots) { out.write(s.id); out.write(s.variant) }
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_PER_PAGE = 3

        fun parse(b: ByteArray): WidgetLayout? {
            if (b.size < 3 || b[0].toInt() != 1) return null
            val n = b[2].toInt() and 0xff
            var i = 3
            val pages = mutableListOf<WidgetPage>()
            repeat(n) {
                if (i + 2 > b.size) return null
                val layout = b[i].toInt() and 0xff
                val count = b[i + 1].toInt() and 0xff
                i += 2
                if (i + count * 2 > b.size) return null
                pages += WidgetPage(layout, (0 until count).map { k -> WidgetSlot(b[i + k * 2].toInt() and 0xff, b[i + k * 2 + 1].toInt() and 0xff) })
                i += count * 2
            }
            return WidgetLayout(b[1].toInt() and 0xff, pages)
        }
    }
}

/** Quick replies the watch offers (ffff/9073): 01, count, then per reply: number, length u16 LE, UTF-8 text. */
object QuickReplies {
    const val MAX = 10
    const val MAX_BYTES = 60

    fun parse(b: ByteArray): List<String>? {
        if (b.size < 2 || b[0].toInt() != 1) return null
        val n = b[1].toInt() and 0xff
        var i = 2
        val out = mutableListOf<String>()
        repeat(n) {
            if (i + 3 > b.size) return null
            val len = (b[i + 1].toInt() and 0xff) or ((b[i + 2].toInt() and 0xff) shl 8)
            if (i + 3 + len > b.size) return null
            out += String(b, i + 3, len, Charsets.UTF_8)
            i += 3 + len
        }
        return out
    }

    fun encode(list: List<String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val l = list.take(MAX)
        out.write(0x01); out.write(l.size)
        l.forEachIndexed { k, t ->
            val bytes = WatchFeatures.utf8Truncated(t, MAX_BYTES)
            out.write(k + 1); out.write(bytes.size and 0xff); out.write(bytes.size shr 8); out.write(bytes)
        }
        return out.toByteArray()
    }
}

/**
 * Face file pictures: LZ4 blocks of raw pixels. Each picture has an 8-byte header:
 * format (4 = RGB565, 5 = RGB565 with alpha), 24-bit size (width = bits 2..12, height = bits 13..23),
 * then the compressed length (LE). Every face carries a 270x270 RGB565 preview.
 */
object FacePreview {
    private val cache = android.util.LruCache<String, android.graphics.Bitmap>(12)

    fun load(file: java.io.File): android.graphics.Bitmap? {
        val key = file.path + file.length()
        cache.get(key)?.let { return it }
        val bmp = runCatching { decode(file.readBytes()) }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    fun decode(b: ByteArray): android.graphics.Bitmap? {
        var o = 36
        while (o < b.size - 8) {
            if (b[o].toInt() == 4) {
                val v = (b[o + 1].toInt() and 0xff) or ((b[o + 2].toInt() and 0xff) shl 8) or ((b[o + 3].toInt() and 0xff) shl 16)
                val w = (v shr 2) and 0x7ff
                val h = v shr 13
                val len = (b[o + 4].toInt() and 0xff) or ((b[o + 5].toInt() and 0xff) shl 8) or
                    ((b[o + 6].toInt() and 0xff) shl 16) or ((b[o + 7].toInt() and 0xff) shl 24)
                if (w == 270 && h == 270 && len in 9 until b.size - o) {
                    val px = lz4(b, o + 8, o + 8 + len, w * h * 2)
                    if (px != null) {
                        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.RGB_565)
                        bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px)) // RGB565, little-endian, as Android stores it
                        return bmp
                    }
                }
            }
            o++
        }
        return null
    }

    /** LZ4 block decompression of src[start, end) into exactly [size] bytes, or null. */
    private fun lz4(src: ByteArray, start: Int, end: Int, size: Int): ByteArray? {
        val out = ByteArray(size)
        var i = start
        var n = 0
        while (i < end) {
            val t = src[i++].toInt() and 0xff
            var ll = t ushr 4
            if (ll == 15) while (true) { val x = src[i++].toInt() and 0xff; ll += x; if (x != 255) break }
            if (n + ll > size || i + ll > end) return null
            System.arraycopy(src, i, out, n, ll); i += ll; n += ll
            if (i >= end) break
            val off = (src[i].toInt() and 0xff) or ((src[i + 1].toInt() and 0xff) shl 8); i += 2
            if (off == 0 || off > n) return null
            var ml = t and 15
            if (ml == 15) while (true) { val x = src[i++].toInt() and 0xff; ml += x; if (x != 255) break }
            ml += 4
            if (n + ml > size) return null
            repeat(ml) { out[n] = out[n - off]; n++ }
        }
        return if (n == size) out else null
    }
}

/** Which saved face file each watch face id came from, so the app can show its preview. */
class FaceIds(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_face_ids", android.content.Context.MODE_PRIVATE)

    init {
        // The watch reports only ids. These are the ids Nothing X gives its own faces.
        val e = prefs.edit()
        KNOWN.forEach { (id, name) -> if (!prefs.contains(id.toString())) e.putString(id.toString(), name) }
        e.apply()
    }

    fun name(id: Int): String? = prefs.getString(id.toString(), null)
    fun set(id: Int, name: String) = prefs.edit().putString(id.toString(), name).apply()

    private companion object {
        val KNOWN = mapOf(19 to "SlopeTime", 24 to "Multifunction", 26 to "Radar Sweep", 108 to "SportPulse", 119 to "InfoHub")
    }
}
