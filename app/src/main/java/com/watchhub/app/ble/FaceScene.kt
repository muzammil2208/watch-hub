package com.watchhub.app.ble

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.watchhub.app.ble.FaceBuilder.Out
import com.watchhub.app.ble.FaceBuilder.Pics
import com.watchhub.app.ble.FaceBuilder.Refs
import com.watchhub.app.ble.FaceBuilder.SIZE
import java.time.LocalDateTime
import java.util.IdentityHashMap

/** The watch's codes for live values, as used in Nothing's own faces. */
object FaceSource {
    const val HOUR = 0x07
    const val HOUR_HAND = 0x0a
    const val MINUTE = 0x0b
    const val MINUTE_HAND = 0x0e
    const val SECOND = 0x0f
    const val SECOND_HAND = 0x12
    const val AM_PM = 0x13
    const val MONTH = 0x16
    const val DAY = 0x17
    const val WEEKDAY = 0x18
    const val STEPS = 0x19
    const val CALORIES = 0x1e
    const val BATTERY = 0x24
    const val HEART = 0x31a

    /** Percent of the day's goal. */
    const val CALORIES_GOAL = 0x26
    const val STAND_GOAL = 0x49
    const val EXERCISE_GOAL = 0x6c
}

/** Something on a face. Parts are drawn in order, first at the back. */
sealed interface FacePart

/** One of [count] pictures, chosen by [source] (0: always the first). */
class FacePicture(
    val x: Int, val y: Int, val source: Int = 0, val top: Int = 0, val count: Int = 1, val alpha: Boolean = true,
    val full: Boolean = false, val make: (Int) -> Bitmap,
) : FacePart

/** A two-digit number from ten digit pictures. */
class FaceNumber(val x: Int, val y: Int, val source: Int, val digits: List<Bitmap>) : FacePart

enum class FaceAlign(val code: Int) { LEFT(0x09), CENTRE(0x0a), RIGHT(0x0b) }

/** A live value inside a box. [glyphs] is ten digits and a comma. */
class FaceValue(
    val x: Int, val y: Int, val w: Int, val h: Int, val source: Int, val glyphs: List<Bitmap>, val align: FaceAlign = FaceAlign.CENTRE,
) : FacePart

/** A clock hand pointing up, turned around the middle of the screen. [pivotX], [pivotY]: that middle, in the picture. */
class FaceHand(val source: Int, val picture: Bitmap, val pivotX: Int, val pivotY: Int) : FacePart

/** A ring that fills clockwise with a 0 to 100 value. Angles are in degrees from 12 o'clock. */
class FaceRing(val radius: Int, val width: Int, val color: Int, val source: Int, val from: Int = 0, val to: Int = 360) : FacePart

/** A complete face: the normal screen and the always-on one. */
class FaceScene(val name: String, val about: String, val main: List<FacePart>, val still: List<FacePart>) {

