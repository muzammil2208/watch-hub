package com.watchhub.app.debug

import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.compose
import com.watchhub.app.ui.Palette
import com.watchhub.app.widget.LinkStatus
import com.watchhub.app.widget.StatusWidget

/** The connection widget at typical home screen sizes. */
@Composable
fun DemoWidgets() {
    val now = System.currentTimeMillis()
    val on = LinkStatus(true, true, 82, now)
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        One("2x1 connected", on, DpSize(165.dp, 70.dp))
        One("2x1 not connected", on.copy(connected = false), DpSize(165.dp, 70.dp))
        One("4x1", on, DpSize(350.dp, 70.dp))
        One("2x2 low battery", on.copy(battery = 14), DpSize(165.dp, 165.dp))
        One("2x1 off, never synced", LinkStatus(false, false, null, null), DpSize(165.dp, 70.dp))
    }
}

@Composable
private fun One(name: String, s: LinkStatus, size: DpSize) {
    val context = LocalContext.current
    val views = produceState<android.widget.RemoteViews?>(null) {
        value = StatusWidget().compose(context, size = size, state = preferencesOf(stringPreferencesKey("link") to s.toJson()))
    }
    Text(name, color = Palette.Muted, fontSize = 11.sp)
    views.value?.let { rv -> AndroidView({ c -> FrameLayout(c).apply { addView(rv.apply(c, this)) } }, Modifier.size(size)) }
}
