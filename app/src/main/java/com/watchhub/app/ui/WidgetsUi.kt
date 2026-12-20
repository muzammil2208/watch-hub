package com.watchhub.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.WatchLink
import com.watchhub.app.ble.WidgetLayout
import com.watchhub.app.ble.WidgetSlot
import kotlinx.coroutines.launch

/** Kinds of widget the watch can show, for naming and drawing previews. */
enum class WidgetType(val label: String, val color: Color, val sample: String, val unit: String) {
    STEPS("Steps", Palette.Steps, "6,240", "steps"),
    ACTIVITY("Activity", Palette.Steps, "72%", "of goal"),
    CALORIES("Calories", Palette.Fitness, "356", "kcal"),
    DISTANCE("Distance", Palette.Fitness, "4.1", "km"),
    HEART_RATE("Heart rate", Palette.Heart, "72", "bpm"),
    SPO2("Blood oxygen", Palette.Oxygen, "98", "%"),
    STRESS("Stress", Palette.Rem, "32", "low"),
    SLEEP("Sleep", Palette.Sleep, "7h 20m", "last night"),
    WEATHER("Weather", Palette.Oxygen, "25°", "sunny"),
    MUSIC("Music", Palette.Rem, "▶", "now playing"),
    WORKOUT("Workout", Palette.Fitness, "Run", "start"),
    BREATHE("Breathe", Palette.Oxygen, "1 min", "relax"),
    ALARM("Alarm", Palette.Fitness, "07:00", "next"),
    TIMER("Timer", Palette.Fitness, "05:00", "timer"),
    STOPWATCH("Stopwatch", Palette.Fitness, "00:00", "stopwatch"),
    BATTERY("Battery", Palette.Steps, "51%", "battery"),
    CALENDAR("Calendar", Palette.Heart, "20", "Sun"),
    WORLD_CLOCK("World clock", Palette.Muted, "09:30", "London"),
    OTHER("Other", Palette.Muted, "•", ""),
}

/** Names the user gave each widget number. */
class WidgetNamesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("widget_names", Context.MODE_PRIVATE)
    fun type(id: Int): WidgetType? = prefs.getString(id.toString(), null)?.let { n -> WidgetType.entries.firstOrNull { it.name == n } }
    fun set(id: Int, t: WidgetType) = prefs.edit().putString(id.toString(), t.name).apply()
    fun label(id: Int) = type(id)?.label ?: "Widget #$id"
    fun known(): List<Int> = prefs.all.keys.mapNotNull { it.toIntOrNull() }
}

