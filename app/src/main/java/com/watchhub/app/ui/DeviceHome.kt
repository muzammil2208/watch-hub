package com.watchhub.app.ui

import androidx.compose.animation.togetherWith
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.CmfCommand
import com.watchhub.app.ble.WatchAlarms
import com.watchhub.app.ble.WatchContacts
import com.watchhub.app.ble.WatchFeatures
import com.watchhub.app.ble.WatchLink
import com.watchhub.app.ble.WatchSettings
import com.watchhub.app.ble.WatchWeather
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The companion app's home: the watch, its status, quick actions, and every watch setting
 * grouped into pages.
 */
@Composable
fun DeviceHome(syncing: Boolean, onSync: () -> Unit, onOpenWorkouts: () -> Unit, modifier: Modifier = Modifier) {
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { n -> WatchPage.entries.firstOrNull { it.name == n } }
    BackHandler(enabled = page != null) { pageName = null }

    androidx.compose.animation.AnimatedContent(
        targetState = page,
        transitionSpec = {
            val spec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(320, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            if (targetState != null) {
                (androidx.compose.animation.slideInHorizontally(spec) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)))
                    .togetherWith(androidx.compose.animation.slideOutHorizontally(spec) { -it / 5 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)))
            } else {
                (androidx.compose.animation.slideInHorizontally(spec) { -it / 5 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)))
                    .togetherWith(androidx.compose.animation.slideOutHorizontally(spec) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)))
            }
        },
        modifier = modifier,
        label = "devicePages",
    ) { p ->
        if (p != null) {
            Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) {
                    IconButton(onClick = { pageName = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Text)
                    }
                    Text(p.title, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                }
                WatchPageContent(p, Modifier.weight(1f))
            }
        } else {
            HomeList(syncing, onSync, onOpenWorkouts) { pageName = it.name }
        }
    }
}

