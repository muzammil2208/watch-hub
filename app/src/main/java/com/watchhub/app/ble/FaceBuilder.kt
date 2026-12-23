package com.watchhub.app.ble

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.watchhub.app.ui.DOT_GLYPHS
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import kotlin.math.max

/** How the time is laid out. */
enum class FaceLayout(val label: String) { LINE("One line"), STACK("Stacked") }

enum class FaceFont(val label: String) { DOTS("Dots"), LIGHT("Light"), BOLD("Bold"), MONO("Mono") }

enum class FaceBackground(val label: String) { BLACK("Black"), GRID("Dot grid"), RINGS("Rings"), GLOW("Glow"), PHOTO("Photo") }

/** Live values a face can show: [source] is the watch's code for it. */
enum class FaceData(val label: String, val caption: String, val source: Int, val sample: String) {
    STEPS("Steps", "STEPS", 0x19, "6,240"),
    HEART("Heart rate", "BPM", 0x31a, "72"),
    CALORIES("Calories", "KCAL", 0x1e, "356"),
    BATTERY("Battery", "BATTERY", 0x24, "80"),
    OXYGEN("Blood oxygen", "SPO2", 0x31b, "98"),
}

data class FaceDesign(
    val name: String = "My face",
    val layout: FaceLayout = FaceLayout.LINE,
    val font: FaceFont = FaceFont.DOTS,
    val background: FaceBackground = FaceBackground.BLACK,
    val photo: Bitmap? = null,
    /** How much a photo is darkened, 0 to 0.8, so the time stays readable. */
    val dim: Float = 0.35f,
    val ink: Int = Color.WHITE,
    val accent: Int = Color.rgb(0xD7, 0x19, 0x20),
    val showDate: Boolean = true,
    /** Up to three, in order. */
    val data: List<FaceData> = listOf(FaceData.STEPS, FaceData.HEART, FaceData.BATTERY),
)

/**
 * Builds Watch Pro 2 face files from a [FaceDesign].
 *
 * File: 36-byte header, layout table, pictures, header again. The header holds a CRC32 (start 0, no
 * final inversion) of everything from byte 4 to the pictures, a 1, the name (15 bytes), a flag byte
 * (8 = has an always-on section), the end of the pictures, their total size, and their CRC32.
 * The table is nested records (tag, length u16, value); pictures are LZ4 blocks (see [FacePreview]).
 */
object FaceBuilder {
    const val SIZE = 466
    internal const val PREVIEW = 270

    // ---------- drawing ----------

    /** Where everything goes, shared by the preview and the file. */
    private class Plan(d: FaceDesign) {
        val stack = d.layout == FaceLayout.STACK
        /** One time digit, including the gap to the next one. */
        val digitW = if (d.font == FaceFont.DOTS) (if (stack) 114 else 78) else if (stack) 108 else 80
        val digitH = if (d.font == FaceFont.DOTS) (if (stack) 133 else 91) else if (stack) 136 else 112
        val gap = if (d.font == FaceFont.DOTS) digitW / 6 else 0
        val colonW = if (d.font == FaceFont.DOTS) digitW / 2 else 34
        val hourX = if (stack) (SIZE - 2 * digitW + gap) / 2 else (SIZE - 4 * digitW - colonW + gap) / 2
        val hourY = if (stack) 92 else (if (d.data.isEmpty()) 180 else 158) + (112 - digitH) / 2
        val minuteX = if (stack) hourX else hourX + 2 * digitW + colonW
        val minuteY = if (stack) hourY + digitH + 14 else hourY
        val smallW = if (stack) 17 else 20
        val smallH = if (stack) 24 else 28
        val dateY = if (stack) 48 else 108
        val dateX = (SIZE - 6 * 20 - 8) / 2
        val ampmY = if (stack) minuteY + digitH + 8 else hourY + 112 + 4
        val ampmX = if (stack) SIZE - 96 else SIZE / 2 - 22

        /** Centre x and top y of each value; its caption sits underneath. */
        fun slot(i: Int, n: Int): Pair<Int, Int> =
            if (stack) listOf(60 to 212, 406 to 212, 233 to 388)[i]
            else when (n) {
                1 -> 233 to 332
                2 -> (if (i == 0) 158 else 308) to 326
                else -> listOf(112 to 316, 233 to 346, 354 to 316)[i]
            }
    }