/** One widget tile in a page preview. */
@Composable
private fun WidgetTile(type: WidgetType?, id: Int, modifier: Modifier, big: Boolean) {
    val t = type ?: WidgetType.OTHER
    Column(
        modifier.clip(RoundedCornerShape(if (big) 14.dp else 10.dp)).background(Color(0xFF1A1A1D)).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(if (type == null) "#$id" else t.label, color = t.color, fontSize = if (big) 9.sp else 8.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(if (type == null) "?" else t.sample, color = Palette.Text, fontSize = if (big) 15.sp else 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (type != null && t.unit.isNotBlank()) {
                Spacer(Modifier.width(3.dp))
                Text(t.unit, color = Palette.Muted, fontSize = 7.sp, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

/** A drawing of one widget page on the round watch screen. */
@Composable
fun WidgetPagePreview(slots: List<WidgetSlot>, names: WidgetNamesStore, size: Dp, version: Int) {
    version.let { }
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.Black).border(3.dp, Color(0xFF3A3B3F), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = size * 0.13f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val first = slots.firstOrNull()
            if (first != null) WidgetTile(names.type(first.id), first.id, Modifier.fillMaxWidth().heightIn(min = size * 0.26f), big = true)
            val rest = slots.drop(1)
            if (rest.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rest.forEach { s -> WidgetTile(names.type(s.id), s.id, Modifier.weight(1f).heightIn(min = size * 0.22f), big = false) }
            }
        }
    }
}

/** The watch's widget pages: previews, naming, reorder, remove and add. */
@Composable
internal fun WidgetsCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by WatchLink.status.collectAsState()
    val names = remember { WidgetNamesStore(context) }
    var version by remember { mutableIntStateOf(0) }
    var layout by remember { mutableStateOf<WidgetLayout?>(null) }
    var seen by remember { mutableStateOf(setOf<Int>()) }
    var adding by remember { mutableStateOf<Int?>(null) }
    var naming by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(link.connected) {
        if (!link.connected) return@LaunchedEffect
        val s = WatchLink.session ?: return@LaunchedEffect
        layout = runCatching { s.widgets() }.getOrNull()
        layout?.let { l -> seen = seen + l.pages.flatMap { p -> p.slots.map { it.id } } }
    }

    fun save(new: WidgetLayout) {
        val s = WatchLink.session ?: run { onMessage("Connect the watch first"); return }
        scope.launch {
            busy = true
            val r = runCatching { s.setWidgets(new) }
            busy = false
            if (r.isSuccess) { layout = new; onMessage("Widgets updated on your watch") }
            else onMessage("Couldn't change widgets: ${r.exceptionOrNull()?.message}")
        }
    }

    fun edit(page: Int, f: (MutableList<WidgetSlot>) -> Unit) {
        val l = layout ?: return
        val pages = l.pages.toMutableList()
        val slots = pages[page].slots.toMutableList().also(f)
        if (slots.isEmpty()) { onMessage("A page needs at least one widget"); return }
        pages[page] = pages[page].copy(slots = slots.take(WidgetLayout.MAX_PER_PAGE))
        save(l.copy(pages = pages))
    }

    val l = layout
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (!link.connected || l == null) {
        Card {
            Text(if (!link.connected) "Connect the watch to edit its widgets." else "Reading the watch's widgets…", color = Palette.Muted, fontSize = 13.sp)
        }
        return@Column
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Preview", Palette.Steps)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(l.pages.size) { pi ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        WidgetPagePreview(l.pages[pi].slots, names, 150.dp, version)
                        Text("Page ${pi + 1}", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (l.pages.any { p -> p.slots.any { names.type(it.id) == null } }) {
                Text("Tap Name next to a widget and pick what it shows on the watch. That's only for this preview; the watch doesn't change.", color = Palette.Muted, fontSize = 12.sp)
            }
        }
    }

    l.pages.forEachIndexed { pi, page ->
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label("Page ${pi + 1}", Palette.Steps)
                page.slots.forEachIndexed { si, slot ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background((names.type(slot.id) ?: WidgetType.OTHER).color))
                        Text(names.label(slot.id).also { version.let { } }, color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                        TextButton(onClick = { naming = slot.id }) { Text("Name") }
                        if (si > 0) TextButton(enabled = !busy, onClick = { edit(pi) { it.add(si - 1, it.removeAt(si)) } }) { Text("↑") }
                        if (page.slots.size > 1) TextButton(enabled = !busy, onClick = { edit(pi) { it.removeAt(si) } }) { Text("✕") }
                    }
                }
                if (page.slots.size < WidgetLayout.MAX_PER_PAGE)
                    TextButton(enabled = !busy, onClick = { adding = pi }) { Text("+ Add widget") }
            }
        }
    }
    }
    if (l == null) return

    adding?.let { pi ->
        val used = l.pages.flatMap { p -> p.slots.map { it.id } }.toSet()
        val choices = (names.known() + seen).distinct().filter { it !in used }
        AlertDialog(
            onDismissRequest = { adding = null },
            containerColor = Palette.Card,
            title = { Text("Add a widget", color = Palette.Text) },
            text = {
                if (choices.isEmpty()) Text("Every widget Watch Hub has seen is already on a page. Remove one from another page to move it here.", color = Palette.Muted)
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(choices, key = { it }) { id ->
                        TextButton(onClick = { adding = null; edit(pi) { it.add(WidgetSlot(id)) } }, modifier = Modifier.fillMaxWidth()) {
                            Text(names.label(id), color = Palette.Text, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }

    naming?.let { id ->
        AlertDialog(
            onDismissRequest = { naming = null },
            containerColor = Palette.Card,
            title = { Text("What does widget #$id show?", color = Palette.Text) },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(WidgetType.entries.toList(), key = { it.name }) { t ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { names.set(id, t); version++; naming = null }.padding(vertical = 10.dp),
                        ) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(t.color))
                            Spacer(Modifier.width(12.dp))
                            Text(t.label, color = Palette.Text, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } },
        )
    }
}
