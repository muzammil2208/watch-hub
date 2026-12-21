package com.watchhub.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.RoutePoint
import com.watchhub.app.ble.ValueRec
import com.watchhub.app.ble.WorkoutExtra
import com.watchhub.app.ble.WorkoutRec
import com.watchhub.app.data.SleepKind
import com.watchhub.app.data.SleepNight
import com.watchhub.app.data.SleepSpan
import com.watchhub.app.ui.Palette
import com.watchhub.app.ui.SleepContent
import com.watchhub.app.ui.WatchHubTheme
import com.watchhub.app.ui.WorkoutDetail
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Debug builds only: shows the workout and sleep pages with made-up data. Saves nothing. */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val page = intent.getStringExtra("page") ?: "workout"
        setContent {
            WatchHubTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg).safeDrawingPadding()) {
                    Text("DEMO DATA", color = Palette.Accent, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
                    if (page == "widget") DemoWidgets()
                    else if (page == "sleep") {
                        val nights = remember { nights() }
                        var date by remember { mutableStateOf(nights.last().date) }
                        val n = nights.first { it.date == date }
                        SleepContent(nights, date, remember(date) { nightHr(n) }, { date = it }) { finish() }
                    } else {
                        val start = LocalDate.now().atTime(7, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
                        val w = WorkoutRec(start, start + 1935, 1935, 0x02, 142, 312, 5210, 5030, 385,
                            extra = if (page == "zones") null else WorkoutExtra(96, 3.2, 1.1, 1110, listOf(3, 7, 14, 6, 2), 312, 162, 97))
                        WorkoutDetail(w, remember { runHr(start) }, remember { loop(start) }, { finish() }, null)
                    }
                }
            }
        }
    }

    private fun runHr(start: Long): List<ValueRec> {
        val r = Random(4)
        return (0..1935 step 5).filter { it !in 900..1020 }.map { t ->
            val v = 95 + 60 * (1 - Math.exp(-t / 300.0)) + 10 * sin(t / 140.0) + r.nextInt(-2, 3)
            ValueRec(start + t, v.toInt())
        }
    }

    /** A loop around the origin of the map, not a real place. */
    private fun loop(start: Long): List<RoutePoint> = (0..387).map { i ->
        val a = i / 387.0 * 2 * Math.PI * 0.96
        val rad = 0.0072 + 0.0014 * sin(3 * a) + 0.0008 * cos(5 * a)
        RoutePoint(start + i * 5L + (30 * sin(a)).toLong(), 0.05 + rad * sin(a), 0.05 + rad * cos(a) * 1.15)
    }

    private fun nights(): List<SleepNight> = listOf(6, 5, 4, 2, 1, 0).map { ago ->
        val r = Random(ago * 7 + 3)
        val date = LocalDate.now().minusDays(ago.toLong())
        val start = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() - 1800 + r.nextInt(0, 5400)
        var t = start
        val spans = mutableListOf(SleepSpan(t, t + 600, SleepKind.AWAKE)); t += 600
        repeat(4 + r.nextInt(0, 2)) { c ->
            for ((k, m) in listOf(SleepKind.LIGHT to 25, SleepKind.DEEP to 30 - c * 6, SleepKind.LIGHT to 20, SleepKind.REM to 10 + c * 5, SleepKind.AWAKE to if (c % 2 == 1) 5 else 0)) {
                val s = (m + if (m > 0) r.nextInt(-3, 5) else 0) * 60L
                if (s > 0) { spans += SleepSpan(t, t + s, k); t += s }
            }
        }
        SleepNight(date, start, t, spans)
    }

    private fun nightHr(n: SleepNight): List<ValueRec> {
        val r = Random(9)
        return (n.start..n.end step 600).map { ValueRec(it, (64 - 10 * sin((it - n.start).toDouble() / n.inBedSec * Math.PI) + r.nextInt(-3, 4)).toInt()) }
    }
}
