package com.watchhub.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.FaceBackground
import com.watchhub.app.ble.FaceBuilder
import com.watchhub.app.ble.FaceData
import com.watchhub.app.ble.FaceDesign
import com.watchhub.app.ble.FaceFont
import com.watchhub.app.ble.FaceLayout
import com.watchhub.app.ble.FaceLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

private val COLORS = listOf(
    0xFFFFFFFF, 0xFFD71920, 0xFFFF7A1A, 0xFFFFD23F, 0xFF6BD36B, 0xFF4FC3F7, 0xFF8C9EFF, 0xFFE58CC8, 0xFF9A9A9F,
).map { Color(it) }

/** Design a watch face from scratch, see it live, and save it to the library. */
@Composable
internal fun FaceMaker(onClose: () -> Unit, onSaved: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(FaceDesign()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)
    val shot by produceState<Bitmap?>(null, d) { value = withContext(Dispatchers.Default) { FaceBuilder.render(d, LocalDateTime.now()) } }

    // The system photo picker shares only the photo you choose.
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val b = withContext(Dispatchers.IO) { runCatching { loadPhoto(context, uri) }.getOrNull() }
            if (b == null) error = "Couldn't open that photo" else { error = null; d = d.copy(background = FaceBackground.PHOTO, photo = b) }
        }
    }

    // Start at the preview, wherever the page was scrolled to.
    val top = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { top.bringIntoView() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.bringIntoViewRequester(top)) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth()) { Label("Make a face", Palette.Text) }
                Box(Modifier.size(236.dp).clip(CircleShape).background(Color.Black).border(6.dp, Palette.Border, CircleShape), contentAlignment = Alignment.Center) {
                    shot?.let { Image(it.asImageBitmap(), "Face preview", Modifier.size(224.dp).clip(CircleShape)) }
                }
                Text("The numbers at the bottom are samples; the watch fills in yours.", color = Palette.Muted, fontSize = 12.sp)
            }
        }
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Choice("Background", FaceBackground.entries, d.background, { it.label }) {
                    if (it == FaceBackground.PHOTO) photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else d = d.copy(background = it)
                }
                if (d.background == FaceBackground.PHOTO) {
                    Text("Darken the photo", color = Palette.Muted, fontSize = 12.sp)
                    Slider(
                        d.dim, { d = d.copy(dim = it) }, valueRange = 0f..0.8f,
                        colors = SliderDefaults.colors(thumbColor = Palette.Text, activeTrackColor = Palette.Text, inactiveTrackColor = Palette.Track),
                    )
                }
                Choice("Time", FaceLayout.entries, d.layout, { it.label }) { d = d.copy(layout = it) }
                Choice("Font", FaceFont.entries, d.font, { it.label }) { d = d.copy(font = it) }
                Swatches("Time colour", d.ink) { d = d.copy(ink = it) }
                Swatches("Accent colour", d.accent) { d = d.copy(accent = it) }
            }
        }
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show the date", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(d.showDate, { d = d.copy(showDate = it) }, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Steps, checkedThumbColor = Palette.Bg))
                }
                Text("Show up to 3 values, in the order you tap them", color = Palette.Muted, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FaceData.entries.forEach { v ->
                        FilterChip(v in d.data, enabled = v in d.data || d.data.size < 3, label = { Text(v.label, fontSize = 12.sp) }, onClick = {
                            d = d.copy(data = if (v in d.data) d.data - v else d.data + v)
                        })
                    }
                }
                OutlinedTextField(d.name, { d = d.copy(name = it.take(14)) }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = Palette.Text, fontSize = 13.sp) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !saving, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.Text, contentColor = Palette.Bg),
                        onClick = {
                            saving = true
                            scope.launch {
                                val r = withContext(Dispatchers.Default) {
                                    runCatching { FaceLibrary(context).add(d.name, FaceBuilder.build(d)).name }
                                }
                                saving = false
                                r.fold(onSaved) { error = "Couldn't make the face: ${it.message}" }
                            }
                        },
                    ) { Text(if (saving) "Saving…" else "Save face") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onClose) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun <T> Choice(title: String, all: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Palette.Muted, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            all.forEach { o -> FilterChip(o == selected, { onPick(o) }, { Text(label(o), fontSize = 12.sp) }) }
        }
    }
}

@Composable
private fun Swatches(title: String, selected: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Palette.Muted, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            COLORS.forEach { c ->
                val on = c.toArgb() == selected
                Box(
                    Modifier.size(36.dp).border(2.dp, if (on) Palette.Text else Color.Transparent, CircleShape).clickable { onPick(c.toArgb()) },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(26.dp).clip(CircleShape).background(c)) }
            }
        }
    }
}

/** The photo, scaled down so its short side is about the watch's screen size. */
private fun loadPhoto(context: Context, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { dec, info, _ ->
        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = FaceBuilder.SIZE * 1.5f / minOf(info.size.width, info.size.height)
        if (k < 1f) dec.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
    }
