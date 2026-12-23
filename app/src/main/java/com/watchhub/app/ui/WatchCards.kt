package com.watchhub.app.ui

import android.Manifest
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.watchhub.app.ble.CmfCommand
import com.watchhub.app.ble.NotificationApps
import com.watchhub.app.ble.WatchContact
import com.watchhub.app.ble.WatchContacts
import com.watchhub.app.ble.WatchFeatures
import com.watchhub.app.ble.WatchSports
import com.watchhub.app.ble.WatchWeather
import com.watchhub.app.ble.WorkoutTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
private fun Switchy(checked: Boolean, onChange: (Boolean) -> Unit) = Switch(
    checked = checked, onCheckedChange = onChange,
    colors = SwitchDefaults.colors(checkedTrackColor = Palette.Steps, checkedThumbColor = Palette.Bg),
)

/** Weather on the watch: where, on/off, and what it last showed. */
@Composable
internal fun WeatherCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(WatchWeather.isEnabled(context)) }
    var place by remember { mutableStateOf(WatchWeather.place(context)) }
    var shown by remember { mutableStateOf(WatchWeather.lastShown(context)) }
    var city by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun update() = scope.launch {
        busy = true
        val ok = WatchWeather.refresh(context)
        shown = WatchWeather.lastShown(context)
        busy = false
        onMessage(if (ok) "Weather sent to your watch" else "Couldn't get the weather. Check the internet connection and Keep watch connected.")
    }

    fun useHere() = scope.launch {
        busy = true
        val name = WatchWeather.useCurrentLocation(context)
        busy = false
        if (name == null) onMessage("Couldn't find this phone's location. Type a city instead.")
        else { place = name; update() }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) useHere() else onMessage("Location not allowed. You can type a city instead.")
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("Weather", Palette.Oxygen)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Weather on the watch", color = Palette.Text, fontSize = 15.sp)
                    Text("Forecast from Open-Meteo, updated every hour", color = Palette.Muted, fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                Switchy(on) { on = it; WatchWeather.setEnabled(context, it); if (it && place != null) update() }
            }
            if (on) {
                Text(place?.let { "Place: $it" } ?: "Choose a place for the forecast", color = Palette.Text, fontSize = 14.sp)
                shown?.let {
                    val at = Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                    Text("${it.tempC}° ${it.condition} · high ${it.maxC}° low ${it.minC}° · sent $at", color = Palette.Muted, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(enabled = !busy, onClick = {
                        if (WatchWeather.hasLocationPermission(context)) useHere()
                        else locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }) { Text("Use my location") }
                    if (place != null) FilledTonalButton(enabled = !busy, onClick = { update() }) { Text("Update now") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = city, onValueChange = { city = it }, singleLine = true,
                        label = { Text("Or type a city") }, modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(enabled = !busy && city.isNotBlank(), onClick = {
                        scope.launch {
                            busy = true
                            val name = WatchWeather.useCity(context, city)
                            busy = false
                            if (name == null) onMessage("Couldn't find \"$city\"") else { place = name; city = ""; update() }
                        }
                    }) { Text("Set") }
                }
                Text("Only a rounded location (about 1 km) or the city name is sent to Open-Meteo.", color = Palette.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** Lets the user switch notifications off app by app. */
@Composable
internal fun NotificationAppsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NotificationApps(context) }
    var apps by remember { mutableStateOf<List<NotificationApps.App>?>(null) }
    var blocked by remember { mutableStateOf(store.blocked()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { store.apps() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Card,
        title = { Text("Apps that notify the watch", color = Palette.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, label = { Text("Search") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { apps?.forEach { store.setAllowed(it.pkg, true) }; blocked = store.blocked() }) { Text("All on") }
                    TextButton(onClick = { apps?.forEach { store.setAllowed(it.pkg, false) }; blocked = store.blocked() }) { Text("All off") }
                }
                val list = apps
                if (list == null) Text("Loading apps…", color = Palette.Muted)
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list.filter { query.isBlank() || it.label.contains(query, true) }, key = { it.pkg }) { app ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            app.icon?.let { d ->
                                val bmp = remember(app.pkg) { runCatching { d.toBitmap(64, 64).asImageBitmap() }.getOrNull() }
                                bmp?.let { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.label, color = Palette.Text, fontSize = 14.sp, maxLines = 1)
                                if (app.lastSeen > 0) Text("Sent notifications recently", color = Palette.Muted, fontSize = 11.sp)
                            }
                            Switchy(app.pkg !in blocked) { store.setAllowed(app.pkg, it); blocked = store.blocked() }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** Favourite contacts shown on the watch for calling. */
@Composable
internal fun ContactsCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember { WatchContacts(context) }
    var contacts by remember { mutableStateOf(store.load()) }

    fun save(list: List<WatchContact>) {
        contacts = list
        store.save(list)
        val ok = WatchFeatures.send(context, CmfCommand.CONTACTS_SET, store.payload(list))
        onMessage(if (ok) "Contacts sent to your watch" else "Turn on Keep watch connected to set contacts")
    }

    // The system contact picker: no contacts permission needed, only the picked contact is shared.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        context.contentResolver.query(
            uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0) ?: return@use
                val number = c.getString(1) ?: return@use
                if (contacts.none { it.number == number }) save(contacts + WatchContact(name, number))
            }
        }
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Favourite contacts", Palette.Heart)
            Text("Shown on the watch's contacts screen for quick calls (up to ${WatchContacts.MAX}).", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            contacts.forEachIndexed { i, c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = Palette.Text, fontSize = 15.sp)
                        Text(c.number, color = Palette.Muted, fontSize = 12.sp)
                    }
                    if (i > 0) TextButton(onClick = { save(contacts.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) }) }) { Text("↑") }
                    TextButton(onClick = { save(contacts.toMutableList().also { it.removeAt(i) }) }) { Text("Remove") }
                }
            }
            if (contacts.size < WatchContacts.MAX) FilledTonalButton(onClick = {
                picker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
            }) { Text("Add contact") }
        }
    }
}

