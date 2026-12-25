package com.watchhub.app.ble

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import com.watchhub.app.ble.FaceBuilder.SIZE
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Watch Hub's own ready-made faces, drawn in code. */
object FaceGallery {
    /** Name, one line about it, and how to make it. Making one draws every digit, so do it off the main thread. */
    class Entry(val name: String, val about: String, val make: () -> FaceScene)

    val all: List<Entry> = listOf(
        entry("Incline", "Ember rail · day/month, steps and pulse") { slope(false) },
        entry("Switchback", "Ice blue diagonal · day/month, steps and pulse") { slope(true) },
        entry("Lagoon", "Dive markers · day/month, steps and pulse") { classic(false) },
        entry("Gilt", "Roman dial · day/month, steps, pulse and power") { classic(true) },
        entry("Traverse", "Field dial with an orange sweep and battery arc", ::traverse),
        entry("Vector", "Oversized time with three live instruments", ::vector),
        entry("Pelagic", "Ocean dial with luminous hands and a minute scale", ::pelagic),
        entry("Ember", "Red night display with running seconds", ::ember),
        entry("Pace", "Training arcs, pulse and daily steps", ::pace),
        entry("Meridian", "Floating hour markers and a coral sweep", ::meridian),
        entry("Relay", "Split time with a battery gauge", ::relay),
        entry("Orbit", "Planets tell the time around a glowing sun", ::orbit),
        entry("Regent", "Dress watch with real hands and a date window", ::regent),
        entry("Duo", "Giant hours over giant minutes", ::duo),
        entry("Terminal", "A green screen that prints your day", ::terminal),
        entry("Neon Drive", "Retro sun over a neon grid", ::neon),
        entry("Spiral", "Sixty dots light up through the hour", ::spiral),
        entry("Rings", "Calories, exercise and standing goals", ::rings),
        entry("Alpine", "Moonrise over the mountains", ::alpine),
    )

    private fun entry(name: String, about: String, parts: () -> Pair<List<FacePart>, List<FacePart>>) =
        Entry(name, about) {
            val (main, still) = parts()
            val ambient = if (still.any { it is FaceHand }) still + ambientTime(name) else still
            FaceScene(name, about, main, ambient)
        }

    // ---------- drawing helpers ----------

    private const val MID = SIZE / 2f
    private val GREY = Color.rgb(150, 150, 152)
    private val DAYS = listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")