    /** How [parts] look at [t], with sample values. */
    fun render(t: LocalDateTime, parts: List<FacePart> = main): Bitmap {
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        val mid = SIZE / 2f
        for (p in parts) when (p) {
            is FacePicture -> {
                val i = when (p.source) {
                    0 -> 0
                    FaceSource.MINUTE -> t.minute
                    FaceSource.WEEKDAY -> t.dayOfWeek.value % 7
                    else -> continue // AM and PM only show in 12-hour time
                }
                c.drawBitmap(p.make(i), p.x.toFloat(), p.y.toFloat(), null)
            }
            is FaceNumber -> {
                val v = when (p.source) {
                    FaceSource.HOUR -> t.hour
                    FaceSource.MINUTE -> t.minute
                    FaceSource.SECOND -> t.second
                    FaceSource.MONTH -> t.monthValue
                    else -> t.dayOfMonth
                }
                var x = p.x
                for (ch in "%02d".format(java.util.Locale.ROOT, v)) p.digits[ch - '0'].let { c.drawBitmap(it, x.toFloat(), p.y.toFloat(), null); x += it.width }
            }
            is FaceValue -> {
                val g = sample(p.source).map { if (it == ',') p.glyphs[10] else p.glyphs[it - '0'] }
                val w = g.sumOf { it.width }
                var x = when (p.align) { FaceAlign.LEFT -> p.x; FaceAlign.CENTRE -> p.x + (p.w - w) / 2; FaceAlign.RIGHT -> p.x + p.w - w }
                for (d in g) { c.drawBitmap(d, x.toFloat(), p.y.toFloat(), null); x += d.width }
            }
            is FaceHand -> {
                val angle = when (p.source) {
                    FaceSource.HOUR_HAND -> (t.hour % 12 + t.minute / 60f) * 30
                    FaceSource.MINUTE_HAND -> t.minute * 6f
                    else -> t.second * 6f
                }
                c.save()
                c.rotate(angle, mid, mid)
                c.drawBitmap(p.picture, mid - p.pivotX, mid - p.pivotY, Paint(Paint.FILTER_BITMAP_FLAG))
                c.restore()
            }
            is FaceRing -> {
                val r = p.radius - p.width / 2f
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = p.width.toFloat(); color = p.color }
                val share = when (p.source) { FaceSource.CALORIES_GOAL -> 0.78f; FaceSource.EXERCISE_GOAL -> 0.55f; FaceSource.STAND_GOAL -> 0.66f; else -> 0.8f }
                c.drawArc(RectF(mid - r, mid - r, mid + r, mid + r), p.from - 90f, (p.to - p.from) * share, false, paint)
            }
        }
        return b
    }

    private fun sample(source: Int) = when (source) {
        FaceSource.STEPS -> "6,240"
        FaceSource.CALORIES -> "356"
        FaceSource.BATTERY -> "80"
        FaceSource.HEART -> "72"
        else -> "0"
    }

    /** The face as a file the watch accepts. */
    fun build(): ByteArray = with(FaceBuilder) {
        val pics = Pics()
        val now = LocalDateTime.of(2026, 1, 6, 10, 9, 36) // Tuesday, 10:09:36, hands apart
        val used = IdentityHashMap<List<Bitmap>, IntRange>()
        fun digits(l: List<Bitmap>) = used.getOrPut(l) { pics.add(l, true) }

        /** Stores a screen's pictures now; the result writes its records once the offsets are known. */
        fun prepare(parts: List<FacePart>): Out.(Refs) -> Unit {
            val shot = pics.add(listOf(Bitmap.createScaledBitmap(render(now, parts), PREVIEW, PREVIEW, true)), false)
            val writers = parts.map<FacePart, Out.(Refs) -> Unit> { p ->
                when (p) {
                    is FacePicture -> {
                        // One at a time: sixty full-screen pictures wouldn't fit in memory together.
                        val s = pics.list.size
                        for (i in 0 until p.count) pics.add(listOf(p.make(i)), p.alpha)
                        val r = s until pics.list.size;
                        { refs ->
                            rec(0x30) {
                                geo(refs, p.x, p.y, if (p.full) SIZE else 0, if (p.full) SIZE else 0, p.source, p.top, r)
                                if (p.source == FaceSource.AM_PM) rec(0x02) { u8(1, 0x14, 1, 0, 0, 0) } // only in 12-hour time
                            }
                        }
                    }
                    is FaceNumber -> {
                        val r = digits(p.digits)
                        val top = if (p.source == FaceSource.HOUR) 0 else 60;
                        { refs -> rec(0x60) { geo(refs, p.x, p.y, 0, 0, p.source, top, r); rec(0x40) { u8(0x82) } } }
                    }
                    is FaceValue -> {
                        val r = digits(p.glyphs)
                        val big = p.source == FaceSource.STEPS || p.source == FaceSource.CALORIES;
                        { refs ->
                            rec(0x68) {
                                rec(0x48) { u16(p.x, p.y, p.w, p.h); u8(p.align.code); raw(ByteArray(12)) }
                                rec(0x60) {
                                    geo(refs, 0, 0, 0x8000, 0, p.source, 0, if (big) r else r.first..r.first + 9)
                                    rec(0x40) { u8(if (big) 5 else 3) }
                                }
                            }
                        }
                    }
                    is FaceHand -> {
                        val r = pics.add(listOf(p.picture), true);
                        { refs ->
                            rec(0x70) {
                                geo(refs, SIZE / 2 - p.pivotX, SIZE / 2 - p.pivotY, 0, 0, p.source, 60, r)
                                rec(0x05) { u8(1); u16(p.pivotX, p.pivotY) }
                            }
                        }
                    }
                    is FaceRing -> { _ ->
                        rec(0x81) {
                            rec(0x01) {
                                u16(SIZE / 2 - p.radius, SIZE / 2 - p.radius, p.radius * 2, p.radius * 2)
                                u8(Color.red(p.color), Color.green(p.color), Color.blue(p.color), 1, 0xff)
                                u16(p.source); u8(0xa0, 0x86, 0x01, 0, 0)
                            }
                            rec(0x5b) { u32(0); u32(100); u16(p.from * 10, p.to * 10, p.width); u8(1, 0, 0xa8) }
                        }
                    }
                }
            }
            return { refs -> thumb(refs, shot); writers.forEach { it(refs) } }
        }

        val a = prepare(main)
        val b = prepare(still)
        assemble(name, pics) { refs ->
            rec(0x21) { rec(0x86) { raw(name.asciiName(63).copyOf(64)) }; a(refs) }
            rec(0x22) { b(refs) }
        }
    }
}
