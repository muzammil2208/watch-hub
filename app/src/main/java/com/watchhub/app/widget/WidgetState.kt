package com.watchhub.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.watchhub.app.data.HealthSnapshot
import com.watchhub.app.data.SnapshotStore
import org.json.JSONObject

/**
 * Hands each widget its data through Glance's own per-widget state.
 *
 * Glance keeps a widget's composition alive between updates, so values read once in
 * provideGlance go stale. Writing the snapshot into the widget's state makes Glance recompose
 * it with the new numbers on every refresh.
 */
object WidgetState {
    private val KEY = stringPreferencesKey("snapshot")

    @Composable
    fun snapshot(context: Context): HealthSnapshot {
        val json = currentState<Preferences>()[KEY]
        return json?.let { runCatching { HealthSnapshot.fromJson(JSONObject(it)) }.getOrNull() }
            ?: SnapshotStore.load(context)
    }

    /** Pushes [snapshot] into every placed Watch Hub widget and redraws it. */
    suspend fun pushAll(context: Context, snapshot: HealthSnapshot) {
        StatusWidgets.push(context)
        val json = snapshot.toJson().toString()
        val manager = GlanceAppWidgetManager(context)
        val widgets: List<Pair<Class<out GlanceAppWidget>, GlanceAppWidget>> = listOf(
            SummaryWidget::class.java to SummaryWidget(),
            StepsWidget::class.java to StepsWidget(),
            HeartWidget::class.java to HeartWidget(),
        )
        for ((cls, widget) in widgets) {
            for (id in manager.getGlanceIds(cls)) {
                updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
                    prefs.toMutablePreferences().apply { this[KEY] = json }
                }
                widget.update(context, id)
            }
        }
    }
}