    private fun rgb(hex: Int) = hex or (0xff shl 24)
    private fun ink(color: Int, alpha: Int = Color.alpha(color)) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.alpha = alpha }
    private fun line(color: Int, width: Float) = ink(color).apply { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND }

    private fun picture(w: Int, h: Int, draw: Canvas.() -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).draw() }

    /** A full-screen background, drawn once. */
    private fun backdrop(draw: Canvas.() -> Unit = {}): FacePicture {
        val b = picture(SIZE, SIZE) { drawColor(Color.BLACK); draw() }
        return FacePicture(0, 0, alpha = false, full = true) { b }
    }

    /** x and y at [angle] degrees clockwise from 12 o'clock, [r] from the middle. */
    private fun at(angle: Float, r: Float): Pair<Float, Float> = (angle * PI / 180).let { MID + r * sin(it).toFloat() to MID - r * cos(it).toFloat() }

    private class Font(family: String, style: Int = Typeface.NORMAL, val skew: Float = 0f) { val face: Typeface = Typeface.create(family, style) }

    private val LIGHT = Font("sans-serif-light")
    private val THIN = Font("sans-serif-thin")
    private val BLACK = Font("sans-serif-black")
    private val MONO = Font("monospace", Typeface.BOLD)
    private val HEAVY = Font("sans-serif-condensed", Typeface.BOLD)
    private val SLANT = Font("sans-serif-black", skew = -0.18f)

    /** One character in a [w] x [h] cell, digits filling its height. */
    private fun cell(ch: Char, w: Int, h: Int, font: Font, paint: Paint): Bitmap = picture(w, h) {
        val p = Paint(paint).apply { typeface = font.face; textSize = 100f; textAlign = Paint.Align.CENTER }
        val r = Rect()
        p.getTextBounds("0", 0, 1, r)
        p.textSize = 100f * h * 0.94f / r.height()
        val wide = p.measureText(if (ch.isDigit()) "0" else ch.toString()) + h * 0.94f * -font.skew
        if (ch.isDigit() && wide > w) p.textScaleX = w * 0.97f / wide
        p.textSkewX = font.skew
        p.getTextBounds("0", 0, 1, r)
        drawText(ch.toString(), w / 2f + h * font.skew / 2f, h * 0.03f - r.top, p)
    }

    private fun digits(w: Int, h: Int, font: Font, paint: Paint) = ('0'..'9').map { cell(it, w, h, font, paint) }
    /** Ten digits and the thousands comma. */
    private fun values(w: Int, h: Int, font: Font, color: Int) = digits(w, h, font, ink(color)) + picture(w / 2, h) {
        // Digits fill the cell, so the comma has no room below them: a clear slant instead of a dot and tail.
        drawLine(w / 4f + h * 0.05f, h * 0.80f, w / 4f - h * 0.05f, h * 0.93f, line(color, h * 0.12f))
    }

    private fun word(s: String, w: Int, h: Int, font: Font, color: Int): Bitmap = picture(w, h) { text(s, w / 2f, h * 0.86f, h.toFloat(), font, color, maxWidth = w.toFloat()) }

    private fun Canvas.text(
        s: String, x: Float, y: Float, size: Float, font: Font, color: Int, align: Paint.Align = Paint.Align.CENTER, spacing: Float = 0f, maxWidth: Float = 0f,
    ) {
        val p = ink(color).apply { typeface = font.face; textSize = size; textAlign = align; letterSpacing = spacing }
        val wide = p.measureText(s)
        if (maxWidth > 0 && wide > maxWidth) p.textScaleX = maxWidth / wide
        drawText(s, x, y, p)
    }

    private fun weekday(x: Int, y: Int, w: Int, h: Int, font: Font, color: Int): FacePicture {
        val all = DAYS.map { word(it, w, h, font, color) }
        return FacePicture(x, y, FaceSource.WEEKDAY, 7, 7) { all[it] }
    }

    private fun amPm(x: Int, y: Int, w: Int, h: Int, font: Font, color: Int): FacePicture {
        val all = listOf("AM", "PM").map { word(it, w, h, font, color) }
        return FacePicture(x, y, FaceSource.AM_PM, 0, 2) { all[it] }
    }

    /** A hand [w] wide reaching [reach] above the middle and [tail] below it. */
    private fun hand(source: Int, w: Int, reach: Int, tail: Int, draw: Canvas.() -> Unit) = FaceHand(source, picture(w, reach + tail, draw), w / 2, reach)

    private fun Canvas.stars(n: Int, seed: Int, maxY: Int = SIZE) {
        val r = Random(seed)
        repeat(n) { drawCircle(r.nextInt(SIZE).toFloat(), r.nextInt(maxY).toFloat(), 0.7f + r.nextFloat() * 1.3f, ink(Color.WHITE, 50 + r.nextInt(170))) }
    }

    /** Draw last so neither hand can hide a digit. Follow the lower opening of each diagonal dial. */
    private fun ambientTime(name: String): List<FacePart> {
        val center = when (name) {
            "Incline" -> 295
            "Switchback" -> 171
            else -> SIZE / 2
        }
        val y = if (center == SIZE / 2) 311 else 333
        val glyphs = digits(34, 46, LIGHT, ink(rgb(0xbfc1c5)))
        val plate = picture(166, 56) {
            drawColor(Color.BLACK)
            for (cy in listOf(19f, 37f)) drawCircle(83f, cy, 3.5f, ink(GREY))
        }
        return listOf(
            FacePicture(center - 83, y - 5) { plate },
            FaceNumber(center - 78, y, FaceSource.HOUR, glyphs),
            FaceNumber(center + 10, y, FaceSource.MINUTE, glyphs),
        )
    }

    /** The always-on screen most faces share: small, thin and grey, so few pixels are lit. */
    private fun quiet(w: Int = 62, h: Int = 92, font: Font = THIN, y: Int = 187): List<FacePart> {
        val d = digits(w, h, font, ink(GREY))
        val x = (SIZE - 4 * w - 26) / 2
        val dots = picture(10, h) { for (f in listOf(0.34f, 0.72f)) drawCircle(5f, h * f, 4f, ink(GREY)) }
        return listOf(
            backdrop(), FaceNumber(x, y, FaceSource.HOUR, d), FacePicture(SIZE / 2 - 5, y) { dots }, FaceNumber(x + 2 * w + 26, y, FaceSource.MINUTE, d),
        )
    }

    // ---------- the faces ----------

    // Shared geometry for the two instrument dials. No sensor readings baked into the art.
    private fun Canvas.scaleTicks(radius: Float, accent: Int, dim: Boolean, major: Float) {
        for (i in 0 until 60) {
            val hour = i % 5 == 0
            if (dim && !hour) continue
            val (x,y) = at(i * 6f, radius)
            val (u,v) = at(i * 6f, radius - if (hour) major else 5f)
            drawLine(x,y,u,v,line(when {
                dim -> GREY
                i % 15 == 0 -> accent
                hour -> Color.WHITE
                else -> rgb(0x747982)
            }, if (dim || !hour) 2f else 5f))
        }
    }

    private fun instrumentHands(dim: Boolean, accent: Int, reach: Int): List<FacePart> = buildList {
        fun needle(source: Int, length: Int, width: Float) = hand(source, 30, length, 15) {
            val x = 15f
            if (!dim) drawLine(x,14f,x,length.toFloat(),line(Color.BLACK,width+5f))
            drawLine(x,14f,x,length.toFloat(),line(if (dim) GREY else Color.WHITE,if (dim) 4f else width))
            if (!dim) drawLine(x,16f,x,length*.6f,line(accent,width*.44f))
        }
        add(needle(FaceSource.HOUR_HAND,reach*2/3,19f))
        add(needle(FaceSource.MINUTE_HAND,reach,12f))
        if (!dim) add(hand(FaceSource.SECOND_HAND,24,216,53) {
            drawLine(12f,5f,12f,263f,line(accent,3f))
            drawCircle(12f,216f,11f,ink(accent))
            drawCircle(12f,216f,4f,ink(Color.BLACK))
            drawCircle(12f,256f,7f,line(accent,3f))
        })
    }

    // Paired live day and month fields. Both stay in place on the always-on dial.
    private fun MutableList<FacePart>.calendar(cx: Int, cy: Int, dim: Boolean, accent: Int) {
        val font = if (dim) LIGHT else HEAVY
        val color = if (dim) GREY else Color.WHITE
        add(FaceNumber(cx - 47, cy - 13, FaceSource.DAY, digits(19, 26, font, ink(color))))
        add(FacePicture(cx - 7, cy - 13) { picture(14, 26) {
            drawLine(11f, 2f, 3f, 24f, line(if (dim) GREY else accent, 2f))
        } })
        add(FaceNumber(cx + 9, cy - 13, FaceSource.MONTH, digits(19, 26, font, ink(color))))
    }

    private fun MutableList<FacePart>.metric(cx: Int, cy: Int, steps: Boolean, accent: Int) {
        val label = if (steps) "STEPS" else "BPM"
        add(FacePicture(cx - 35, cy + 11) { word(label, 70, 17, MONO, accent) })
        add(FaceValue(cx - 62, cy - 24, 124, 29, if (steps) FaceSource.STEPS else FaceSource.HEART,
            values(if (steps) 20 else 22, 29, HEAVY, Color.WHITE)))
    }

    private fun MutableList<FacePart>.dialHands(dim: Boolean, accent: Int, slim: Boolean) {
        fun baton(source: Int, length: Int, width: Float) = hand(source, 24, length, 21) {
            val w = if (dim) 4f else width
            if (!dim) drawLine(12f, 10f, 12f, length + 11f, line(Color.BLACK, w + 4f))
            drawLine(12f, 10f, 12f, length + 11f, line(if (dim) GREY else Color.WHITE, w))
            if (!dim && !slim) drawLine(12f, 12f, 12f, length * .55f, line(accent, w * .4f))
        }
        add(baton(FaceSource.HOUR_HAND, 118, if (slim) 9f else 16f))
        add(baton(FaceSource.MINUTE_HAND, 183, if (slim) 6f else 10f))
        if (!dim) add(hand(FaceSource.SECOND_HAND, 22, 214, 47) {
            drawLine(11f, 6f, 11f, 46f, line(accent, 4f))
            drawLine(11f, 46f, 11f, 176f, line(accent, 2f).apply { alpha = 110 })
            drawLine(11f, 176f, 11f, 256f, line(accent, 3f))
            drawCircle(11f, 214f, 9f, ink(accent))
            drawCircle(11f, 214f, 3f, ink(Color.BLACK))
        })
    }

    private fun slope(reverse: Boolean): Pair<List<FacePart>, List<FacePart>> {
        val accent = rgb(if (reverse) 0x89def9 else 0xff653d)
        val sign = if (reverse) -1 else 1
        val angle = if (reverse) 38f else -19f
        val (xOffset, yOffset) = at(90f + angle, 133f)
        fun screen(dim: Boolean) = buildList<FacePart> {
            add(backdrop {
                repeat(60) { i ->
                    if (!dim || i % 5 == 0) {
                        val (x, y) = at(i * 6f, 222f)
                        drawCircle(x, y, if (i % 5 == 0) 4f else 2f,
                            ink(if (!dim && i % 15 == 0) accent else GREY))
                    }
                }
                save()
                rotate(angle, MID, MID)
                val rail = RectF(24f, 157f, 442f, 309f)
                if (!dim) {
                    val brush = ink(Color.WHITE).apply {
                        shader = LinearGradient(0f, 157f, 0f, 309f,
                            rgb(if (reverse) 0x354858 else 0x4d4846), rgb(0x17181b), Shader.TileMode.CLAMP)
                    }
                    drawRoundRect(rail, 76f, 76f, brush)
                    for (x in listOf(100f, 366f)) {
                        drawCircle(x, MID, 72f, ink(rgb(0x08090b)))
                        drawArc(RectF(x-71,162f,x+71,304f), if (x < MID) 125f else -55f,
                            110f, false, line(accent, 4f))
                    }
                }
                drawRoundRect(rail, 76f, 76f, line(rgb(if (dim) 0x34373b else 0x828387), 2f))
                restore()
            })
            val top = 233 - sign * 78
            calendar(top, 104, dim, accent)
            if (!dim) {
                add(weekday(top - 36, 126, 72, 20, MONO, accent))
                metric(SIZE - xOffset.toInt(), SIZE - yOffset.toInt(), false, accent)
                metric(xOffset.toInt(), yOffset.toInt(), true, accent)
                val x = 466 - top
                val time = digits(22, 29, HEAVY, ink(Color.WHITE))
                add(FaceNumber(x - 51, 344, FaceSource.HOUR, time))
                add(FacePicture(x - 5, 344) { word(":", 10, 29, HEAVY, accent) })
                add(FaceNumber(x + 7, 344, FaceSource.MINUTE, time))
            }
            dialHands(dim, accent, slim = true)
        }
        return screen(false) to screen(true)
    }

    private fun classic(dress: Boolean): Pair<List<FacePart>, List<FacePart>> {
        val accent = rgb(if (dress) 0xe9c58c else 0x66ebcc)
        val serif = Font("serif")
        fun screen(dim: Boolean) = buildList<FacePart> {
            add(backdrop {
                if (!dim) {
                    drawCircle(MID, MID, 228f, ink(Color.BLACK).apply {
                        shader = RadialGradient(MID, MID, 230f, rgb(if (dress) 0x30261e else 0x103339),
                            rgb(0x060709), Shader.TileMode.CLAMP)
                    })
                    drawCircle(MID, MID, 158f, line(rgb(0x44464a), 2f))
                }
                scaleTicks(222f, accent, dim, if (dress) 10f else 17f)
                if (!dim) {
                    repeat(12) { i ->
                        val (x, y) = at(i * 30f, 181f)
                        if (dress) {
                            val numeral = listOf("XII","I","II","III","IV","V","VI","VII","VIII","IX","X","XI")[i]
                            text(numeral, x, y + 10f, 29f, serif, accent)
                        } else if (i % 3 == 0) {
                            text(if (i == 0) "12" else i.toString(), x, y + 12f, 35f, BLACK, Color.WHITE)
                        } else {
                            val (u, v) = at(i * 30f, 193f)
                            drawLine(x, y, u, v, line(accent, 8f))
                        }
                    }
                    if (dress) drawCircle(MID, MID, 211f, line(accent, 1f))
                    else {
                        drawLine(233f, 268f, 233f, 321f, line(rgb(0x426065), 2f))
                        drawArc(RectF(85f,85f,381f,381f), 63f, 54f, false, line(accent, 4f))
                    }
                }
            })
            calendar(233, 134, dim, accent)
            if (!dim) {
                add(weekday(196, 89, 74, 21, MONO, accent))
                if (dress) {
                    metric(233, 338, true, accent)
                    metric(335, 233, false, accent)
                    add(FaceValue(84, 210, 94, 26, FaceSource.BATTERY, values(18, 26, HEAVY, Color.WHITE)))
                    add(FacePicture(96, 244) { word("PWR %", 70, 17, MONO, accent) })
                } else {
                    metric(169, 291, true, accent)
                    metric(297, 291, false, accent)
                }
            }
            dialHands(dim, accent, slim = dress)
        }
        return screen(false) to screen(true)
    }

    private fun traverse(): Pair<List<FacePart>,List<FacePart>> {
        val blaze = rgb(0xff782e)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            add(backdrop {
                scaleTicks(224f,blaze,dim,16f)
                if (!dim) {
                    drawCircle(MID,MID,158f,ink(rgb(0x17191c)))
                    drawCircle(MID,MID,158f,line(rgb(0x383b41),2f))
                    repeat(12) { i ->
                        val (x,y) = at(i*30f,185f)
                        text(if (i==0) "12" else i.toString(),x,y+11f,32f,HEAVY,if (i%3==0) blaze else Color.WHITE)
                    }
                    text("POWER",MID,361f,15f,MONO,GREY,spacing=.15f)
                    drawArc(RectF(90f,90f,376f,376f),57f,66f,false,line(rgb(0x494949),8f))
                } else text("12",MID,60f,26f,MONO,GREY)
            })
            if (!dim) {
                add(weekday(173,111,66,25,MONO,Color.WHITE))
                add(FaceNumber(246,112,FaceSource.DAY,digits(20,24,HEAVY,ink(blaze))))
                add(FaceValue(186,303,94,32,FaceSource.BATTERY,values(22,32,HEAVY,Color.WHITE)))
                add(FaceRing(147,8,blaze,FaceSource.BATTERY,147,213))
            }
            addAll(instrumentHands(dim,blaze,172))
        }
        return screen(false) to screen(true)
    }

    private fun pelagic(): Pair<List<FacePart>,List<FacePart>> {
        val aqua = rgb(0x57f5de)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            add(backdrop {
                if (!dim) {
                    drawCircle(MID,MID,227f,ink(rgb(0x0b2941)))
                    drawCircle(MID,MID,178f,ink(rgb(0x03121e)))
                    for (j in -5..5) {
                        val path = Path()
                        for (x in 98..368 step 2) {
                            val y = MID + j*17f + 5f*sin(x*.064f+j*.3f)
                            if (x==98) path.moveTo(x.toFloat(),y) else path.lineTo(x.toFloat(),y)
                        }
                        drawPath(path,line(rgb(0x104054),2f))
                    }
                    for (i in 1..5) {
                        val (x,y) = at(i*60f,200f)
                        text((i*10).toString(),x,y+9f,25f,MONO,Color.WHITE)
                    }
                    drawArc(RectF(8f,8f,458f,458f),-90f,90f,false,line(aqua,6f))
                    drawRoundRect(286f,209f,381f,257f,10f,10f,ink(rgb(0x07141e)))
                }
                scaleTicks(169f,aqua,dim,if(dim) 12f else 21f)
                drawCircle(MID,34f,if(dim) 4f else 9f,ink(if(dim) GREY else aqua))
            })
            if (!dim) {
                add(weekday(290,222,46,21,MONO,aqua))
                add(FaceNumber(340,223,FaceSource.DAY,digits(15,20,HEAVY,ink(Color.WHITE))))
            }
            addAll(instrumentHands(dim,aqua,168))
        }
        return screen(false) to screen(true)
    }

    private fun vector(): Pair<List<FacePart>,List<FacePart>> {
        val amber = rgb(0xffac36)
        val colors = listOf(rgb(0x93e5ff),amber,rgb(0xbafa75))
        val sources = listOf(FaceSource.HEART, FaceSource.STEPS, FaceSource.BATTERY)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            val glyphs = digits(86,115,if(dim) THIN else HEAVY,ink(if(dim) GREY else Color.WHITE))
            add(backdrop {
                for (y in listOf(178f,225f)) drawCircle(MID,y,if(dim) 3f else 7f,ink(if(dim) GREY else amber))
                if (!dim) {
                    repeat(3) { i ->
                        val x = 119f + 114*i
                        drawRoundRect(x-54f,286f,x+54f,368f,26f,26f,ink(rgb(0x1b1c20)))
                        text(listOf("BPM","STEPS","PWR %")[i],x,311f,16f,MONO,colors[i])
                    }
                    repeat(31) { i ->
                        val (x,y) = at(300f+i*4f,215f)
                        drawCircle(x,y,if (i%5==0) 4f else 2f,ink(if(i%5==0) amber else GREY))
                    }
                }
            })
            add(weekday(173,79,65,26,MONO,if(dim) GREY else amber))
            add(FaceNumber(250,80,FaceSource.DAY,digits(19,24,HEAVY,ink(if(dim) GREY else Color.WHITE))))
            add(FaceNumber(44,144,FaceSource.HOUR,glyphs))
            add(FaceNumber(250,144,FaceSource.MINUTE,glyphs))
            if (!dim) repeat(3) { i ->
                add(FaceValue(69+114*i,324,100,25,sources[i],values(16,25,HEAVY,colors[i])))
            }
        }
        return screen(false) to screen(true)
    }

    private fun ember(): Pair<List<FacePart>,List<FacePart>> {
        val red = rgb(0xff4236)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            val color = if(dim) rgb(0x9c302d) else red
            val large = digits(96,123,if(dim) LIGHT else BLACK,ink(color))
            add(backdrop {
                repeat(if(dim) 12 else 60) { i ->
                    val (x,y) = at(i * (if(dim) 30f else 6f),219f)
                    drawCircle(x,y,if(!dim && i%5==0) 5f else 2f,ink(if(!dim && i%5==0) red else rgb(0x672521)))
                }
                if (!dim) {
                    drawLine(125f,233f,341f,233f,line(rgb(0x552121),2f))
                    text("SEC",370f,274f,16f,MONO,red)
                    text("DAY",96f,212f,16f,MONO,red)
                }
            })
            add(FaceNumber(137,95,FaceSource.HOUR,large))
            add(FaceNumber(137,248,FaceSource.MINUTE,large))
            if (!dim) {
                val small = digits(20,28,MONO,ink(rgb(0xff9382)))
                add(FaceNumber(76,224,FaceSource.DAY,small))
                add(FaceNumber(350,224,FaceSource.SECOND,small))
            }
        }
        return screen(false) to screen(true)
    }

    // Keep the time in the same position when the display sleeps.
    private fun pace(): Pair<List<FacePart>, List<FacePart>> {
        val mint = rgb(0xb9ff54)
        val ice = rgb(0x73caff)
        val track = rgb(0x23272b)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            val time = digits(79, 108, if (dim) LIGHT else SLANT, ink(if (dim) GREY else Color.WHITE))
            add(backdrop {
                if (!dim) {
                    for (a in listOf(28f, 208f)) drawArc(RectF(24f,24f,442f,442f), a-90, 124f, false, line(track,16f))
                    text("STEPS", MID, 314f, 16f, MONO, mint, spacing = .16f)
                    text("BPM", 256f, 148f, 19f, MONO, ice, Paint.Align.LEFT)
                }
                for (y in listOf(213f,253f)) drawCircle(MID,y,if (dim) 4f else 8f,ink(if (dim) GREY else mint))
            })
            add(FaceNumber(60,179,FaceSource.HOUR,time))
            add(FaceNumber(248,179,FaceSource.MINUTE,time))
            if (!dim) {
                add(FaceRing(217,16,mint,FaceSource.EXERCISE_GOAL,208,332))
                add(FaceRing(217,16,ice,FaceSource.CALORIES_GOAL,28,152))
                add(FaceValue(174,122,72,28,FaceSource.HEART,values(20,28,HEAVY,ice),FaceAlign.RIGHT))
                add(FaceValue(145,326,176,34,FaceSource.STEPS,values(24,34,HEAVY,Color.WHITE)))
            }
        }
        return screen(false) to screen(true)
    }

    private fun meridian(): Pair<List<FacePart>, List<FacePart>> {
        val coral = rgb(0xff5043)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            val ivory = if (dim) GREY else rgb(0xffeed2)
            add(backdrop {
                repeat(60) { i ->
                    val major = i % 5 == 0
                    if (!dim || major) {
                        val (x,y) = at(i*6f,207f)
                        drawCircle(x,y,if (dim) 3f else if (major) 9f else 2f,ink(if (i == 0) coral else ivory))
                    }
                }
                if (!dim) {
                    text("12", MID, 111f, 60f, LIGHT, ivory)
                    text("6", MID, 393f, 60f, LIGHT, ivory)
                    drawRoundRect(300f,211f,378f,255f,22f,22f,ink(rgb(0x351918)))
                }
            })
            if (!dim) add(FaceNumber(321,220,FaceSource.DAY,digits(18,26,MONO,ink(coral))))
            add(hand(FaceSource.HOUR_HAND,28,122,17) { drawLine(14f,14f,14f,122f,line(ivory,if(dim) 5f else 22f)) })
            add(hand(FaceSource.MINUTE_HAND,18,189,12) { drawLine(9f,9f,9f,189f,line(if(dim) GREY else rgb(0x91c5ff),if(dim) 4f else 12f)) })
            if (!dim) add(hand(FaceSource.SECOND_HAND,18,202,46) {
                drawLine(9f,4f,9f,242f,line(coral,3f))
                drawCircle(9f,202f,9f,ink(coral))
            })
        }
        return screen(false) to screen(true)
    }

    private fun relay(): Pair<List<FacePart>, List<FacePart>> {
        val orange = rgb(0xff6027)
        fun screen(dim: Boolean): List<FacePart> = buildList {
            add(backdrop {
                if (!dim) {
                    drawRoundRect(58f,116f,223f,350f,82f,82f,ink(orange))
                    drawRoundRect(243f,116f,408f,350f,82f,82f,ink(rgb(0x232326)))
                    text("POWER", MID, 393f, 16f, MONO, GREY, spacing = .18f)
                }
            })
            val font = if(dim) LIGHT else BLACK
            add(FaceNumber(69,169,FaceSource.HOUR,digits(72,128,font,ink(if(dim) GREY else Color.BLACK))))
            add(FaceNumber(254,169,FaceSource.MINUTE,digits(72,128,font,ink(if(dim) GREY else Color.WHITE))))
            add(weekday(172,61,70,27,MONO,if(dim) GREY else Color.WHITE))
            add(FaceNumber(252,64,FaceSource.DAY,digits(18,22,HEAVY,if(dim) ink(GREY) else ink(orange))))
            if (!dim) add(FaceRing(219,9,orange,FaceSource.BATTERY,138,222))
        }
        return screen(false) to screen(true)
    }

    private fun orbit(): Pair<List<FacePart>, List<FacePart>> {
        val hourR = 108
        val minuteR = 168
        val secondR = 214
        val back = backdrop {
            stars(150, 7)
            drawCircle(MID, MID, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(MID, MID, 150f, intArrayOf(rgb(0xFF9A2E), Color.argb(90, 255, 110, 20), Color.TRANSPARENT), floatArrayOf(0.25f, 0.45f, 1f), Shader.TileMode.CLAMP)
            })
            drawCircle(MID, MID, 52f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(MID - 12, MID - 14, 72f, rgb(0xFFF2B0), rgb(0xFF9A2E), Shader.TileMode.CLAMP)
            })
            for (r in listOf(hourR, minuteR, secondR)) drawCircle(MID, MID, r.toFloat(), line(Color.argb(70, 255, 255, 255), 1.5f))
            for (i in 0 until 12) {
                val (x, y) = at(i * 30f, hourR.toFloat())
                drawCircle(x, y, if (i % 3 == 0) 4f else 2.4f, ink(Color.WHITE, if (i % 3 == 0) 230 else 130))
                val (u, v) = at(i * 30f, minuteR.toFloat())
                drawCircle(u, v, if (i % 3 == 0) 3f else 2f, ink(Color.WHITE, if (i % 3 == 0) 190 else 100))
            }
        }
        val hour = hand(FaceSource.HOUR_HAND, 48, hourR + 24, 2) {
            drawCircle(24f, 24f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(17f, 16f, 30f, rgb(0xFF9B73), rgb(0x9C2F17), Shader.TileMode.CLAMP) })
            for ((y, w) in listOf(17f to 26f, 27f to 34f, 34f to 26f)) drawLine(24 - w / 2, y, 24 + w / 2, y + 2, line(Color.argb(60, 80, 10, 0), 3f))
        }
        val minute = hand(FaceSource.MINUTE_HAND, 60, minuteR + 20, 2) {
            drawCircle(30f, 20f, 15f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(25f, 14f, 21f, rgb(0xB9E6FF), rgb(0x1F6FC4), Shader.TileMode.CLAMP) })
            save(); rotate(-22f, 30f, 20f)
            drawArc(RectF(4f, 13f, 56f, 27f), -20f, 220f, false, line(rgb(0xE8D9B0), 2.5f))
            restore()
        }
        // A comet: the head is on the hand, the tail curves behind it along the orbit.
        val comet = picture(84, secondR + 10) {
            for (i in 26 downTo 0) {
                val a = -i * 0.75 * PI / 180
                drawCircle((74 + secondR * sin(a)).toFloat(), (secondR + 8 - secondR * cos(a)).toFloat(), 5.5f * (1 - i / 30f), ink(Color.WHITE, if (i == 0) 255 else 150 - i * 5))
            }
        }
        val dark = digits(17, 27, HEAVY, ink(rgb(0x3A1600)))
        val dots = picture(6, 27) { drawCircle(3f, 9f, 2.4f, ink(rgb(0x3A1600))); drawCircle(3f, 19f, 2.4f, ink(rgb(0x3A1600))) }
        return listOf(
            back, hour, minute, FaceHand(FaceSource.SECOND_HAND, comet, 74, secondR + 8),
            FaceNumber(SIZE / 2 - 38, SIZE / 2 - 13, FaceSource.HOUR, dark), FacePicture(SIZE / 2 - 3, SIZE / 2 - 13) { dots },
            FaceNumber(SIZE / 2 + 4, SIZE / 2 - 13, FaceSource.MINUTE, dark),
        ) to quiet()
    }

    private fun regent(): Pair<List<FacePart>, List<FacePart>> {
        val silver = rgb(0xE9ECEF)
        val gold = rgb(0xE3B867)
        val back = backdrop {
            // Sunburst: light and dark spokes, darkened towards the edge.
            val spokes = IntArray(25) { if (it % 2 == 0) rgb(0x0F4A43) else rgb(0x072B28) }
            drawCircle(MID, MID, MID, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = SweepGradient(MID, MID, spokes, null) })
            drawCircle(MID, MID, MID, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(MID, MID, MID, intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(60, 0, 0, 0), Color.argb(200, 0, 0, 0)), floatArrayOf(0.3f, 0.75f, 1f), Shader.TileMode.CLAMP)
            })
            for (i in 0 until 60) {
                val (x, y) = at(i * 6f, 226f)
                val (u, v) = at(i * 6f, if (i % 5 == 0) 214f else 219f)
                drawLine(x, y, u, v, line(if (i % 5 == 0) gold else Color.argb(150, 255, 255, 255), if (i % 5 == 0) 3f else 1.5f))
            }
            for (i in 0 until 12) {
                if (i == 3) continue // the date window
                save()
                rotate(i * 30f, MID, MID)
                for (dx in if (i == 0) listOf(-9f, 9f) else listOf(0f)) {
                    drawRoundRect(RectF(MID + dx - 6, 34f, MID + dx + 6, 82f), 2f, 2f, ink(rgb(0x9A7430)))
                    drawRoundRect(RectF(MID + dx - 5, 34f, MID + dx + 1, 81f), 1f, 1f, ink(rgb(0xF6DC9E)))
                }
                restore()
            }
            text("WATCH HUB", MID, 138f, 17f, LIGHT, silver, spacing = 0.22f)
            text("STEPS", MID, 330f, 13f, LIGHT, Color.argb(210, 233, 236, 239), spacing = 0.2f)
            drawRoundRect(RectF(362f, 215f, 420f, 252f), 5f, 5f, ink(rgb(0xF4F1E8)))
            drawRoundRect(RectF(362f, 215f, 420f, 252f), 5f, 5f, line(gold, 2.5f))
        }
        /** A faceted hand: one side lit, the other in shade, on a soft shadow. */
        fun baton(source: Int, w: Int, reach: Int, tail: Int) = hand(source, w + 8, reach + 4, tail + 4) {
            val m = (w + 8) / 2f
            fun half(side: Int) = Path().apply { moveTo(m, 4f); lineTo(m + side * w / 2f, reach * 0.72f); lineTo(m + side * w * 0.22f, reach + 4f + tail); lineTo(m, reach + 4f + tail); close() }
            for (side in listOf(-1, 1)) drawPath(half(side), Paint(line(Color.argb(110, 0, 0, 0), 5f)).apply { style = Paint.Style.FILL_AND_STROKE })
            drawPath(half(-1), ink(rgb(0xFFFFFF)))
            drawPath(half(1), ink(rgb(0xA9B0B6)))
        }
        val second = hand(FaceSource.SECOND_HAND, 24, 208, 48) {
            drawLine(12f, 4f, 12f, 252f, line(gold, 2.6f))
            drawCircle(12f, 236f, 7f, ink(gold))
        }
        val cap = picture(26, 26) { drawCircle(13f, 13f, 12f, ink(rgb(0x7D5C22))); drawCircle(13f, 13f, 9f, ink(gold)); drawCircle(13f, 13f, 3f, ink(rgb(0x4B3510))) }
        return listOf(
            back, FaceNumber(371, 220, FaceSource.DAY, digits(20, 27, HEAVY, ink(rgb(0x1B1B1B)))),
            FaceValue(MID.toInt() - 60, 338, 120, 24, FaceSource.STEPS, values(16, 24, LIGHT, silver)),
            baton(FaceSource.HOUR_HAND, 20, 118, 26), baton(FaceSource.MINUTE_HAND, 16, 182, 30), second, FacePicture(SIZE / 2 - 13, SIZE / 2 - 13) { cap },
        ) to quiet()
    }

    private fun duo(): Pair<List<FacePart>, List<FacePart>> {
        val w = 156
        val h = 178
        fun fill(a: Int, b: Int) = ink(Color.WHITE).apply { shader = LinearGradient(0f, 0f, w.toFloat() * 0.6f, h.toFloat(), a, b, Shader.TileMode.CLAMP) }
        val hours = digits(w, h, BLACK, fill(rgb(0xFFB347), rgb(0xFF2D6F)))
        val minutes = digits(w, h, BLACK, fill(rgb(0x5CF2E3), rgb(0x5B5BFF)))
        val x = SIZE / 2 - w
        val back = backdrop {
            text("BPM", 427f, 262f, 13f, MONO, Color.argb(170, 255, 255, 255), spacing = 0.05f)
        }
        // Outlines only at rest: the same shapes with hardly any light.
        val solid = digits(w, h, BLACK, ink(Color.WHITE))
        val hollow = digits(w, h, BLACK, line(GREY, 5f)).mapIndexed { i, b ->
            b.also { Canvas(it).drawBitmap(solid[i], 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }) }
        }
        return listOf(
            back, FaceNumber(x, SIZE / 2 - h - 7, FaceSource.HOUR, hours), FaceNumber(x, SIZE / 2 + 7, FaceSource.MINUTE, minutes),
            weekday(16, 209, 46, 20, MONO, rgb(0xFFB347)), FaceNumber(22, 234, FaceSource.DAY, digits(17, 24, MONO, ink(Color.WHITE))),
            FaceValue(396, 212, 62, 26, FaceSource.HEART, values(18, 26, MONO, Color.WHITE).take(10)),
        ) to listOf(backdrop(), FaceNumber(x, SIZE / 2 - h - 7, FaceSource.HOUR, hollow), FaceNumber(x, SIZE / 2 + 7, FaceSource.MINUTE, hollow))
    }

    private fun terminal(): Pair<List<FacePart>, List<FacePart>> {
        val green = rgb(0x4DFF88)
        val soft = rgb(0x2A9A55)
        val left = 78
        val value = 232
        val rows = listOf(272, 304, 336, 368)
        fun colon(h: Int, color: Int) = picture(18, h) { for (f in listOf(0.34f, 0.70f)) drawRect(5f, h * f - 5, 14f, h * f + 5, ink(color)) }
        val back = backdrop {
            drawCircle(MID, MID, MID, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(MID, MID, MID, rgb(0x062412), rgb(0x010602), Shader.TileMode.CLAMP) })
            for (y in 0 until SIZE step 4) drawRect(0f, y.toFloat(), SIZE.toFloat(), y + 1f, ink(Color.BLACK, 110))
            text("watch:~$ now", left.toFloat(), 122f, 22f, MONO, soft, Paint.Align.LEFT)
            text("watch:~$ stats", left.toFloat(), 254f, 22f, MONO, soft, Paint.Align.LEFT)
            for ((y, s) in rows.zip(listOf("date", "steps", "heart", "power"))) {
                text(s, left.toFloat(), y + 21f, 22f, MONO, soft, Paint.Align.LEFT)
                text(":", value - 24f, y + 21f, 22f, MONO, soft, Paint.Align.LEFT)
            }
            drawRect(value.toFloat(), 408f, value + 14f, 430f, ink(green))
            text(">", value - 24f, 427f, 22f, MONO, soft, Paint.Align.LEFT)
        }
        val big = digits(44, 74, MONO, ink(green).apply { setShadowLayer(6f, 0f, 0f, Color.argb(140, 77, 255, 136)) })
        val small = values(15, 22, MONO, green)
        val dots = colon(74, green)
        val y = 144
        val x = (SIZE - 6 * 44 - 2 * 18) / 2
        val dimBig = digits(44, 74, MONO, ink(rgb(0x2F8F50)))
        val dimDots = colon(74, rgb(0x2F8F50))
        val sx = (SIZE - 4 * 44 - 18) / 2
        return listOf(
            back, FaceNumber(x, y, FaceSource.HOUR, big), FacePicture(x + 88, y) { dots }, FaceNumber(x + 106, y, FaceSource.MINUTE, big),
            FacePicture(x + 194, y) { dots }, FaceNumber(x + 212, y, FaceSource.SECOND, big),
            weekday(value - 1, rows[0] - 1, 46, 24, MONO, green), FaceNumber(value + 58, rows[0], FaceSource.DAY, small.take(10)),
            FaceValue(value, rows[1], 110, 22, FaceSource.STEPS, small, FaceAlign.LEFT),
            FaceValue(value, rows[2], 60, 22, FaceSource.HEART, small, FaceAlign.LEFT),
            FaceValue(value, rows[3], 60, 22, FaceSource.BATTERY, small, FaceAlign.LEFT),
            amPm(SIZE / 2 - 18, 72, 36, 22, MONO, green),
        ) to listOf(backdrop(), FaceNumber(sx, 196, FaceSource.HOUR, dimBig), FacePicture(sx + 88, 196) { dimDots }, FaceNumber(sx + 106, 196, FaceSource.MINUTE, dimBig))
    }

    private fun neon(): Pair<List<FacePart>, List<FacePart>> {
        val horizon = 296f
        val pink = rgb(0xFF3EA5)
        val cyan = rgb(0x4BE8FF)
        val back = backdrop {
            drawRect(0f, 0f, SIZE.toFloat(), horizon, Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, horizon, intArrayOf(rgb(0x0A0420), rgb(0x2A0B52), rgb(0x8A1C74)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            })
            stars(70, 21, 200)
            // The sun, cut by stripes that widen towards the horizon.
            save()
            clipRect(0f, 0f, SIZE.toFloat(), horizon)
            drawCircle(MID, 218f, 158f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(MID, 218f, 158f, intArrayOf(Color.argb(150, 255, 62, 165), Color.TRANSPARENT), floatArrayOf(0.7f, 1f), Shader.TileMode.CLAMP) })
            var y = 212f
            var gap = 3f
            val bars = Path().apply { addRect(0f, 0f, SIZE.toFloat(), y, Path.Direction.CW) }
            while (y < horizon) { val h = 15f - gap * 0.4f; bars.addRect(0f, y + gap, SIZE.toFloat(), y + gap + h, Path.Direction.CW); y += gap + h; gap += 1.6f }
            clipPath(bars)
            drawCircle(MID, 218f, 122f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 96f, 0f, 330f, rgb(0xFFE25A), rgb(0xFF2E8B), Shader.TileMode.CLAMP) })
            restore()
            // The floor.
            drawRect(0f, horizon, SIZE.toFloat(), SIZE.toFloat(), Paint().apply { shader = LinearGradient(0f, horizon, 0f, SIZE.toFloat(), rgb(0x2B0A4A), rgb(0x080212), Shader.TileMode.CLAMP) })
            for (i in -14..14) drawLine(MID + i * 16f, horizon, MID + i * 78f, SIZE.toFloat(), line(Color.argb(190, 255, 62, 165), 1.6f))
            var d = 5f
            var f = horizon
            while (f < SIZE) { drawLine(0f, f, SIZE.toFloat(), f, line(Color.argb(190, 255, 62, 165), 1.6f)); f += d; d *= 1.45f }
            drawLine(0f, horizon, SIZE.toFloat(), horizon, line(cyan, 3f))
            // Dark plates keep the numbers readable over the grid.
            for (cx in listOf(158f, 308f)) drawRoundRect(RectF(cx - 60, 330f, cx + 60, 392f), 14f, 14f, ink(rgb(0x0A0318), 215))
            text("STEPS", 158f, 382f, 13f, HEAVY, cyan, spacing = 0.15f)
            text("BPM", 308f, 382f, 13f, HEAVY, cyan, spacing = 0.15f)
        }
        val w = 82
        val h = 116
        val chrome = ink(Color.WHITE).apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(rgb(0xFFFFFF), rgb(0xBFF6FF), rgb(0x2A2C86), rgb(0xFFFFFF)), floatArrayOf(0f, 0.46f, 0.52f, 1f), Shader.TileMode.CLAMP)
            setShadowLayer(7f, 0f, 2f, Color.argb(210, 20, 0, 50))
        }
        val big = digits(w, h, SLANT, chrome)
        val dots = picture(20, h) { for (k in listOf(0.34f, 0.70f)) drawCircle(10f - (k - 0.5f) * 12, h * k, 7f, ink(Color.WHITE).apply { setShadowLayer(5f, 0f, 2f, Color.argb(210, 20, 0, 50)) }) }
        val x = (SIZE - 4 * w - 20) / 2
        val y = 152
        val small = values(17, 26, HEAVY, Color.WHITE)
        return listOf(
            back, FaceNumber(x, y, FaceSource.HOUR, big), FacePicture(SIZE / 2 - 10, y) { dots }, FaceNumber(x + 2 * w + 20, y, FaceSource.MINUTE, big),
            weekday(SIZE / 2 - 48, 58, 56, 26, HEAVY, cyan), FaceNumber(SIZE / 2 + 14, 59, FaceSource.DAY, small.take(10)),
            FaceValue(98, 340, 120, 26, FaceSource.STEPS, small), FaceValue(248, 340, 120, 26, FaceSource.HEART, small),
            amPm(SIZE / 2 - 18, 30, 36, 22, HEAVY, pink),
        ) to quiet(66, 92, Font("sans-serif-light", skew = -0.18f))
    }

    private fun spiral(): Pair<List<FacePart>, List<FacePart>> {
        fun spot(i: Int): Triple<Float, Float, Float> { // two turns outwards, dots growing as they go
            val f = i / 59f
            val (x, y) = at(f * 720f, 116f + 98f * f)
            return Triple(x, y, 5f + 4f * f)
        }
        val from = floatArrayOf(48f, 1f, 1f)
        fun tone(i: Int) = Color.HSVToColor(floatArrayOf(((from[0] - i / 59f * 78f) + 360f) % 360f, 0.35f + 0.55f * i / 59f, 1f))
        val frames = FacePicture(0, 0, FaceSource.MINUTE, 0, 60, alpha = false) { m ->
            picture(SIZE, SIZE) {
                drawColor(Color.BLACK)
                for (i in 0 until 60) {
                    val (x, y, r) = spot(i)
                    drawCircle(x, y, r * if (i < m) 0.86f else if (i == m) 1.2f else 0.36f, ink(if (i < m) tone(i) else if (i == m) Color.WHITE else rgb(0x343438)))
                }
            }
        }
        val hour = digits(56, 82, LIGHT, ink(Color.WHITE))
        val minute = digits(30, 42, LIGHT, ink(rgb(0xFFB08A)))
        return listOf(
            frames, FaceNumber(SIZE / 2 - 56, 172, FaceSource.HOUR, hour), FaceNumber(SIZE / 2 - 30, 264, FaceSource.MINUTE, minute),
            amPm(SIZE / 2 - 14, 146, 28, 18, LIGHT, GREY),
        ) to quiet()
    }

    private fun rings(): Pair<List<FacePart>, List<FacePart>> {
        data class R(val radius: Int, val color: Int, val source: Int, val label: String)
        val width = 24
        val all = listOf(
            R(228, rgb(0xFF4B3E), FaceSource.CALORIES_GOAL, "KCAL"), R(199, rgb(0xC6F24E), FaceSource.EXERCISE_GOAL, "MOVE"), R(170, rgb(0x45D8FF), FaceSource.STAND_GOAL, "STAND"),
        )
        val back = backdrop {
            for (r in all) drawCircle(MID, MID, r.radius - width / 2f, line(Color.argb(56, Color.red(r.color), Color.green(r.color), Color.blue(r.color)), width.toFloat()))
            all.forEachIndexed { i, r ->
                val x = MID + (i - 1) * 62
                drawCircle(x, 319f, 4f, ink(r.color))
                text(r.label, x, 339f, 13f, HEAVY, Color.argb(210, 255, 255, 255), spacing = 0.08f)
            }
            text("STEPS", MID, 294f, 12f, HEAVY, GREY, spacing = 0.2f)
            for (f in listOf(0.34f, 0.72f)) drawCircle(MID, 172 + 76 * f, 5f, ink(Color.WHITE))
        }
        val big = digits(52, 76, HEAVY, ink(Color.WHITE))
        val x = (SIZE - 4 * 52 - 24) / 2
        return listOf<FacePart>(back) + all.map { FaceRing(it.radius, width, it.color, it.source) } + listOf(
            FaceNumber(x, 172, FaceSource.HOUR, big), FaceNumber(x + 2 * 52 + 24, 172, FaceSource.MINUTE, big),
            weekday(SIZE / 2 - 42, 128, 48, 22, HEAVY, GREY), FaceNumber(SIZE / 2 + 14, 129, FaceSource.DAY, digits(14, 21, HEAVY, ink(Color.WHITE))),
            FaceValue(SIZE / 2 - 60, 258, 120, 23, FaceSource.STEPS, values(15, 23, HEAVY, Color.WHITE)),
            amPm(SIZE / 2 - 14, 103, 28, 18, HEAVY, GREY),
        ) to quiet(60, 88, LIGHT)
    }

    private fun alpine(): Pair<List<FacePart>, List<FacePart>> {
        val shore = 352f
        val back = backdrop {
            drawRect(0f, 0f, SIZE.toFloat(), shore, Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, shore, intArrayOf(rgb(0x081028), rgb(0x23305E), rgb(0x9A5F86), rgb(0xFFB27A)), floatArrayOf(0f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP)
            })
            stars(90, 5, 190)
            drawCircle(350f, 84f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(350f, 84f, 60f, intArrayOf(Color.argb(120, 255, 240, 210), Color.TRANSPARENT), null, Shader.TileMode.CLAMP) })
            drawCircle(350f, 84f, 25f, ink(rgb(0xFFF3DA)))
            for ((x, y, r) in listOf(Triple(342f, 77f, 5f), Triple(358f, 90f, 4f), Triple(350f, 96f, 2.5f))) drawCircle(x, y, r, ink(rgb(0xE6D3B2)))
            /** A ridge through [tops], from one side to the other. */
            fun ridge(color: Int, vararg tops: Pair<Int, Int>) = drawPath(Path().apply { moveTo(0f, shore); tops.forEach { (x, y) -> lineTo(x.toFloat(), y.toFloat()) }; lineTo(SIZE.toFloat(), shore); close() }, ink(color))
            ridge(rgb(0x6D4B78), 0 to 292, 46 to 268, 92 to 288, 150 to 236, 196 to 272, 250 to 218, 300 to 262, 352 to 232, 410 to 280, 466 to 252)
            // Snow on the two highest tops.
            for ((x, y) in listOf(150f to 236f, 250f to 218f)) drawPath(Path().apply { moveTo(x, y); lineTo(x + 17, y + 15); lineTo(x + 7, y + 12); lineTo(x + 1, y + 20); lineTo(x - 6, y + 12); lineTo(x - 17, y + 15); close() }, ink(rgb(0xF6D9D0)))
            ridge(rgb(0x3E3158), 0 to 312, 60 to 284, 128 to 320, 190 to 290, 262 to 326, 330 to 282, 398 to 318, 466 to 294)
            ridge(rgb(0x1B1A33), 0 to 330, 80 to 318, 170 to 340, 240 to 328, 330 to 342, 420 to 322, 466 to 334)
            // Pines along the shore.
            val trees = Random(3)
            var tx = 0f
            while (tx < SIZE) {
                val th = 12f + trees.nextInt(24)
                if (tx < 150 || tx > 316) drawPath(Path().apply { moveTo(tx, shore - th); lineTo(tx + th * 0.26f, shore + 2); lineTo(tx - th * 0.26f, shore + 2); close() }, ink(rgb(0x0B0C1C)))
                tx += 7f + trees.nextInt(8)
            }
            // The lake mirrors the sky.
            drawRect(0f, shore, SIZE.toFloat(), SIZE.toFloat(), Paint().apply { shader = LinearGradient(0f, shore, 0f, SIZE.toFloat(), rgb(0x8A567B), rgb(0x0C1230), Shader.TileMode.CLAMP) })
            for (i in listOf(0, 1, 2, 3, 12, 13, 14, 15)) { val y = shore + 5 + i * 7f; val half = 60f - i * 2; val cx = MID + trees.nextInt(-70, 70); drawLine(cx - half, y, cx + half, y, line(Color.argb(70 - i * 3, 255, 200, 160), 1.6f)) }
            text("STEPS", 176f, 424f, 12f, HEAVY, Color.argb(220, 255, 255, 255), spacing = 0.15f)
            text("BATTERY", 292f, 424f, 12f, HEAVY, Color.argb(220, 255, 255, 255), spacing = 0.15f)
        }
        val white = ink(Color.WHITE).apply { setShadowLayer(8f, 0f, 2f, Color.argb(150, 5, 8, 30)) }
        val w = 64
        val h = 92
        val big = digits(w, h, LIGHT, white)
        val dots = picture(24, h) { for (f in listOf(0.34f, 0.72f)) drawCircle(12f, h * f, 5f, white) }
        val x = 92
        val y = 122
        val small = values(16, 25, HEAVY, Color.WHITE)
        return listOf(
            back, FaceNumber(x, y, FaceSource.HOUR, big), FacePicture(x + 2 * w, y) { dots }, FaceNumber(x + 2 * w + 24, y, FaceSource.MINUTE, big),
            weekday(x + 4, 86, 54, 26, HEAVY, rgb(0xFFC79A)), FaceNumber(x + 68, 87, FaceSource.DAY, small.take(10)),
            FaceValue(116, 384, 120, 25, FaceSource.STEPS, small), FaceValue(232, 384, 120, 25, FaceSource.BATTERY, small),
            amPm(x + 112, 89, 32, 22, HEAVY, Color.WHITE),
        ) to quiet()
    }
}
