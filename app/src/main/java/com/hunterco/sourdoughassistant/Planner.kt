package com.hunterco.sourdoughassistant

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class PlanStep(val name: String, val minutes: String)

private val defaultSteps = listOf(
    PlanStep("Feed starter / build levain", "480"),
    PlanStep("Autolyse and mix", "60"),
    PlanStep("Bulk ferment with folds", "300"),
    PlanStep("Shape", "15"),
    PlanStep("Final proof", "90"),
    PlanStep("Preheat oven", "45"),
    PlanStep("Bake", "45"),
)

private object PlannerStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "planner.json")

    fun load(ctx: Context): List<PlanStep> {
        val f = file(ctx)
        if (!f.exists()) return defaultSteps
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                PlanStep(o.getString("name"), o.getString("minutes"))
            }
        } catch (e: Exception) {
            defaultSteps
        }
    }

    fun save(ctx: Context, steps: List<PlanStep>) {
        val arr = JSONArray()
        steps.forEach { arr.put(JSONObject().put("name", it.name).put("minutes", it.minutes)) }
        file(ctx).writeText(arr.toString())
    }
}

private data class Scheduled(val name: String, val startMs: Long, val endMs: Long)

@Composable
fun PlannerScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val steps = remember { mutableStateListOf<PlanStep>().also { it.addAll(PlannerStore.load(ctx)) } }
    var readyMs by rememberSaveable { mutableStateOf(System.currentTimeMillis() + 24L * 3600 * 1000) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(steps.toList()) { PlannerStore.save(ctx, steps.toList()) }

    val ready = Instant.ofEpochMilli(readyMs).atZone(zone).toLocalDateTime()
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Number)
    val fmt = DateTimeFormatter.ofPattern("EEE h:mm a")

    // Back-to-back steps, working backward from the ready-by time.
    val schedule: List<Scheduled> = run {
        var end = readyMs
        steps.asReversed().map { s ->
            val start = end - (s.minutes.toLongOrNull() ?: 0L) * 60_000L
            Scheduled(s.name, start, end).also { end = start }
        }.asReversed()
    }
    val now = System.currentTimeMillis()
    val startsInPast = schedule.isNotEmpty() && schedule.first().startMs < now

    ToolPage("Bake-day planner", onBack) {
        Text("Bread ready by", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                DatePickerDialog(ctx, { _, y, m, d ->
                    readyMs = ready.withYear(y).withMonth(m + 1).withDayOfMonth(d).atZone(zone).toInstant().toEpochMilli()
                }, ready.year, ready.monthValue - 1, ready.dayOfMonth).show()
            }) { Text(ready.format(DateTimeFormatter.ofPattern("EEE, MMM d"))) }
            OutlinedButton(onClick = {
                TimePickerDialog(ctx, { _, h, m ->
                    readyMs = ready.withHour(h).withMinute(m).atZone(zone).toInstant().toEpochMilli()
                }, ready.hour, ready.minute, false).show()
            }) { Text(ready.format(DateTimeFormatter.ofPattern("h:mm a"))) }
        }

        if (schedule.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Schedule", fontWeight = FontWeight.Bold)
                    schedule.forEach { s ->
                        val st = Instant.ofEpochMilli(s.startMs).atZone(zone).format(fmt)
                        val en = Instant.ofEpochMilli(s.endMs).atZone(zone).format(fmt)
                        Text(s.name, fontWeight = FontWeight.Bold)
                        Text("$st  →  $en", style = MaterialTheme.typography.bodySmall)
                    }
                    if (startsInPast) {
                        Text(
                            "The first step should have started already. Move the ready-by time later or shorten steps.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        Button(onClick = {
            val existing = TimerStore.load(ctx)
            val free = MAX_TIMERS - existing.size
            val upcoming = schedule.filter { it.endMs > System.currentTimeMillis() }
            val use = upcoming.take(maxOf(0, free))
            if (use.isEmpty()) {
                message = if (free <= 0) "No free timer slots. Delete a timer first." else "No upcoming steps to time."
            } else {
                val t0 = System.currentTimeMillis()
                val created = use.map { s ->
                    val ms = s.endMs - t0
                    TimerEngine.start(ctx, TimerItem(UUID.randomUUID().toString(), "${s.name} done", ms, ms, 0L, TimerState.IDLE), t0)
                }
                TimerStore.save(ctx, existing + created)
                message = "Created ${created.size} timer(s)" +
                    if (upcoming.size > use.size) "; ${upcoming.size - use.size} upcoming step(s) skipped (5-timer limit)." else "."
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = schedule.isNotEmpty()) { Text("Create timers for steps") }
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)

        Text("Steps (minutes)", style = MaterialTheme.typography.labelLarge)
        steps.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(s.name, { steps[i] = s.copy(name = it) }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(
                    s.minutes, { steps[i] = s.copy(minutes = it.filter(Char::isDigit).take(4)) },
                    label = { Text("min") }, singleLine = true, keyboardOptions = decimal, modifier = Modifier.width(88.dp),
                )
                IconButton(onClick = { steps.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove step") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { steps.add(PlanStep("New step", "30")) }) { Text("Add step") }
            TextButton(onClick = { steps.clear(); steps.addAll(defaultSteps) }) { Text("Reset to defaults") }
        }
    }
}