@Composable
private fun HomeList(syncing: Boolean, onSync: () -> Unit, onOpenWorkouts: () -> Unit, open: (WatchPage) -> Unit) {
    val modifier = Modifier
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by WatchLink.status.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    var dnd by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(message) { if (message != null) { delay(3500); message = null } }
    var faceFile by remember { mutableStateOf<java.io.File?>(null) }
    LaunchedEffect(link.connected) {
        if (!link.connected) return@LaunchedEffect
        val s = WatchLink.session ?: return@LaunchedEffect
        dnd = runCatching { s.doNotDisturb() }.getOrNull()
        // Show the face that's on the watch, if Watch Hub has its file.
        val list = runCatching { s.watchFaces() }.getOrNull()
        val name = list?.ids?.getOrNull(list.current)?.let { com.watchhub.app.ble.FaceIds(context).name(it) }
        faceFile = name?.let { n -> com.watchhub.app.ble.FaceLibrary(context).list().firstOrNull { it.name == n }?.file }
    }
    val settings = remember { WatchSettings(context) }
    val contacts = remember { WatchContacts(context).load().size }
    val alarms = remember { WatchAlarms(context).load().count { it.enabled } }
    val weather = remember { WatchWeather.lastShown(context) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DotText("CMF WATCH PRO 2", dot = 4.dp)
                Spacer(Modifier.height(6.dp))
                StatusChip(link)
                Spacer(Modifier.height(18.dp))
                WatchIllustration(battery = link.battery, connected = link.connected, faceFile = faceFile)
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                QuickAction(Icons.Filled.Refresh, if (syncing) "Syncing" else "Sync", busy = syncing) { onSync() }
                QuickAction(Icons.Filled.Search, "Find watch") {
                    message = if (WatchFeatures.send(context, CmfCommand.FIND_WATCH)) "Ringing your watch…" else "Turn on Keep watch connected first"
                }
                QuickAction(Icons.Filled.Notifications, if (dnd == true) "DND on" else "DND off", active = dnd == true) {
                    val s = WatchLink.session
                    if (s == null) message = "Connect the watch first"
                    else scope.launch {
                        val v = dnd != true
                        if (runCatching { s.setDoNotDisturb(v) }.isSuccess) { dnd = v; message = if (v) "Do Not Disturb on" else "Do Not Disturb off" }
                        else message = "Couldn't change Do Not Disturb"
                    }
                }
                QuickAction(Icons.Filled.PlayArrow, "Workout") { onOpenWorkouts() }
            }
            message?.let {
                Text(it, color = Palette.Steps, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }

        item {
            Section("Personalise") {
                Row(Icons.Filled.Face, Palette.Rem, "Watch faces", "Switch and install faces") { open(WatchPage.FACES) }
                Row(Icons.AutoMirrored.Filled.List, Palette.Steps, "Widgets", "Swipe pages on the watch") { open(WatchPage.WIDGETS) }
                Row(Icons.Filled.PlayArrow, Palette.Fitness, "Workouts on the watch", "Workout list on the watch") { open(WatchPage.SPORTS) }
            }
        }
        item {
            Section("Alerts") {
                Row(Icons.Filled.Notifications, Palette.Oxygen, "Notifications", if (settings.notificationsOn) "On · apps, music controls" else "Off") { open(WatchPage.NOTIFICATIONS) }
                Row(Icons.Filled.Call, Palette.Heart, "Calls and contacts", if (contacts > 0) "$contacts favourite contact${if (contacts == 1) "" else "s"}" else "Call alerts, favourite contacts") { open(WatchPage.CALLS) }
                Row(Icons.Filled.Email, Palette.Oxygen, "Quick replies", "Short replies on the watch") { open(WatchPage.QUICK_REPLIES) }
                Row(Icons.Filled.DateRange, Palette.Fitness, "Alarms", if (alarms > 0) "$alarms on" else "None set") { open(WatchPage.ALARMS) }
            }
        }
        item {
            Section("Health") {
                Row(Icons.Filled.Favorite, Palette.Heart, "Health monitoring", "Heart rate, SpO2, stress, alerts") { open(WatchPage.HEALTH) }
                Row(Icons.Filled.Star, Palette.Steps, "Reminders", "Move and drink reminders") { open(WatchPage.REMINDERS) }
                Row(Icons.Filled.ThumbUp, Palette.Fitness, "Goals", "Steps, distance, calories") { open(WatchPage.GOALS) }
            }
        }
        item {
            Section("More") {
                Row(Icons.Filled.Place, Palette.Oxygen, "Weather", weather?.let { "${it.tempC}° ${it.condition} · ${it.place}" } ?: if (WatchWeather.isEnabled(context)) "On" else "Off") { open(WatchPage.WEATHER) }
                Row(Icons.Filled.Settings, Palette.Muted, "Connection", "Keep connected, pairing") { open(WatchPage.CONNECTION) }
            }
        }
    }
}

@Composable
private fun StatusChip(link: WatchLink.Status) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.Card).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (link.connected) Palette.Steps else Palette.Muted))
        Spacer(Modifier.width(8.dp))
        val text = when {
            link.connected -> listOfNotNull(
                "Connected",
                Regex("synced \\d{1,2}:\\d{2}").find(link.text)?.value,
                link.battery?.let { "$it%" },
            ).joinToString(" · ")
            link.running -> link.text
            else -> "Not connected"
        }
        Text(text, color = Palette.Text, fontSize = 13.sp)
    }
}

/** Bezel colours the Watch Pro 2 comes in; tap the drawing to match yours. */
private val BEZELS = listOf(
    "Dark grey" to Color(0xFF3A3B3F),
    "Ash grey" to Color(0xFFB9B8B3),
    "Orange" to Color(0xFFE8622C),
    "Blue" to Color(0xFF3D5A8C),
)

/**
 * A drawing of the CMF Watch Pro 2 (round screen, swappable bezel, crown on the right) showing
 * the phone's time and the watch's battery. Drawn in code: no product photos are bundled.
 */