/** The list of workouts on the watch's workout screen, in order. */
@Composable
internal fun WatchSportsCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember { WatchSports(context) }
    var list by remember { mutableStateOf(store.load()) }
    var adding by remember { mutableStateOf(false) }

    fun save(l: List<Int>) {
        list = l
        store.save(l); store.setManaged()
        val ok = WatchFeatures.send(context, CmfCommand.SPORTS_SET, store.payload(l))
        onMessage(if (ok) "Workout list sent to your watch" else "Turn on Keep watch connected first")
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Workouts on the watch", Palette.Fitness)
            val l = list
            if (l == null) {
                Text("Loading the watch's list… it's read when the watch connects.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            } else {
                Text("The workouts you can start on the watch, in this order (up to ${WatchSports.MAX}).", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                l.forEachIndexed { i, code ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(WorkoutTypes.NAMES[code] ?: "Workout type $code", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (i > 0) TextButton(onClick = { save(l.toMutableList().also { m -> m.add(i - 1, m.removeAt(i)) }) }) { Text("↑") }
                        if (l.size > 1) TextButton(onClick = { save(l.toMutableList().also { it.removeAt(i) }) }) { Text("Remove") }
                    }
                }
                if (l.size < WatchSports.MAX) FilledTonalButton(onClick = { adding = true }) { Text("Add workout") }
            }
        }
    }

    if (adding) {
        val current = list.orEmpty()
        AlertDialog(
            onDismissRequest = { adding = false },
            containerColor = Palette.Card,
            title = { Text("Add a workout", color = Palette.Text) },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(WorkoutTypes.NAMES.entries.filter { it.key !in current }.sortedBy { it.value }.toList(), key = { it.key }) { (code, name) ->
                        TextButton(onClick = { adding = false; save(current + code) }, modifier = Modifier.fillMaxWidth()) {
                            Text(name, color = Palette.Text, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

/** A round preview of a face file, or a plain dial if there is none. */
@Composable
internal fun FaceThumb(file: java.io.File?, size: androidx.compose.ui.unit.Dp, selected: Boolean = false) {
    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, file) {
        value = file?.let { f -> withContext(Dispatchers.IO) { com.watchhub.app.ble.FacePreview.load(f) } }
    }
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).androidx_clipCircle()
            .then(if (selected) Modifier.border(3.dp, Palette.Steps, CircleShape) else Modifier.border(1.dp, Palette.Track, CircleShape))
            .background(androidx.compose.ui.graphics.Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size).androidx_clipCircle())
        else Text("?", color = Palette.Muted, fontSize = 18.sp)
    }
}

/** Pictures of the ready-made designs, kept because drawing one takes a moment. */
private val dialCache = android.util.LruCache<String, com.watchhub.app.ble.FaceScene>(4)
private val artDispatcher = Dispatchers.Default.limitedParallelism(2)
private fun cachedDial(entry: com.watchhub.app.ble.FaceGallery.Entry): com.watchhub.app.ble.FaceScene =
    dialCache.get(entry.name) ?: entry.make().also { dialCache.put(entry.name, it) }

private val designShots = java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>()

@Composable
private fun DesignThumb(entry: com.watchhub.app.ble.FaceGallery.Entry, size: androidx.compose.ui.unit.Dp) {
    val bmp by androidx.compose.runtime.produceState(designShots[entry.name], entry) {
        if (value == null) value = withContext(artDispatcher) {
            designShots.getOrPut(entry.name) {
                val shot = cachedDial(entry).render(java.time.LocalDate.now().atTime(10, 9, 36))
                android.graphics.Bitmap.createScaledBitmap(shot, 168, 168, true).apply { prepareToDraw() }
            }
        }
    }
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).androidx_clipCircle().border(1.dp, Palette.Track, CircleShape).background(androidx.compose.ui.graphics.Color.Black),
    ) {
        androidx.compose.animation.AnimatedVisibility(bmp != null, enter = androidx.compose.animation.fadeIn()) {
            bmp?.let { Image(it.asImageBitmap(), contentDescription = "${entry.name} watch face", modifier = Modifier.size(size).androidx_clipCircle()) }
        }
    }
}

