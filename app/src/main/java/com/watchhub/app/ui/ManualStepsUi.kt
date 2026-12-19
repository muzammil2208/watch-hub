package com.watchhub.app.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.data.Format
import com.watchhub.app.data.ManualEntry
import com.watchhub.app.data.ManualSteps
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

/**
 * Adds steps by hand (for example a walk while the watch was charging) and lists the last
 * 7 days of manual entries so they can be deleted. [onChanged] runs after each save or delete.
 */
@Composable
fun AddStepsDialog(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manual = remember { ManualSteps(context) }
    val zone = ZoneId.systemDefault()

    val now = remember { LocalTime.now().withSecond(0).withNano(0) }
    var stepsText by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var start by remember { mutableStateOf(now.minusHours(1).takeIf { it.isBefore(now) } ?: LocalTime.MIDNIGHT) }
    var end by remember { mutableStateOf(now) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<ManualEntry>>(emptyList()) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(reloadKey) {
        entries = runCatching {
            manual.list(LocalDate.now().minusDays(6).atStartOfDay(zone).toInstant(), Instant.now().plusSeconds(60))
        }.getOrDefault(emptyList())
    }

    fun pickDate() {
        DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); error = null },
            date.year, date.monthValue - 1, date.dayOfMonth).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    fun pickTime(initial: LocalTime, set: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, h, m -> set(LocalTime.of(h, m)); error = null },
            initial.hour, initial.minute, true).show()
    }

    fun save() {
        val count = stepsText.trim().toLongOrNull()
        val startI = date.atTime(start).atZone(zone).toInstant()
        val endI = date.atTime(end).atZone(zone).toInstant()
        error = when {
            count == null || count <= 0 -> "Enter a number of steps"
            count > 100_000 -> "That's more than 100,000 steps. Check the number"
            !end.isAfter(start) -> "End time must be after start time"
            endI.isAfter(Instant.now().plusSeconds(60)) -> "End time can't be in the future"
            else -> null
        }
        if (error != null || count == null) return
        saving = true
        scope.launch {
            runCatching { manual.add(startI, endI, count) }
                .onSuccess {
                    stepsText = ""
                    reloadKey++
                    onChanged()
                }
                .onFailure { error = "Couldn't save the steps. Check Watch Hub can add steps in Health Connect" }
            saving = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Card,
        title = { Text("Add steps", color = Palette.Text) },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "For walks your watch missed. They're added to your watch steps and saved in Health Connect.",
                    color = Palette.Muted, fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = stepsText,
                    onValueChange = { v -> stepsText = v.filter { it.isDigit() }.take(6); error = null },
                    label = { Text("Steps") },
                    placeholder = { Text("2500") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val today = LocalDate.now()
                    FilterChip(selected = date == today, onClick = { date = today; error = null }, label = { Text("Today") })
                    FilterChip(selected = date == today.minusDays(1), onClick = { date = today.minusDays(1); error = null }, label = { Text("Yesterday") })
                    FilterChip(
                        selected = date.isBefore(today.minusDays(1)),
                        onClick = ::pickDate,
                        label = { Text(if (date.isBefore(today.minusDays(1))) dateFmt.format(date) else "Other day") },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { pickTime(start) { start = it } }, modifier = Modifier.weight(1f)) {
                        Text("From ${timeFmt.format(start)}")
                    }
                    OutlinedButton(onClick = { pickTime(end) { end = it } }, modifier = Modifier.weight(1f)) {
                        Text("To ${timeFmt.format(end)}")
                    }
                }
                error?.let { Text(it, color = Palette.Heart, fontSize = 13.sp) }

                if (entries.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Added in the last 7 days", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    entries.forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${Format.number(e.count)} steps", color = Palette.Text, fontSize = 14.sp)
                                val s = e.start.atZone(zone)
                                Text(
                                    "${dateFmt.format(s)} · ${timeFmt.format(s)}–${timeFmt.format(e.end.atZone(zone))}" +
                                        " · ${Duration.between(e.start, e.end).toMinutes()} min",
                                    color = Palette.Muted, fontSize = 12.sp,
                                )
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching { manual.delete(e.id) }
                                        .onSuccess { reloadKey++; onChanged() }
                                        .onFailure { error = "Couldn't delete that entry" }
                                }
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete ${e.count} steps", tint = Palette.Muted)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = !saving) { Text(if (saving) "Saving…" else "Add steps") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}
