package com.watchhub.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.SizeMode
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.watchhub.app.MainActivity
import com.watchhub.app.data.Format
import com.watchhub.app.data.HealthSnapshot
import com.watchhub.app.sync.SyncWorker

private val Bg = Color(0xFF161618)
private val TextC = ColorProvider(Color(0xFFF2F2F3))
private val Muted = ColorProvider(Color(0xFF9A9AA0))
private val StepsC = Color(0xFF7CF29A)
private val HeartC = Color(0xFFFF5A5F)
private val SleepC = Color(0xFF8C9EFF)
private val OxygenC = Color(0xFF4FC3F7)
private val TrackC = Color(0xFF2A2A2E)

@Composable
private fun Shell(content: @Composable () -> Unit) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Bg)
            .cornerRadius(22.dp)
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>()),
    ) { content() }
}

@Composable
private fun Caption(text: String, color: Color) {
    Text(text, style = TextStyle(color = ColorProvider(color), fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
}

@Composable
private fun Big(text: String, size: Int = 22) {
    Text(text, style = TextStyle(color = TextC, fontSize = size.sp, fontWeight = FontWeight.Bold), maxLines = 1)
}

@Composable
private fun Small(text: String) {
    Text(text, style = TextStyle(color = Muted, fontSize = 11.sp), maxLines = 1)
}

/** Approximate height of one text line in dp, including the system font size setting. */
@Composable
private fun lineDp(sp: Int): Float = sp * 1.35f * LocalContext.current.resources.configuration.fontScale

/** Height left inside the widget after its padding. */
@Composable
private fun innerHeight(): Float = LocalSize.current.height.value - 24f

@Composable
private fun NotConnected() {
    Shell {
        Big("Watch Hub", 16)
        Spacer(GlanceModifier.height(6.dp))
        Small("Tap to connect your watch data")
    }
}

// ---------- Summary (4x2) ----------

class SummaryWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val s = WidgetState.snapshot(context)
            if (s.fetchedAt == 0L) NotConnected() else SummaryContent(s)
        }
    }
}

/**
 * Two rows of two. The value text shrinks (20 → 14 sp) until both rows fit the widget's real
 * height, so nothing is cut off on short cells or with a large system font.
 */
@Composable
private fun SummaryContent(s: HealthSnapshot) {
    val header = lineDp(10)
    val label = lineDp(11)
    val avail = innerHeight()
    val valueSize = listOf(20, 18, 16, 14).firstOrNull { v ->
        header + 4 + (label + lineDp(v)) * 2 + 4 <= avail
    } ?: 14
    Shell {
        Row(GlanceModifier.fillMaxWidth()) {
            Tiny("CMF Watch Pro 2")
            Spacer(GlanceModifier.defaultWeight())
            Tiny(Format.ago(s.lastWatchData))
        }
        Spacer(GlanceModifier.height(4.dp))
        Row(GlanceModifier.fillMaxWidth()) {
            Cell("Steps", Format.number(s.stepsToday), StepsC, GlanceModifier.defaultWeight(), valueSize)
            Cell("Heart", s.hrLatest?.let { "$it bpm" } ?: "--", HeartC, GlanceModifier.defaultWeight(), valueSize)
        }
        Spacer(GlanceModifier.height(4.dp))
        Row(GlanceModifier.fillMaxWidth()) {
            Cell("Sleep", Format.hm(s.sleepMinutes), SleepC, GlanceModifier.defaultWeight(), valueSize)
            Cell("SpO2", s.spo2?.let { Format.whole(it) + "%" } ?: "--", OxygenC, GlanceModifier.defaultWeight(), valueSize)
        }
    }
}

@Composable
private fun Tiny(text: String) {
    Text(text, style = TextStyle(color = Muted, fontSize = 10.sp), maxLines = 1)
}

@Composable
private fun Cell(label: String, value: String, color: Color, modifier: GlanceModifier, size: Int = 20) {
    Column(modifier) {
        Text(label, style = TextStyle(color = ColorProvider(color), fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        Big(value, size)
    }
}

class SummaryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SummaryWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncWorker.schedule(context)
        SyncWorker.runNow(context)
    }
}

// ---------- Steps (2x2) ----------

class StepsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val s = WidgetState.snapshot(context)
            if (s.fetchedAt == 0L) NotConnected() else StepsContent(s)
        }
    }
}

@Composable
private fun StepsContent(s: HealthSnapshot) {
    val progress = ((s.stepsToday ?: 0L).toFloat() / s.stepsGoal.coerceAtLeast(1)).coerceIn(0f, 1f)
    Shell {
        Caption("Steps", StepsC)
        Spacer(GlanceModifier.height(4.dp))
        Big(Format.number(s.stepsToday), 26)
        Spacer(GlanceModifier.height(10.dp))
        LinearProgressIndicator(
            progress = progress,
            modifier = GlanceModifier.fillMaxWidth().height(6.dp),
            color = ColorProvider(StepsC),
            backgroundColor = ColorProvider(TrackC),
        )
        // Add detail lines only while they still fit.
        var used = lineDp(12) + 4 + lineDp(26) + 10 + 6
        val small = lineDp(11)
        if (innerHeight() >= used + 6 + small) {
            Spacer(GlanceModifier.height(6.dp))
            Small("${(progress * 100).toInt()}% of ${Format.number(s.stepsGoal)}")
            used += 6 + small
        }
        if (innerHeight() >= used + small) {
            Small("${Format.oneDecimal(s.distanceKm)} km · ${Format.whole(s.activeKcal)} kcal")
        }
    }
}

class StepsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StepsWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncWorker.schedule(context)
        SyncWorker.runNow(context)
    }
}

// ---------- Heart (2x2) ----------

class HeartWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val s = WidgetState.snapshot(context)
            if (s.fetchedAt == 0L) NotConnected() else HeartContent(s)
        }
    }
}

@Composable
private fun HeartContent(s: HealthSnapshot) {
    Shell {
        Caption("Heart rate", HeartC)
        Spacer(GlanceModifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Big(s.hrLatest?.toString() ?: "--", 26)
            Spacer(GlanceModifier.width(4.dp))
            Small("bpm")
        }
        // Add detail lines only while they still fit.
        val lines = listOf(
            "Resting ${s.restingHr ?: "--"}",
            "24h ${s.hrMin ?: "--"}–${s.hrMax ?: "--"}",
            s.hrLatestTime?.let { "at ${Format.clock(it)}" } ?: "no reading",
        )
        val fit = ((innerHeight() - lineDp(12) - 4 - lineDp(26) - 6) / lineDp(11)).toInt().coerceIn(0, lines.size)
        if (fit > 0) Spacer(GlanceModifier.height(6.dp))
        lines.take(fit).forEach { Small(it) }
    }
}

class HeartWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeartWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncWorker.schedule(context)
        SyncWorker.runNow(context)
    }
}