private fun Modifier.androidx_clipCircle() = this.clip(CircleShape)

/** Watch faces: switch between installed ones, and install faces kept in Watch Hub. */
// Only the transfer outlives the screen. A returning card observes the same progress.
private object FaceTransfer {
    var progress by mutableStateOf<String?>(null)
}

@Composable
internal fun WatchFacesCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by com.watchhub.app.ble.WatchLink.status.collectAsState()
    val library = remember { com.watchhub.app.ble.FaceLibrary(context) }
    val faceIds = remember { com.watchhub.app.ble.FaceIds(context) }
    var faces by remember { mutableStateOf<com.watchhub.app.ble.WatchFaceList?>(null) }
    var saved by remember { mutableStateOf(library.list()) }
    var localBusy by remember { mutableStateOf<String?>(null) }
    val busy = FaceTransfer.progress ?: localBusy
    var naming by remember { mutableStateOf<Int?>(null) }
    var namesVersion by remember { mutableStateOf(0) }
    var making by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Int?>(null) } // a face on the watch
    var deleting by remember { mutableStateOf<com.watchhub.app.ble.SavedFace?>(null) } // a saved copy

    suspend fun reload() {
        val s = com.watchhub.app.ble.WatchLink.session ?: return
        faces = runCatching { s.watchFaces() }.getOrNull()
    }
    val uploading = FaceTransfer.progress != null
    LaunchedEffect(link.connected, uploading) {
        if (link.connected && !uploading) reload()
    }
    LaunchedEffect(busy) { busy?.let(onMessage) } // progress shows wherever the page is scrolled to
    // The face may have been changed on the watch while the app was away.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { if (link.connected && busy == null) scope.launch { reload() } }

    val canInstall = busy == null && link.connected && faces != null
    var pending by remember { mutableStateOf<com.watchhub.app.ble.SavedFace?>(null) }
    fun installed(name: String) = faces?.ids?.firstOrNull { faceIds.name(it) == name }
    fun action(name: String) = when {
        installed(name) != null -> "Show"
        faces?.room == false -> "Replace…"
        else -> "Install"
    }

    /** Switches the watch to the face with [id], found in a fresh list. True if the watch now reports it as showing. */
    suspend fun switchTo(s: com.watchhub.app.ble.WatchSession, id: Int): Result<Boolean> = runCatching {
        val at = s.watchFaces().ids.indexOf(id)
        require(at >= 0) { "that face isn't on the watch any more" }
        s.selectWatchFace(at)
        s.watchFaces().also { faces = it }.let { it.ids.getOrNull(it.current) == id }
    }

    suspend fun show(id: Int) {
        val s = com.watchhub.app.ble.WatchLink.session ?: run { onMessage("Connect the watch first"); return }
        localBusy = "Switching…"
        val r = switchTo(s, id)
        localBusy = null
        onMessage(r.fold({ if (it) "Your watch now shows ${faceIds.name(id) ?: "that face"}" else "The watch didn't switch. Try again." }, { "Couldn't change the face: ${it.message}" }))
        if (r.isFailure) reload()
    }

    suspend fun install(face: com.watchhub.app.ble.SavedFace, replace: Int? = null) {
        if (FaceTransfer.progress != null || localBusy != null) return
        val s = com.watchhub.app.ble.WatchLink.session ?: return
        if (replace == null) {
            installed(face.name)?.let { show(it); return }
            if (faces?.room == false) { pending = face; return }
        }
        val expected = faces?.ids
        // Finish the bounded BLE transaction even if Compose disposes this page.
        withContext(kotlinx.coroutines.NonCancellable) {
            FaceTransfer.progress = "Checking watch…"
            var removed = false
            try {
                val bytes = withContext(Dispatchers.IO) { face.file.readBytes() }
                require(bytes.isNotEmpty()) { "Empty face file" }
                val before = s.watchFaces()
                val id = (0xB0..0xFE).first { it !in before.ids }
                if (replace != null) {
                    check(before.ids == expected && !before.room) { "Watch faces changed. Try again." }
                    FaceTransfer.progress = "Removing selected face…"
                    s.removeWatchFace(replace)
                    removed = true
                }
                check(s.watchFaces().room) { "Watch full. Choose a face to replace." }
                s.installWatchFace(bytes, id) { p -> FaceTransfer.progress = "Installing ${face.name}… $p%" }
                check(id in s.watchFaces().ids) { "The watch did not keep the new face." }
                faceIds.set(id, face.name)
                FaceTransfer.progress = "Switching to ${face.name}…"
                val shown = switchTo(s, id).getOrDefault(false)
                onMessage(if (shown) "${face.name} is on your watch" else "${face.name} installed. Tap Show to retry.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage((if (removed) "Old face removed. " else "") + "Install failed: ${e.message}")
            } finally {
                FaceTransfer.progress = null
            }
        }
    }

    /** Makes a new design's file (once) and keeps it with the saved faces. */
    suspend fun save(entry: com.watchhub.app.ble.FaceGallery.Entry): com.watchhub.app.ble.SavedFace? {
        saved.firstOrNull { it.name == entry.name }?.let { return it }
        localBusy = "Making ${entry.name}…"
        val r = withContext(Dispatchers.Default) { runCatching { library.add(entry.name, entry.make().build()) } }
        localBusy = null
        saved = library.list()
        r.exceptionOrNull()?.let { onMessage("Couldn't make ${entry.name}: ${it.message}") }
        return r.getOrNull()
    }

    fun fileFor(id: Int): java.io.File? {
        namesVersion.let { }
        val n = faceIds.name(id) ?: return null
        return saved.firstOrNull { it.name == n }?.file
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.substringBeforeLast('.') ?: "Face"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@rememberLauncherForActivityResult
        if (com.watchhub.app.ble.FacePreview.decode(bytes) == null) { onMessage("That file isn't a Watch Pro 2 face"); return@rememberLauncherForActivityResult }
        library.add(name, bytes)
        saved = library.list()
        onMessage("Added $name to your faces")
    }

    if (making) {
        FaceMaker(onClose = { making = false }) { name ->
            making = false
            saved = library.list()
            onMessage("$name saved. Tap Install under it to put it on your watch.")
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("On your watch", Palette.Rem)
            val f = faces
            when {
                !link.connected -> Text("Connect the watch to see its faces.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                f == null -> Text("Reading the watch's faces…", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                else -> {
                    Text("Tap a face to show it on the watch. Hold it to correct its picture.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(f.ids.size) { i ->
                            val id = f.ids[i]
                            val file = fileFor(id)
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(96.dp)
                                // Always asks the watch, even for the face this list thinks is showing: it may be out of date.
                                .combinedClickable(enabled = busy == null, onLongClick = { naming = id }) { scope.launch { show(id) } }) {
                                FaceThumb(file, 88.dp, selected = i == f.current)
                                Text(
                                    namesVersion.let { faceIds.name(id) } ?: "Face ${i + 1}", color = if (i == f.current) Palette.Steps else Palette.Text,
                                    fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(vertical = 4.dp),
                                )
                                if (file == null) Text("Choose picture", color = Palette.Muted, fontSize = 11.sp, maxLines = 1, modifier = Modifier.androidx_clickable(true) { naming = id }.padding(vertical = 4.dp))
                                if (f.ids.size > 1) Text("Remove", color = Palette.Muted, fontSize = 11.sp, modifier = Modifier.androidx_clickable(busy == null) { removing = id }.padding(6.dp))
                            }
                        }
                    }
                    Text("${f.ids.size} of ${f.max - 1} slots used." + if (f.room) "" else " Remove a face to install another.", color = Palette.Muted, fontSize = 12.sp)
                }
            }
        }
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val designs = com.watchhub.app.ble.FaceGallery.all
            val pager = androidx.compose.foundation.pager.rememberPagerState { designs.size }
            val selected = designs[pager.currentPage]
            val have = saved.any { it.name == selected.name }
            var ambient by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Face studio", Palette.Text)
                Spacer(Modifier.weight(1f))
                Text("%02d / %02d".format(pager.currentPage + 1, designs.size), fontFamily = Mono, color = Palette.Muted, fontSize = 12.sp)
            }
            androidx.compose.foundation.pager.HorizontalPager(state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxWidth()) { page ->
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().graphicsLayer {
                    val distance = kotlin.math.abs(pager.getOffsetDistanceInPages(page)).coerceIn(0f, 1f)
                    scaleX = 1f - .15f * distance
                    scaleY = scaleX
                    alpha = 1f - .65f * distance
                }, contentAlignment = Alignment.Center) {
                    StudioDial(designs[page], ambient, page == pager.settledPage) { ambient = !ambient }
                }
            }
            // One draw pass for the whole index. No animated layout during page drags.
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val pitch = minOf(12.dp.toPx(), size.width / designs.size)
                val start = center.x - (designs.size - 1) * pitch / 2
                designs.indices.forEach { i ->
                    drawCircle(Palette.Track, pitch * .24f, androidx.compose.ui.geometry.Offset(start + i * pitch, center.y))
                }
                val position = pager.currentPage + pager.currentPageOffsetFraction
                drawCircle(Palette.Accent, pitch * .36f, androidx.compose.ui.geometry.Offset(start + position * pitch, center.y))
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                DotText(selected.name, dot = 3.dp)
                Text(selected.about, minLines = 2, color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Segmented(listOf("Active", "Always on"), if (ambient) 1 else 0) { ambient = it == 1 }
            }
            val strip = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(pager.settledPage) { strip.animateScrollToItem((pager.settledPage - 1).coerceAtLeast(0)) }
            androidx.compose.foundation.lazy.LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(designs.size) { i ->
                    androidx.compose.foundation.layout.Box(
                        Modifier.clip(CircleShape).clickable(onClickLabel = "Preview " + designs[i].name) {
                            scope.launch { pager.animateScrollToPage(i) }
                        }.border(2.dp, if (i == pager.currentPage) Palette.Accent else Palette.Card, CircleShape).padding(4.dp)
                    ) { DesignThumb(designs[i], 56.dp) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = busy == null && !have, modifier = Modifier.weight(1f), onClick = {
                    scope.launch { if (save(selected) != null) onMessage(selected.name + " saved") }
                }) { Text(if (have) "Saved" else "Save") }
                androidx.compose.material3.Button(enabled = canInstall, modifier = Modifier.weight(1f), onClick = {
                    scope.launch { save(selected)?.let { install(it) } }
                }) { Text(action(selected.name)) }
            }
            Text(when {
                !link.connected -> "Connect your watch to install. You can save designs offline."
                installed(selected.name) != null -> "Already installed. Tap Show to switch to this face."
                faces?.room == false -> "All slots are full. Tap Replace to choose which face to remove."
                else -> "Swipe to browse. Tap the dial to switch displays. Health values are samples."
            }, color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            busy?.let { Text(it, color = Palette.Steps, fontSize = 13.sp) }
        }
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("Saved in Watch Hub", Palette.Rem)
            if (saved.isEmpty()) Text("No faces saved yet.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            saved.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { face ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            FaceThumb(face.file, 132.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(face.name, color = Palette.Text, fontSize = 14.sp, maxLines = 1)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = canInstall, onClick = { scope.launch { install(face) } }) { Text(action(face.name)) }
                                androidx.compose.material3.IconButton(enabled = busy == null, onClick = { deleting = face }) {
                                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Delete, contentDescription = "Delete ${face.name}", tint = Palette.Muted)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            busy?.let { Text(it, color = Palette.Steps, fontSize = 13.sp) }
            FilledTonalButton(onClick = { making = true }) { Text("Make your own face") }
            FilledTonalButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Add a face file") }
        }
    }
    }

    pending?.let { target ->
        val ids = faces?.ids.orEmpty()
        var chosen by remember(target, ids) { mutableStateOf<Int?>(null) }
        fun label(id: Int) = faceIds.name(id) ?: "Face ${ids.indexOf(id) + 1}"
        AlertDialog(
            onDismissRequest = { pending = null }, containerColor = Palette.Card,
            title = { Text("Install ${target.name}", color = Palette.Text) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Watch full. Choose one face to remove.", color = Palette.Muted)
                    ids.forEachIndexed { index, id ->
                        TextButton(onClick = { chosen = id }) {
                            Text("${index + 1}   ${label(id)}" + if (id == chosen) "  ✓" else "",
                                color = if (id == chosen) Palette.Steps else Palette.Text)
                        }
                    }
                    chosen?.let {
                        Text("${label(it)} will be removed even if installation fails." +
                            if (fileFor(it) == null) " No saved copy on this phone." else "", color = Palette.Text)
                    }
                }
            },
            confirmButton = { TextButton(enabled = canInstall && chosen != null, onClick = {
                val id = chosen ?: return@TextButton
                pending = null
                scope.launch { install(target, id) }
            }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
    removing?.let { id ->
        val name = faceIds.name(id) ?: "Face ${(faces?.ids?.indexOf(id) ?: 0) + 1}"
        AlertDialog(
            onDismissRequest = { removing = null }, containerColor = Palette.Card,
            title = { Text("Remove $name from the watch?", color = Palette.Text) },
            text = {
                Text(
                    if (fileFor(id) != null) "Watch Hub has a saved copy, so you can install it again later."
                    else "Watch Hub has no saved copy of this face. To get it back you would need Nothing X.",
                    color = Palette.Muted, fontSize = 14.sp,
                )
            },
            confirmButton = { TextButton(onClick = {
                removing = null
                scope.launch {
                    val s = com.watchhub.app.ble.WatchLink.session ?: return@launch
                    localBusy = "Removing…"
                    val r = runCatching { s.removeWatchFace(id) }
                    localBusy = null
                    onMessage(r.fold({ "$name removed from the watch" }, { "Couldn't remove it: ${it.message}" }))
                    reload()
                }
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { face ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = Palette.Card,
            title = { Text("Delete the saved copy of ${face.name}?", color = Palette.Text) },
            text = { Text("This only deletes Watch Hub's copy. If the face is on your watch, it stays there.", color = Palette.Muted, fontSize = 14.sp) },
            confirmButton = { TextButton(onClick = { library.delete(face); saved = library.list(); deleting = null }) { Text("Delete copy") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }

    naming?.let { id ->
        AlertDialog(
            onDismissRequest = { naming = null },
            containerColor = Palette.Card,
            title = { Text("Which face is this?", color = Palette.Text) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Pick the saved face it matches, so its preview can be shown.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                    saved.forEach { face ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().androidx_clickable(true) {
                            faceIds.set(id, face.name); namesVersion++; naming = null
                        }.padding(vertical = 6.dp)) {
                            FaceThumb(face.file, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(face.name, color = Palette.Text)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } },
        )
    }
}

private fun Modifier.androidx_clickable(enabled: Boolean, onClick: () -> Unit) = this.clickable(enabled = enabled, onClick = onClick)

/** Quick replies offered on the watch. */
@Composable
internal fun QuickRepliesCard(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val link by com.watchhub.app.ble.WatchLink.status.collectAsState()
    var replies by remember { mutableStateOf<List<String>?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) } // index, or -1 for a new one
    var text by remember { mutableStateOf("") }

    LaunchedEffect(link.connected) {
        if (!link.connected) return@LaunchedEffect
        val s = com.watchhub.app.ble.WatchLink.session ?: return@LaunchedEffect
        replies = runCatching { s.quickReplies() }.getOrNull()
    }

    fun save(list: List<String>) {
        val s = com.watchhub.app.ble.WatchLink.session ?: run { onMessage("Connect the watch first"); return }
        scope.launch {
            val r = runCatching { s.setQuickReplies(list) }
            if (r.isSuccess) { replies = list; onMessage("Quick replies updated") } else onMessage("Couldn't save: ${r.exceptionOrNull()?.message}")
        }
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Quick replies", Palette.Oxygen)
            val l = replies
            if (l == null) Text(if (link.connected) "Reading the watch's quick replies…" else "Connect the watch to edit quick replies.", color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            else {
                l.forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r, color = Palette.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { editing = i; text = r }) { Text("Edit") }
                        if (l.size > 1) TextButton(onClick = { save(l.toMutableList().also { it.removeAt(i) }) }) { Text("Remove") }
                    }
                }
                if (l.size < com.watchhub.app.ble.QuickReplies.MAX) FilledTonalButton(onClick = { editing = -1; text = "" }) { Text("Add reply") }
            }
        }
    }

    editing?.let { idx ->
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = Palette.Card,
            title = { Text(if (idx < 0) "New quick reply" else "Edit quick reply", color = Palette.Text) },
            text = {
                OutlinedTextField(value = text, onValueChange = { if (it.toByteArray().size <= com.watchhub.app.ble.QuickReplies.MAX_BYTES) text = it }, label = { Text("Reply") })
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    val l = replies.orEmpty().toMutableList()
                    if (idx < 0) l += text.trim() else l[idx] = text.trim()
                    editing = null
                    save(l)
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

/** Do Not Disturb on the watch, right now. */
@Composable
internal fun DoNotDisturbRow(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val link by com.watchhub.app.ble.WatchLink.status.collectAsState()
    var on by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(link.connected) {
        if (!link.connected) return@LaunchedEffect
        on = com.watchhub.app.ble.WatchLink.session?.let { s -> runCatching { s.doNotDisturb() }.getOrNull() }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Do Not Disturb", color = Palette.Text, fontSize = 15.sp)
            Text("Silences the watch's alerts", color = Palette.Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switchy(on == true) { v ->
            val s = com.watchhub.app.ble.WatchLink.session ?: run { onMessage("Connect the watch first"); return@Switchy }
            scope.launch {
                val r = runCatching { s.setDoNotDisturb(v) }
                if (r.isSuccess) { on = v; onMessage(if (v) "Do Not Disturb on" else "Do Not Disturb off") }
                else onMessage("Couldn't change Do Not Disturb")
            }
        }
    }
}

@Composable
private fun StudioDial(entry: com.watchhub.app.ble.FaceGallery.Entry, ambient: Boolean, active: Boolean, toggle: () -> Unit) {
    val scene by androidx.compose.runtime.produceState<com.watchhub.app.ble.FaceScene?>(null, entry) {
        value = withContext(artDispatcher) { cachedDial(entry) }
    }
    var minutes by remember(entry) { mutableStateOf<Int?>(null) }
    val dial = scene
    val frame by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, dial, ambient, minutes, active) {
        if (dial == null) return@produceState
        do {
            val now = java.time.LocalDateTime.now()
            val time = minutes?.let { now.withHour(it / 60).withMinute(it % 60).withSecond(0) } ?: now
            value = withContext(artDispatcher) { dial.render(time, if (ambient) dial.still else dial.main).apply { prepareToDraw() } }
            if (!active || minutes != null) break
            kotlinx.coroutines.delay(if (ambient) (60L - now.second) * 1000 else 1000L)
        } while (true)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(222.dp).clip(CircleShape).background(Palette.Bg).border(1.dp, Palette.Border, CircleShape)
                .clickable(onClickLabel = "Switch display", onClick = toggle),
            contentAlignment = Alignment.Center
        ) {
            frame?.let { Image(it.asImageBitmap(), entry.name + if (ambient) " always on" else " active", Modifier.size(218.dp).clip(CircleShape)) }
                ?: androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val time = java.time.LocalTime.now()
            androidx.compose.material3.Slider(
                value = (minutes ?: (time.hour * 60 + time.minute)).toFloat(),
                onValueChange = { minutes = it.toInt() }, valueRange = 0f..1439f,
                modifier = Modifier.weight(1f).semantics { contentDescription = "Preview time" }
            )
            TextButton(onClick = { minutes = null }, modifier = Modifier.semantics { contentDescription = "Return to live time" }) {
                Text(minutes?.let { "Live ↺" } ?: "LIVE", fontFamily = Mono, color = Palette.Text)
            }
        }
    }
}