    private fun paint(d: FaceDesign, h: Int, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        typeface = when (d.font) {
            FaceFont.LIGHT -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            FaceFont.BOLD -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            else -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        textAlign = Paint.Align.CENTER
        textSize = 100f
        val r = Rect()
        getTextBounds("0", 0, 1, r)
        textSize = 100f * h * 0.96f / r.height()
    }

    /** One character, centred in a cell. */
    private fun glyph(c: Canvas, d: FaceDesign, ch: Char, x: Float, y: Float, w: Int, h: Int, color: Int) {
        if (d.font == FaceFont.DOTS) {
            val g = DOT_GLYPHS[ch.uppercaseChar()] ?: return
            val s = h / 7f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            for ((r, line) in g.withIndex()) for ((k, v) in line.withIndex()) if (v == '#') c.drawCircle(x + (k + 0.5f) * s, y + (r + 0.5f) * s, s * 0.44f, p)
            return
        }
        val p = paint(d, h, color)
        val wide = p.measureText(ch.toString())
        if (wide > w) p.textScaleX = w * 0.96f / wide
        val r = Rect()
        p.getTextBounds("0", 0, 1, r)
        c.drawText(ch.toString(), x + w / 2f, y + h * 0.02f - r.top, p)
    }

    private fun cell(d: FaceDesign, ch: Char, w: Int, h: Int, color: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { glyph(Canvas(it), d, ch, 0f, 0f, w, h, color) }

    private fun word(d: FaceDesign, s: String, cellW: Int, h: Int, color: Int): Bitmap =
        Bitmap.createBitmap(cellW * s.length, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            s.forEachIndexed { i, ch -> glyph(c, d, ch, (i * cellW).toFloat(), 0f, cellW, h, color) }
        }

    /** Everything that never changes: background, colon and captions. */
    private fun backdrop(d: FaceDesign): Bitmap {
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        when (d.background) {
            FaceBackground.BLACK -> {}
            FaceBackground.GRID -> {
                p.color = Color.rgb(42, 42, 44)
                for (x in 17 until SIZE step 18) for (y in 17 until SIZE step 18) c.drawCircle(x.toFloat(), y.toFloat(), 2f, p)
            }
            FaceBackground.RINGS -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2f
                p.color = Color.rgb(44, 44, 46)
                for (r in 60..228 step 28) c.drawCircle(SIZE / 2f, SIZE / 2f, r.toFloat(), p)
                p.color = d.accent
                p.strokeWidth = 4f
                c.drawArc(RectF(5f, 5f, SIZE - 5f, SIZE - 5f), -90f, 60f, false, p)
            }
            FaceBackground.GLOW -> {
                p.shader = LinearGradient(0f, SIZE * 0.45f, 0f, SIZE.toFloat(), Color.BLACK, d.accent, Shader.TileMode.CLAMP)
                p.alpha = 170
                c.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), p)
            }
            FaceBackground.PHOTO -> d.photo?.let { ph ->
                val side = minOf(ph.width, ph.height)
                val src = Rect((ph.width - side) / 2, (ph.height - side) / 2, (ph.width + side) / 2, (ph.height + side) / 2)
                c.drawBitmap(ph, src, Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
                c.drawColor(Color.argb((d.dim.coerceIn(0f, 0.8f) * 255).toInt(), 0, 0, 0))
            }
        }
        val plan = Plan(d)
        if (!plan.stack) colon(c, d, plan, d.accent)
        val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, Color.red(d.ink), Color.green(d.ink), Color.blue(d.ink))
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = if (plan.stack) 14f else 16f
            letterSpacing = 0.08f
            textAlign = Paint.Align.CENTER
        }
        val shown = d.data.take(3)
        shown.forEachIndexed { i, v -> plan.slot(i, shown.size).let { (x, y) -> c.drawText(v.caption, x.toFloat(), y + plan.smallH + 20f, cap) } }
        return b
    }

    private fun colon(c: Canvas, d: FaceDesign, plan: Plan, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val x = plan.minuteX - plan.colonW / 2f - plan.gap / 2f
        val r = if (d.font == FaceFont.DOTS) plan.digitH / 7f * 0.44f else plan.digitH * 0.055f
        for (f in listOf(0.32f, 0.68f)) c.drawCircle(x, plan.hourY + plan.digitH * f, r, p)
    }

    private val DAYS = listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")

    /** The face as it will look, with the time [t] and sample values. */
    fun render(d: FaceDesign, t: LocalDateTime): Bitmap {
        val plan = Plan(d)
        val b = backdrop(d)
        val c = Canvas(b)
        fun time(s: String, x: Int, y: Int) = s.forEachIndexed { i, ch -> glyph(c, d, ch, (x + i * plan.digitW).toFloat(), y.toFloat(), plan.digitW - plan.gap, plan.digitH, d.ink) }
        time("%02d".format(t.hour), plan.hourX, plan.hourY)
        time("%02d".format(t.minute), plan.minuteX, plan.minuteY)
        if (d.showDate) {
            c.drawBitmap(word(d, DAYS[t.dayOfWeek.value % 7], 20, 24, d.accent), plan.dateX.toFloat(), plan.dateY.toFloat(), null)
            c.drawBitmap(word(d, "%02d".format(t.dayOfMonth), 20, 24, d.ink), plan.dateX + 78f, plan.dateY.toFloat(), null)
        }
        val shown = d.data.take(3)
        shown.forEachIndexed { i, v ->
            val (x, y) = plan.slot(i, shown.size)
            val w = v.sample.sumOf { if (it == ',') plan.smallW / 2 else plan.smallW }
            var cx = x - w / 2
            for (ch in v.sample) {
                val cw = if (ch == ',') plan.smallW / 2 else plan.smallW
                glyph(c, d, ch, cx.toFloat(), y.toFloat(), cw, plan.smallH, d.ink)
                cx += cw
            }
        }
        return b
    }

    // ---------- file ----------

    internal class Pic(val bytes: ByteArray)

    /** Little-endian bytes. */
    internal class Out {
        val o = ByteArrayOutputStream()
        fun u8(vararg v: Int) = apply { v.forEach { o.write(it) } }
        fun u16(vararg v: Int) = apply { v.forEach { o.write(it and 255); o.write(it shr 8 and 255) } }
        fun u32(v: Int) = apply { for (s in 0..24 step 8) o.write(v shr s and 255) }
        fun raw(b: ByteArray) = apply { o.write(b) }
        fun rec(tag: Int, body: Out.() -> Unit) = apply { val b = Out().apply(body).o.toByteArray(); u8(tag); u16(b.size); raw(b) }
    }

    /** Hands out picture numbers while the table is written; offsets are filled in on the second pass. */
    internal class Pics {
        val list = mutableListOf<Pic>()
        fun add(b: List<Bitmap>, alpha: Boolean): IntRange { val s = list.size; b.forEach { list += Pic(picture(it, alpha)) }; return s until list.size }
    }

    /** Where each picture ends up in the file. */
    internal class Refs(private val pics: Pics, start: Int) {
        private var at = start
        private val offset = pics.list.map { p -> at.also { at += p.bytes.size } }
        fun write(o: Out, r: IntRange) {
            val sizes = r.map { pics.list[it].bytes.size }
            if (sizes.any { it > 0xffff }) { check(sizes.size == 1) { "A picture in a set is too big" }; o.u8(0x01); o.u16(1); o.u32(offset[r.first]) }
            else { o.u8(0x61); o.u16(sizes.size); o.u32(offset[r.first]); o.u16(*sizes.toIntArray()) }
        }
    }

    internal fun Out.geo(refs: Refs, x: Int, y: Int, w: Int, h: Int, src: Int, top: Int, r: IntRange) = rec(0x01) {
        u16(x, y, w, h); u8(0, 0, 0, 0, 0); u16(src, top); u8(0); refs.write(this, r)
    }

    internal fun Out.thumb(refs: Refs, r: IntRange) = rec(0x28) { rec(0x08) { u8(0, 0, 0, 0, 0); refs.write(this, r) } }

    /** Puts a face file together. [table] writes the layout; it runs twice, first only to learn its size. */
    internal fun assemble(name: String, pics: Pics, table: Out.(Refs) -> Unit): ByteArray {
        fun bytes(start: Int) = Refs(pics, start).let { r -> Out().rec(0x20) { table(r) }.o.toByteArray() }
        val first = 36 + bytes(0).size
        val t = bytes(first)
        check(first == 36 + t.size)
        val body = ByteArrayOutputStream().apply { pics.list.forEach { write(it.bytes) } }.toByteArray()
        val rest = Out().u32(1).raw(name.asciiName(14).copyOf(15)).u8(8).u32(first + body.size).u32(body.size).u32(crc(body)).o.toByteArray()
        val header = Out().u32(crc(rest + t)).raw(rest).o.toByteArray()
        return header + t + body + header
    }

    fun build(d: FaceDesign): ByteArray {
        require(d.background != FaceBackground.PHOTO || d.photo != null) { "Choose a photo first" }
        val pics = Pics()
        val now = LocalDateTime.of(2026, 1, 6, 10, 12) // Tuesday, 10:12
        val plan = Plan(d)
        val digits = ('0'..'9').toList()
        val smallCells = digits.map { cell(d, it, plan.smallW, plan.smallH, d.ink) }
        val dimInk = Color.rgb(150, 150, 152)

        val preview = pics.add(listOf(Bitmap.createScaledBitmap(render(d, now), PREVIEW, PREVIEW, true)), false)
        val back = pics.add(listOf(backdrop(d)), false)
        val big = pics.add(digits.map { timeCell(d, it, plan, d.ink) }, true)
        val ampm = pics.add(listOf(word(d, "AM", 22, 22, d.accent), word(d, "PM", 22, 22, d.accent)), true)
        val days = if (d.showDate) pics.add(DAYS.map { word(d, it, 20, 24, d.accent) }, true) else null
        val dayNum = if (d.showDate) pics.add(digits.map { cell(d, it, 20, 24, d.ink) }, true) else null
        // Values up to 999 use ten pictures; bigger ones an eleventh, the thousands comma.
        val shown = d.data.take(3)
        val small = if (shown.isNotEmpty()) pics.add(smallCells + cell(d, ',', plan.smallW / 2, plan.smallH, d.ink), true) else null

        // Always-on screen: only the time, in grey on black, so few pixels are lit.
        val still = d.copy(background = FaceBackground.BLACK, data = emptyList(), showDate = false, ink = dimInk, accent = dimInk)
        val stillPlan = Plan(d)
        val stillBack = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).also { val c = Canvas(it); c.drawColor(Color.BLACK); if (!stillPlan.stack) colon(c, d, stillPlan, dimInk) }
        val stillShot = stillBack.copy(Bitmap.Config.ARGB_8888, true).also { b ->
            val c = Canvas(b)
            for ((i, ch) in "10".withIndex()) c.drawBitmap(timeCell(still, ch, plan, dimInk), (plan.hourX + i * plan.digitW).toFloat(), plan.hourY.toFloat(), null)
            for ((i, ch) in "12".withIndex()) c.drawBitmap(timeCell(still, ch, plan, dimInk), (plan.minuteX + i * plan.digitW).toFloat(), plan.minuteY.toFloat(), null)
        }
        val preview2 = pics.add(listOf(Bitmap.createScaledBitmap(stillShot, PREVIEW, PREVIEW, true)), false)
        val back2 = pics.add(listOf(stillBack), false)
        val big2 = pics.add(digits.map { timeCell(still, it, plan, dimInk) }, true)

        return assemble(d.name, pics) { refs ->
            fun Out.still(r: IntRange) = rec(0x30) { geo(refs, 0, 0, SIZE, SIZE, 0, 0, r) }
            fun Out.twoDigits(x: Int, y: Int, src: Int, top: Int, r: IntRange) = rec(0x60) { geo(refs, x, y, 0, 0, src, top, r); rec(0x40) { u8(0x82) } }
            fun Out.time(r: IntRange) { twoDigits(plan.hourX, plan.hourY, 0x07, 0, r); twoDigits(plan.minuteX, plan.minuteY, 0x0b, 60, r) }
            rec(0x21) {
                rec(0x86) { raw(d.name.asciiName(63).copyOf(64)) }
                thumb(refs, preview)
                still(back)
                time(big)
                // Only while the watch uses 12-hour time.
                rec(0x30) { geo(refs, plan.ampmX, plan.ampmY, 0, 0, 0x13, 0, ampm); rec(0x02) { u8(1, 0x14, 1, 0, 0, 0) } }
                if (days != null && dayNum != null) {
                    rec(0x30) { geo(refs, plan.dateX, plan.dateY, 0, 0, 0x18, 7, days) }
                    twoDigits(plan.dateX + 78, plan.dateY, 0x17, 60, dayNum)
                }
                if (small != null) shown.forEachIndexed { i, v ->
                    val (x, y) = plan.slot(i, shown.size)
                    val thousands = v == FaceData.STEPS || v == FaceData.CALORIES
                    val w = 118
                    // A box that centres what is inside it.
                    rec(0x68) {
                        rec(0x48) { u16(x - w / 2, y, w, plan.smallH); u8(0x0a); raw(ByteArray(12)) }
                        rec(0x60) {
                            geo(refs, 0, 0, 0x8000, 0, v.source, 0, if (thousands) small else small.first..small.first + 9)
                            rec(0x40) { u8(if (thousands) 5 else 3) }
                        }
                    }
                }
            }
            rec(0x22) { thumb(refs, preview2); still(back2); time(big2) }
        }
    }

    private fun timeCell(d: FaceDesign, ch: Char, plan: Plan, color: Int): Bitmap =
        Bitmap.createBitmap(plan.digitW, plan.digitH, Bitmap.Config.ARGB_8888).also { glyph(Canvas(it), d, ch, 0f, 0f, plan.digitW - plan.gap, plan.digitH, color) }

    internal fun String.asciiName(max: Int): ByteArray = filter { it.code in 32..126 }.trim().ifEmpty { "My face" }.take(max).toByteArray(Charsets.US_ASCII)

    /** CRC32 with a zero start value and no final inversion. */
    private fun crc(b: ByteArray): Int {
        var c = 0
        for (x in b) c = CRC[(c xor x.toInt()) and 255] xor (c ushr 8)
        return c
    }

    private val CRC = IntArray(256) { i -> var c = i; repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }; c }

    /** 8-byte picture header (format, size, length) and LZ4 pixels: RGB565, plus an alpha byte if [alpha]. */
    private fun picture(b: Bitmap, alpha: Boolean): ByteArray {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val raw = ByteArray(px.size * if (alpha) 3 else 2)
        var i = 0
        for (p in px) {
            val v = (Color.red(p) shr 3 shl 11) or (Color.green(p) shr 2 shl 5) or (Color.blue(p) shr 3)
            raw[i++] = v.toByte()
            raw[i++] = (v shr 8).toByte()
            if (alpha) raw[i++] = Color.alpha(p).toByte()
        }
        val z = lz4(raw)
        val size = (b.width shl 2) or (b.height shl 13)
        return ByteBuffer.allocate(8 + z.size).order(ByteOrder.LITTLE_ENDIAN)
            .put((if (alpha) 5 else 4).toByte()).put(size.toByte()).put((size shr 8).toByte()).put((size shr 16).toByte())
            .putInt(z.size).put(z).array()
    }

    /** LZ4 block compression (greedy). The last 5 bytes are literals and no match starts in the last 12. */
    fun lz4(s: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(s.size / 2)
        val table = IntArray(1 shl 14) { -1 }
        fun at(i: Int) = (s[i].toInt() and 255) or (s[i + 1].toInt() and 255 shl 8) or (s[i + 2].toInt() and 255 shl 16) or (s[i + 3].toInt() shl 24)
        fun long(n: Int) { var k = n - 15; while (k >= 255) { out.write(255); k -= 255 }; out.write(k) }
        var anchor = 0
        var i = 0
        while (i < s.size - 12) {
            val v = at(i)
            val h = (v * -1640531535) ushr 18
            val m = table[h]
            table[h] = i
            if (m < 0 || i - m > 65535 || at(m) != v) { i++; continue }
            var n = 4
            while (i + n < s.size - 5 && s[m + n] == s[i + n]) n++
            val lit = i - anchor
            out.write((minOf(lit, 15) shl 4) or minOf(n - 4, 15))
            if (lit >= 15) long(lit)
            out.write(s, anchor, lit)
            out.write(i - m and 255)
            out.write(i - m shr 8)
            if (n - 4 >= 15) long(n - 4)
            i += n
            anchor = i
        }
        val lit = max(0, s.size - anchor)
        out.write(minOf(lit, 15) shl 4)
        if (lit >= 15) long(lit)
        out.write(s, anchor, lit)
        return out.toByteArray()
    }
}