@Composable
private fun WatchIllustration(battery: Int?, connected: Boolean, faceFile: java.io.File? = null) {
    val face by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, faceFile) {
        value = faceFile?.let { f -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.watchhub.app.ble.FacePreview.load(f) } }
    }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("watch_look", android.content.Context.MODE_PRIVATE) }
    var bezelIndex by remember { mutableStateOf(prefs.getInt("bezel", 0).coerceIn(0, BEZELS.lastIndex)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val t = LocalDateTime.now()
    val bezel = BEZELS[bezelIndex].second

    Box(
        Modifier.size(width = 230.dp, height = 290.dp).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
        ) {
            bezelIndex = (bezelIndex + 1) % BEZELS.size
            prefs.edit().putInt("bezel", bezelIndex).apply()
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val c = Offset(w / 2, h / 2)
            val caseR = w * 0.40f
            val strapW = caseR * 1.05f
            val strap = Color(0xFF202023)
            val strapEdge = Color(0xFF2B2B2F)
            // Straps, slightly tapered, with lugs into the case.
            fun strapPath(top: Boolean) = androidx.compose.ui.graphics.Path().apply {
                val y0 = if (top) 0f else h
                val y1 = if (top) c.y - caseR * 0.55f else c.y + caseR * 0.55f
                val narrow = strapW * 0.86f
                moveTo(c.x - narrow / 2, y0)
                lineTo(c.x + narrow / 2, y0)
                lineTo(c.x + strapW / 2, y1)
                lineTo(c.x - strapW / 2, y1)
                close()
            }
            drawPath(strapPath(true), strap)
            drawPath(strapPath(false), strap)
            drawPath(strapPath(true), strapEdge, style = Stroke(2f))
            drawPath(strapPath(false), strapEdge, style = Stroke(2f))
            // Holes in the lower strap.
            for (i in 0 until 3) drawCircle(Color(0xFF111113), 5f, Offset(c.x, h - 18f - i * 26f))
            // Crown: one knurled crown at about 2 o'clock, pointing out from the centre.
            rotate(degrees = -32f, pivot = c) {
                val crownH = caseR * 0.30f
                val crownW = caseR * 0.13f
                val neckH = crownH * 0.42f
                // neck from the case to the crown
                drawRoundRect(Color(0xFF3E3F44), Offset(c.x + caseR - 6f, c.y - neckH / 2), Size(crownW * 0.7f + 6f, neckH), CornerRadius(4f))
                // crown body with rounded ends
                val x0 = c.x + caseR + crownW * 0.55f
                drawRoundRect(Color(0xFF55565C), Offset(x0, c.y - crownH / 2), Size(crownW, crownH), CornerRadius(crownW * 0.35f))
                drawRoundRect(Color(0xFF6E6F75), Offset(x0, c.y - crownH / 2), Size(crownW * 0.35f, crownH), CornerRadius(crownW * 0.2f))
                // knurling
                val ridges = 7
                for (k in 1 until ridges) {
                    val y = c.y - crownH / 2 + crownH * k / ridges
                    drawLine(Color(0xFF34353A), Offset(x0 + 2f, y), Offset(x0 + crownW - 2f, y), 2f)
                }
            }
            // Case (metal), bezel ring with minute marks, then the screen.
            drawCircle(Color(0xFF2A2A2E), caseR, c)
            drawCircle(Color(0xFF4A4A50), caseR, c, style = Stroke(3f))
            val bezelR = caseR * 0.93f
            drawCircle(bezel, bezelR, c)
            drawCircle(Color.Black.copy(alpha = 0.18f), bezelR, c, style = Stroke(caseR * 0.02f))
            // The bezel is plain except for the small brand text at 8 o'clock.
            drawContext.canvas.nativeCanvas.apply {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(170, 255, 255, 255)
                    textSize = caseR * 0.075f
                    letterSpacing = 0.25f
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    textAlign = android.graphics.Paint.Align.CENTER
                }
                val r = bezelR * 0.915f
                val path = android.graphics.Path().apply {
                    // Centred on 8 o'clock (150° from 3 o'clock), running counter-clockwise so it reads upright.
                    addArc(c.x - r, c.y - r, c.x + r, c.y + r, 150f + 30f, -60f)
                }
                drawTextOnPath("CMF BY NOTHING", path, 0f, paint.textSize * 0.35f, paint)
            }
            val screenR = caseR * 0.78f
            drawCircle(Color(0xFF050505), screenR + 4f, c)
            drawCircle(Color.Black, screenR, c)
            // Battery arc around the screen edge.
            if (battery != null) drawArc(
                if (battery <= 20) Palette.Heart else Palette.Steps, -90f, 360f * battery / 100f, false,
                Offset(c.x - screenR + 10f, c.y - screenR + 10f), Size((screenR - 10f) * 2, (screenR - 10f) * 2),
                style = Stroke(5f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
            // A soft reflection on the glass.
            drawArc(Color.White.copy(alpha = 0.05f), 200f, 70f, false, Offset(c.x - screenR + 18f, c.y - screenR + 18f), Size((screenR - 18f) * 2, (screenR - 18f) * 2), style = Stroke(10f))
        }
        val shown = face
        if (shown != null) androidx.compose.foundation.Image(
            shown.asImageBitmap(), contentDescription = "Current watch face",
            modifier = Modifier.size(144.dp).clip(CircleShape),
        ) else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t.format(DateTimeFormatter.ofPattern("EEE d")).uppercase(), color = Palette.Heart, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
            Text(t.format(DateTimeFormatter.ofPattern("HH:mm")), color = Palette.Text, fontSize = 34.sp, fontWeight = FontWeight.Light)
            Text(
                battery?.let { "$it%" } ?: if (connected) "…" else "–",
                color = if ((battery ?: 100) <= 20) Palette.Heart else Palette.Steps, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
    Text("${BEZELS[bezelIndex].first} bezel · tap to change", color = Palette.Muted, fontSize = 11.sp)
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, active: Boolean = false, busy: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(78.dp)) {
        Box(
            Modifier.size(58.dp).clip(CircleShape).background(if (active) Palette.Text else Palette.Bg)
                .border(1.dp, if (active) Palette.Text else Palette.Border, CircleShape)
                .clickable(enabled = !busy, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.Text)
            else Icon(icon, contentDescription = label, tint = if (active) Palette.Bg else Palette.Text)
        }
        Spacer(Modifier.height(6.dp))
        Text(label.uppercase(), color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono, letterSpacing = 1.2.sp, maxLines = 1)
    }
}

@Composable
private fun Section(title: String, content: SectionRows.() -> Unit) {
    val rows = SectionRows().apply(content).rows
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(Palette.Accent))
            Spacer(Modifier.width(8.dp))
            Text(title.uppercase(), color = Palette.Muted, fontSize = 11.sp, fontFamily = Mono, letterSpacing = 1.6.sp)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Card).border(1.dp, Palette.Border, RoundedCornerShape(22.dp))) {
            rows.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = Palette.Track, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                SettingsRow(r)
            }
        }
    }
}

private class RowSpec(val icon: ImageVector, val tint: Color, val title: String, val subtitle: String, val onClick: () -> Unit)

private class SectionRows {
    val rows = mutableListOf<RowSpec>()
    @Suppress("FunctionName")
    fun Row(icon: ImageVector, tint: Color, title: String, subtitle: String, onClick: () -> Unit) {
        rows += RowSpec(icon, tint, title, subtitle, onClick)
    }
}

@Composable
private fun SettingsRow(r: RowSpec) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = r.onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).border(1.dp, Palette.Border, CircleShape), contentAlignment = Alignment.Center) {
            Icon(r.icon, contentDescription = null, tint = if (r.tint == Palette.Accent) Palette.Accent else Palette.Text, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, color = Palette.Text, fontSize = 16.sp)
            Text(r.subtitle, color = Palette.Muted, fontSize = 12.sp, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Muted)
    }
}
