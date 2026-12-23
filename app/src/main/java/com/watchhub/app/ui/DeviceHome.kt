package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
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
fun DeviceHome(syncing: Boolean, onSync: () -> Unit, onOpenWorkouts: () -> Unit, modifier: Modifier = Modifier, reselected: Int = 0) {
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { n -> WatchPage.entries.firstOrNull { it.name == n } }
    val seen = remember { reselected }
    LaunchedEffect(reselected) { if (reselected != seen) pageName = null }

    MorphHost(page, onBack = { pageName = null }, modifier = modifier) { p ->
        if (p != null) MorphPage(p.name, ROW_RADIUS) {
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

private val ROW_RADIUS = 18.dp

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

    // Six fixed sections. Keep them composed so flings only move the scroll layer.
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Column(Modifier.fillMaxWidth().reveal().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DotText("CMF WATCH PRO 2", dot = 3.3.dp)
                Spacer(Modifier.height(6.dp))
                StatusChip(link)
                Spacer(Modifier.height(10.dp))
                WatchIllustration(link.battery, link.connected, faceFile) { open(WatchPage.FACES) }
            }
        }

        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                QuickAction(Icons.Filled.Refresh, if (syncing) "Syncing" else "Sync", busy = syncing) { onSync() }
                QuickAction(Icons.Filled.Search, "Find") {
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

        Column {
            Section("Personalise", open) {
                Row(Icons.Filled.Face, Palette.Rem, "Watch faces", "Switch and install faces", WatchPage.FACES)
                Row(Icons.AutoMirrored.Filled.List, Palette.Steps, "Widgets", "Swipe pages on the watch", WatchPage.WIDGETS)
                Row(Icons.Filled.PlayArrow, Palette.Fitness, "Workouts on the watch", "Workout list on the watch", WatchPage.SPORTS)
            }
        }
        Column {
            Section("Alerts", open) {
                Row(Icons.Filled.Notifications, Palette.Oxygen, "Notifications", if (settings.notificationsOn) "On · apps, music controls" else "Off", WatchPage.NOTIFICATIONS)
                Row(Icons.Filled.Call, Palette.Heart, "Calls and contacts", if (contacts > 0) "$contacts favourite contact${if (contacts == 1) "" else "s"}" else "Call alerts, favourite contacts", WatchPage.CALLS)
                Row(Icons.Filled.Email, Palette.Oxygen, "Quick replies", "Short replies on the watch", WatchPage.QUICK_REPLIES)
                Row(Icons.Filled.DateRange, Palette.Fitness, "Alarms", if (alarms > 0) "$alarms on" else "None set", WatchPage.ALARMS)
            }
        }
        Column {
            Section("Health", open) {
                Row(Icons.Filled.Favorite, Palette.Heart, "Health monitoring", "Heart rate, SpO2, stress, alerts", WatchPage.HEALTH)
                Row(Icons.Filled.Star, Palette.Steps, "Reminders", "Move and drink reminders", WatchPage.REMINDERS)
                Row(Icons.Filled.ThumbUp, Palette.Fitness, "Goals", "Steps, distance, calories", WatchPage.GOALS)
            }
        }
        Column {
            Section("More", open) {
                Row(Icons.Filled.Place, Palette.Oxygen, "Weather", weather?.let { "${it.tempC}° ${it.condition} · ${it.place}" } ?: if (WatchWeather.isEnabled(context)) "On" else "Off", WatchPage.WEATHER)
                Row(Icons.Filled.Settings, Palette.Muted, "Connection", "Keep connected, pairing", WatchPage.CONNECTION)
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

@Composable
private fun WatchIllustration(battery: Int?, connected: Boolean, faceFile: java.io.File?, onStudio: () -> Unit) {
    val face by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, faceFile) {
        value = faceFile?.let { f -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.watchhub.app.ble.FacePreview.load(f) } }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), java.time.ZoneId.systemDefault())
    Box(
        Modifier.fillMaxWidth().height(290.dp).reveal(80),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = 12.dp.toPx()
            val edge = size.minDimension * .55f
            for (i in -18..18) for (j in -12..12) {
                val distance = kotlin.math.sqrt((i*i+j*j).toFloat()) * step
                val fade = (1f - distance / edge).coerceIn(0f,1f)
                if (fade > 0f) drawCircle(Color.White.copy(alpha = .42f * fade), 1.dp.toPx(), center + Offset(i*step, j*step))
            }
        }
        Canvas(Modifier.size(width = 230.dp, height = 290.dp).graphicsLayer()) {
            val w = size.width
            val h = size.height
            val c = Offset(w / 2, h / 2)
            val caseR = w * 0.438f
            val strapW = caseR * 1.02f
            val strap = Brush.horizontalGradient(
                listOf(Color(0xFF222326), Color(0xFF47484A), Color(0xFF3B3C3E), Color(0xFF292A2C), Color(0xFF17181A)),
                c.x - strapW / 2, c.x + strapW / 2
            )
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
            for (top in listOf(true,false)) {
                val path = strapPath(top)
                drawPath(path, strap)
                drawPath(path, Color(0xFF515255), style = Stroke(caseR * .005f))
                val sign = if (top) -1f else 1f
                val y = c.y + sign * caseR * 1.045f
                drawLine(Color(0xFF151517), Offset(c.x - strapW*.46f,y), Offset(c.x + strapW*.46f,y),caseR*.018f)
                for (side in listOf(-1f,1f)) {
                    val x = c.x + side * caseR * .51f
                    drawRoundRect(Color(0xFF535458), Offset(x-caseR*.05f, minOf(y,c.y+sign*caseR*.74f)),
                        Size(caseR*.10f,caseR*.31f), CornerRadius(caseR*.04f))
                }
            }
            for (i in 0..1) {
                val centre = Offset(c.x,c.y + caseR * (1.17f + i*.18f))
                drawCircle(Color(0xFF656669),caseR*.044f,centre + Offset(0f,caseR*.007f))
                drawCircle(Color(0xFF0A0A0B),caseR*.044f,centre)
            }
            rotate(degrees = -32f, pivot = c) {
                val crownH = caseR * 0.30f
                val crownW = caseR * 0.113f
                val neckH = crownH * 0.42f
                // neck from the case to the crown
                drawRoundRect(Color(0xFF3E3F44), Offset(c.x + caseR - 6f, c.y - neckH / 2), Size(crownW * 0.7f + 6f, neckH), CornerRadius(4f))
                // crown body with rounded ends
                val x0 = c.x + caseR + crownW * 0.55f
                drawRoundRect(Color(0xFF55565C), Offset(x0, c.y - crownH / 2), Size(crownW, crownH), CornerRadius(crownW * 0.35f))
                drawRoundRect(Color(0xFF6E6F75), Offset(x0, c.y - crownH / 2), Size(crownW * 0.35f, crownH), CornerRadius(crownW * 0.2f))
                // knurling
                val ridges = 12
                for (k in 1 until ridges) {
                    val y = c.y - crownH / 2 + crownH * k / ridges
                    drawLine(Color(0xFF34353A), Offset(x0 + 2f, y), Offset(x0 + crownW - 2f, y), 2f)
                }
            }
            // Three concentric surfaces catch light along different edges.
            val metal = Brush.sweepGradient(listOf(
                Color(0xFF525356), Color(0xFF2C2D30), Color(0xFF87888B), Color(0xFF434448),
                Color(0xFF626366), Color(0xFFB6B7BA), Color(0xFF636467), Color(0xFF38393C), Color(0xFF525356)
            ), center = c)
            drawCircle(metal, caseR, c)
            drawCircle(Color(0xFF18191B), caseR*.984f,c)
            val bezelR = caseR*.971f
            drawCircle(metal, bezelR,c)
            drawCircle(Brush.linearGradient(
                listOf(Color(0xFF757679),Color(0xFF515255),Color(0xFF323336)),
                c - Offset(caseR,caseR), c + Offset(caseR,caseR)
            ),caseR*.947f,c)
            drawCircle(Color(0xFF18191A),caseR*.817f,c)
            drawCircle(metal,caseR*.805f,c)
            drawCircle(Color.Black,caseR*.795f,c)
            // The bezel is plain except for the small brand text at 8 o'clock.
            drawContext.canvas.nativeCanvas.apply {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(170, 255, 255, 255)
                    textSize = caseR * 0.075f
                    letterSpacing = 0.25f
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    textAlign = android.graphics.Paint.Align.CENTER
                }
                val r = bezelR * 0.906f
                val path = android.graphics.Path().apply {
                    // Centred on 8 o'clock (150° from 3 o'clock), running counter-clockwise so it reads upright.
                    addArc(c.x - r, c.y - r, c.x + r, c.y + r, 150f + 30f, -60f)
                }
                drawTextOnPath("CMF BY NOTHING", path, 0f, paint.textSize * 0.35f, paint)
            }
            val screenR = caseR * .763f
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
            modifier = Modifier.size(154.dp).clip(CircleShape),
        ) else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t.format(DateTimeFormatter.ofPattern("EEE d")).uppercase(), color = Palette.Heart, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
            Text(t.format(DateTimeFormatter.ofPattern("HH:mm")), color = Palette.Text, fontSize = 34.sp, fontWeight = FontWeight.Light)
            Text(
                battery?.let { "$it%" } ?: if (connected) "…" else "–",
                color = if ((battery ?: 100) <= 20) Palette.Heart else Palette.Steps, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    androidx.compose.material3.FilledTonalButton(onClick = onStudio, modifier = Modifier.reveal(130), colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = Palette.Text, contentColor = Palette.Bg)) {
        Box(Modifier.size(7.dp).background(Palette.Accent, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text("Face studio", color = Palette.Bg, fontWeight = FontWeight.SemiBold)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.QuickAction(icon: ImageVector, label: String, active: Boolean = false, busy: Boolean = false, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.9f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 600f), label = "press",
    )
    val fill by androidx.compose.animation.animateColorAsState(if (active) Palette.Text else if (pressed) Palette.Track else Palette.CardHigh, label = "Quick action")
    val tint by androidx.compose.animation.animateColorAsState(if (active) Palette.Bg else Palette.Text, label = "Action icon")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f).reveal(170)) {
        Box(
            Modifier.size(58.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(fill)
                .border(1.dp, if (active) Palette.Text else Palette.Border, CircleShape)
                .clickable(source, androidx.compose.foundation.LocalIndication.current, enabled = !busy, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.Text)
            else Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Palette.Text, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun Section(title: String, open: (WatchPage) -> Unit, content: SectionRows.() -> Unit) {
    val rows = SectionRows().apply(content).rows
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(Palette.Accent))
            Spacer(Modifier.width(8.dp))
            Text(title.uppercase(), color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = Mono, letterSpacing = 1.sp)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Card).border(1.dp, Palette.Border, RoundedCornerShape(22.dp))) {
            rows.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = Palette.Track, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                SettingsRow(r) { open(r.page) }
            }
        }
    }
}

private class RowSpec(val icon: ImageVector, val tint: Color, val title: String, val subtitle: String, val page: WatchPage)

private class SectionRows {
    val rows = mutableListOf<RowSpec>()
    @Suppress("FunctionName")
    fun Row(icon: ImageVector, tint: Color, title: String, subtitle: String, page: WatchPage) {
        rows += RowSpec(icon, tint, title, subtitle, page)
    }
}

@Composable
private fun SettingsRow(r: RowSpec, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.morph(r.page.name, ROW_RADIUS).fillMaxWidth().pressable(ROW_RADIUS, onClick).padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).border(1.dp, Palette.Border, CircleShape), contentAlignment = Alignment.Center) {
            Icon(r.icon, contentDescription = null, tint = if (r.tint == Palette.Accent) Palette.Accent else Palette.Text, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, color = Palette.Text, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
            Text(r.subtitle, color = Palette.Muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Muted)
    }
}
