package com.hunterco.sourdoughassistant

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.UUID

private fun fmtClock(ms: Long): String {
    val total = (ms + 999) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    onBack: () -> Unit,
    onTimers: () -> Unit,
    onFeed: () -> Unit,
    onTemp: () -> Unit,
    onPlanner: () -> Unit,
    onConverter: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Tools", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            listOf(
                "Timers" to onTimers,
                "Starter feed calculator" to onFeed,
                "Dough temperature" to onTemp,
                "Bake-day planner" to onPlanner,
                "Unit converter" to onConverter,
            ).forEach { (label, action) ->
                Button(
                    onClick = action,
                    modifier = Modifier.fillMaxWidth().height(72.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Oven, contentColor = androidx.compose.ui.graphics.Color.White),
                ) { Text(label, style = MaterialTheme.typography.titleLarge) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimersScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var timers by remember { mutableStateOf(TimerStore.load(ctx)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showAdd by remember { mutableStateOf(false) }

    fun commit(list: List<TimerItem>) {
        timers = list
        TimerStore.save(ctx, list)
    }

    fun update(t: TimerItem) = commit(timers.map { if (it.id == t.id) t else it })

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            val cur = timers
            if (cur.any { it.state == TimerState.RUNNING && it.endAt <= now }) {
                commit(cur.map {
                    if (it.state == TimerState.RUNNING && it.endAt <= now)
                        it.copy(state = TimerState.FINISHED, remainingMs = 0L, endAt = 0L) else it
                })
            }
            delay(250)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Timers", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            timers.forEach { t ->
                val remaining = t.remaining(now)
                val ringing = t.id in RingState.ids
                Card(colors = CardDefaults.cardColors(
                    containerColor = if (t.state == TimerState.FINISHED) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                )) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                t.label.ifBlank { "Timer" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = {
                                TimerEngine.delete(ctx, t)
                                commit(timers.filter { it.id != t.id })
                            }) { Icon(Icons.Filled.Delete, "Delete timer") }
                        }
                        Text(
                            if (t.state == TimerState.FINISHED) "Time's up!" else fmtClock(remaining),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                        )
                        LinearProgressIndicator(
                            progress = { if (t.totalMs > 0) remaining.toFloat() / t.totalMs else 0f },
                            modifier = Modifier.fillMaxWidth(),
                            color = Oven,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (t.state) {
                                TimerState.RUNNING -> Button(onClick = { update(TimerEngine.pause(ctx, t, now)) }) { Text("Pause") }
                                TimerState.PAUSED -> Button(onClick = { update(TimerEngine.start(ctx, t, System.currentTimeMillis())) }) { Text("Resume") }
                                TimerState.IDLE -> Button(onClick = { update(TimerEngine.start(ctx, t, System.currentTimeMillis())) }) { Text("Start") }
                                TimerState.FINISHED -> {
                                    if (ringing) Button(onClick = { TimerEngine.stopRinging(ctx, t.id) }) { Text("Stop alarm") }
                                    Button(onClick = {
                                        val r = TimerEngine.reset(ctx, t)
                                        update(TimerEngine.start(ctx, r, System.currentTimeMillis()))
                                    }) { Text("Restart") }
                                }
                            }
                            if (t.state != TimerState.FINISHED) {
                                OutlinedButton(onClick = { update(TimerEngine.reset(ctx, t)) }) { Text("Reset") }
                            }
                        }
                    }
                }
            }

            if (timers.isEmpty()) {
                Text(
                    "No timers yet.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = { showAdd = true },
                enabled = timers.size < MAX_TIMERS,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (timers.size < MAX_TIMERS) "Add timer (${timers.size}/$MAX_TIMERS)" else "Maximum $MAX_TIMERS timers") }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showAdd) {
        AddTimerDialog(
            onDismiss = { showAdd = false },
            onStart = { label, ms ->
                showAdd = false
                val base = TimerItem(UUID.randomUUID().toString(), label, ms, ms, 0L, TimerState.IDLE)
                commit(timers + TimerEngine.start(ctx, base, System.currentTimeMillis()))
            },
        )
    }
}

@Composable
private fun AddTimerDialog(onDismiss: () -> Unit, onStart: (String, Long) -> Unit) {
    var label by remember { mutableStateOf("") }
    var h by remember { mutableStateOf("") }
    var m by remember { mutableStateOf("") }
    var s by remember { mutableStateOf("") }
    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
    val totalSec = (h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New timer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text("Label (e.g. Bulk ferment)") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 30, 60).forEach { min ->
                        AssistChip(
                            onClick = { h = if (min >= 60) "${min / 60}" else ""; m = if (min % 60 > 0) "${min % 60}" else ""; s = "" },
                            label = { Text(if (min >= 60) "${min / 60} h" else "$min min") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(h, { h = it.filter(Char::isDigit).take(3) }, label = { Text("Hours") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
                    OutlinedTextField(m, { m = it.filter(Char::isDigit).take(3) }, label = { Text("Min") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
                    OutlinedTextField(s, { s = it.filter(Char::isDigit).take(3) }, label = { Text("Sec") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onStart(label.trim(), totalSec * 1000) }, enabled = totalSec > 0) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
