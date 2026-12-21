package com.watchhub.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.watchhub.app.MainActivity
import com.watchhub.app.ble.WatchLink
import com.watchhub.app.data.Format
import com.watchhub.app.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

private val White = Color(0xFFF5F5F5)
private val Grey = Color(0xFF9A9A9F)
private val Red = Color(0xFFD71920)

/** What the connection widget shows. */
data class LinkStatus(val enabled: Boolean, val connected: Boolean, val battery: Int?, val lastSync: Long?) {
    fun toJson() = JSONObject().put("enabled", enabled).put("connected", connected)
        .put("battery", battery ?: -1).put("lastSync", lastSync ?: 0L).toString()

    companion object {
        private const val PREFS = "watch_link_status"

        /** The connection as it is now. Battery and last sync are remembered while disconnected. */
        fun now(context: Context): LinkStatus {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val s = WatchLink.status.value
            s.battery?.let { p.edit().putInt("battery", it).apply() }
            s.lastSync?.let { p.edit().putLong("lastSync", it).apply() }
            return LinkStatus(
                WatchLink.isEnabled(context), s.connected,
                s.battery ?: p.getInt("battery", -1).takeIf { it >= 0 },
                s.lastSync ?: p.getLong("lastSync", 0L).takeIf { it > 0 },
            )
        }

        fun fromJson(j: String): LinkStatus = JSONObject(j).let {
            LinkStatus(it.getBoolean("enabled"), it.getBoolean("connected"), it.getInt("battery").takeIf { b -> b >= 0 }, it.getLong("lastSync").takeIf { t -> t > 0 })
        }
    }
}

/** Keeps every placed connection widget in step with the Bluetooth link. */
object StatusWidgets {
    private val KEY = stringPreferencesKey("link")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    @Composable
    fun current(context: Context): LinkStatus =
        currentState<Preferences>()[KEY]?.let { runCatching { LinkStatus.fromJson(it) }.getOrNull() } ?: LinkStatus.now(context)

    /** Call whenever the link changes. Runs outside the service so it still works while that stops. */
    fun changed(context: Context) {
        val app = context.applicationContext
        scope.launch { runCatching { push(app) } }
    }

    suspend fun push(context: Context) = lock.withLock {
        val ids = GlanceAppWidgetManager(context).getGlanceIds(StatusWidget::class.java)
        val json = LinkStatus.now(context).toJson()
        for (id in ids) {
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { it.toMutablePreferences().apply { this[KEY] = json } }
            StatusWidget().update(context, id)
        }
    }
}

class SyncFromWidget : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (WatchLink.isEnabled(context)) runCatching { WatchLink.syncNow(context) }
        StatusWidgets.push(context)
    }
}

/** Is the watch connected? With battery and last sync. Resizes from 2x1 up. */
class StatusWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { StatusContent(StatusWidgets.current(context)) }
    }
}

@Composable
private fun StatusContent(s: LinkStatus) {
    val size = LocalSize.current
    val font = LocalContext.current.resources.configuration.fontScale
    val tall = size.height.value >= 56 + 62 * font
    val wide = size.width.value >= 150 + 40 * font
    val detail = when {
        s.lastSync == null && s.battery == null -> "Tap to set up"
        wide -> listOfNotNull(
            s.battery?.let { if (s.connected) "Battery $it%" else "Battery was $it%" }.takeIf { !tall },
            s.lastSync?.let { "synced " + Format.clock(it) },
        ).joinToString(" · ")
        // Narrow: battery and time only; the time is the last sync.
        s.connected && !tall -> listOfNotNull(s.battery?.let { "$it%" }, s.lastSync?.let { "synced " + Format.clock(it) }).joinToString(" · ")
        else -> s.lastSync?.let { "Synced " + Format.clock(it) } ?: ""
    }
    Column(
        GlanceModifier.fillMaxSize().background(Color(0xFF0E0E0F)).cornerRadius(22.dp).padding(horizontal = 14.dp, vertical = 8.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tall) {
            Text("CMF Watch Pro 2", style = TextStyle(color = ColorProvider(Grey), fontSize = 11.sp), maxLines = 1)
            Spacer(GlanceModifier.height(6.dp))
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.size(10.dp).cornerRadius(5.dp).background(if (s.connected) White else Red)) {}
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(
                    if (s.connected) "Connected" else if (s.enabled) "Not connected" else "Turned off",
                    style = TextStyle(color = ColorProvider(White), fontSize = if (wide) 15.sp else 13.sp, fontWeight = FontWeight.Bold), maxLines = 1,
                )
                Text(detail.replaceFirstChar { it.uppercase() }, style = TextStyle(color = ColorProvider(Grey), fontSize = 11.sp), maxLines = 1)
            }
            if (wide && s.enabled) {
                Box(
                    GlanceModifier.background(Color(0xFF242426)).cornerRadius(16.dp).padding(horizontal = 12.dp, vertical = 7.dp)
                        .clickable(actionRunCallback<SyncFromWidget>()),
                ) { Text("Sync", style = TextStyle(color = ColorProvider(White), fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1) }
            }
        }
        if (tall && s.battery != null) {
            Spacer(GlanceModifier.height(10.dp))
            LinearProgressIndicator(
                progress = s.battery / 100f, modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                color = ColorProvider(if (s.battery <= 20) Red else White), backgroundColor = ColorProvider(Color(0xFF2A2A2C)),
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(if (s.connected) "Battery ${s.battery}%" else "Battery was ${s.battery}%", style = TextStyle(color = ColorProvider(Grey), fontSize = 11.sp), maxLines = 1)
        }
    }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncWorker.schedule(context)
        StatusWidgets.changed(context)
    }
}
