package com.hunterco.sourdoughassistant

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Reminders.ensureChannel(this)
        setContent { SourdoughTheme { App() } }
    }

    override fun onResume() {
        super.onResume()
        // Pick up anything logged from a notification while the app was in the background.
        StarterEvents.bump()
    }
}

private sealed interface Screen {
    data object Home : Screen
    data object Tools : Screen
    data object Timers : Screen
    data object ToolFeed : Screen
    data object ToolTemp : Screen
    data object ToolPlanner : Screen
    data object ToolConverter : Screen
    data object List : Screen
    data object Add : Screen
    data class Detail(val id: String) : Screen
    data object Recipes : Screen
    data class RecipeEdit(val id: String?) : Screen
    data class RecipeView(val id: String) : Screen
    data object WeatherLocation : Screen
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(onStarters: () -> Unit, onRecipes: () -> Unit, onTools: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Sourdough Assistant", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            Button(
                onClick = onStarters,
                modifier = Modifier.fillMaxWidth().height(120.dp),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Honey, contentColor = CrustDark),
            ) { Text("Active Starters", style = MaterialTheme.typography.headlineSmall) }
            Button(
                onClick = onRecipes,
                modifier = Modifier.fillMaxWidth().height(120.dp),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Oven),
            ) { Text("Recipes", style = MaterialTheme.typography.headlineSmall) }
            Button(
                onClick = onTools,
                modifier = Modifier.fillMaxWidth().height(120.dp),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Toast, contentColor = Color.White),
            ) { Text("Tools", style = MaterialTheme.typography.headlineSmall) }
        }
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    var starters by remember { mutableStateOf(StarterStore.load(ctx)) }
    var recipes by remember { mutableStateOf(RecipeStore.load(ctx)) }
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        Reminders.scheduleAll(ctx)
    }

    val starterVersion = StarterEvents.version
    androidx.compose.runtime.LaunchedEffect(starterVersion) {
        if (starterVersion > 0) starters = StarterStore.load(ctx)
    }

    fun commit(list: List<Starter>) {
        starters = list
        StarterStore.save(ctx, list)
    }

    // Weather for fed days. Asks for location once, the first time it's needed.
    var pendingWeather by remember { mutableStateOf<Triple<String, Int, (Boolean) -> Unit>?>(null) }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingWeather?.let { (id, day, done) -> Weather.recordIfMissing(ctx, id, day, done) }
        pendingWeather = null
    }
    fun recordWeather(starterId: String, day: Int, onDone: (Boolean) -> Unit = {}) {
        if (WeatherSettings.customPlace(ctx) == null && !Weather.hasLocationPermission(ctx) &&
            !WeatherSettings.askedForLocation(ctx)
        ) {
            WeatherSettings.setAskedForLocation(ctx)
            pendingWeather = Triple(starterId, day, onDone)
            locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else {
            Weather.recordIfMissing(ctx, starterId, day, onDone)
        }
    }

    fun commitRecipes(list: List<Recipe>) {
        recipes = list
        RecipeStore.save(ctx, list)
    }

    when (val s = screen) {
        Screen.Home -> HomeScreen(
            onStarters = { screen = Screen.List },
            onRecipes = { screen = Screen.Recipes },
            onTools = { screen = Screen.Tools },
        )
        Screen.Tools -> {
            BackHandler { screen = Screen.Home }
            ToolsScreen(
                onBack = { screen = Screen.Home },
                onTimers = { screen = Screen.Timers },
                onFeed = { screen = Screen.ToolFeed },
                onTemp = { screen = Screen.ToolTemp },
                onPlanner = { screen = Screen.ToolPlanner },
                onConverter = { screen = Screen.ToolConverter },
            )
        }
        Screen.ToolFeed -> {
            BackHandler { screen = Screen.Tools }
            FeedCalcScreen(onBack = { screen = Screen.Tools })
        }
        Screen.ToolTemp -> {
            BackHandler { screen = Screen.Tools }
            DoughTempScreen(onBack = { screen = Screen.Tools })
        }
        Screen.ToolPlanner -> {
            BackHandler { screen = Screen.Tools }
            PlannerScreen(onBack = { screen = Screen.Tools })
        }
        Screen.ToolConverter -> {
            BackHandler { screen = Screen.Tools }
            UnitConverterScreen(onBack = { screen = Screen.Tools })
        }
        Screen.Timers -> {
            BackHandler { screen = Screen.Tools }
            TimersScreen(onBack = { screen = Screen.Tools })
        }
        Screen.Recipes -> {
            BackHandler { screen = Screen.Home }
            RecipeList(
                recipes = recipes,
                onBack = { screen = Screen.Home },
                onAdd = { screen = Screen.RecipeEdit(null) },
                onOpen = { screen = Screen.RecipeView(it.id) },
            )
        }
        is Screen.RecipeEdit -> {
            val existing = recipes.firstOrNull { it.id == s.id }
            val back = { screen = if (existing != null) Screen.RecipeView(existing.id) else Screen.Recipes }
            BackHandler { back() }
            RecipeEditor(
                initial = existing,
                onCancel = { back() },
                onSave = { r ->
                    commitRecipes(if (existing != null) recipes.map { if (it.id == r.id) r else it } else recipes + r)
                    screen = Screen.RecipeView(r.id)
                },
            )
        }
        is Screen.RecipeView -> {
            BackHandler { screen = Screen.Recipes }
            val r = recipes.firstOrNull { it.id == s.id }
            if (r == null) screen = Screen.Recipes else RecipeDetail(
                recipe = r,
                onBack = { screen = Screen.Recipes },
                onEdit = { screen = Screen.RecipeEdit(r.id) },
                onDelete = {
                    commitRecipes(recipes.filter { it.id != r.id })
                    screen = Screen.Recipes
                },
            )
        }
        Screen.List -> StarterList(
            starters = starters,
            onBack = { screen = Screen.Home },
            onAdd = { screen = Screen.Add },
            onOpen = { screen = Screen.Detail(it.id) },
            onWeatherLocation = { screen = Screen.WeatherLocation },
        )
        Screen.WeatherLocation -> {
            BackHandler { screen = Screen.List }
            WeatherLocationScreen(onBack = { screen = Screen.List })
        }
        Screen.Add -> {
            BackHandler { screen = Screen.List }
            AddStarter(
                onCancel = { screen = Screen.List },
                onSave = { st ->
                    commit(starters + st)
                    Reminders.schedule(ctx, st)
                    screen = Screen.List
                },
            )
        }
        is Screen.Detail -> {
            BackHandler { screen = Screen.List }
            val st = starters.firstOrNull { it.id == s.id }
            if (st == null) screen = Screen.List else StarterDetail(
                starter = st,
                onBack = { screen = Screen.List },
                onToggleFed = { day ->
                    val nowFed = day !in st.fedDays
                    // Un-marking a day clears its outdoor weather; the kitchen temp stays, like the note.
                    val updated = if (nowFed) st.copy(fedDays = st.fedDays + day) else
                        st.copy(fedDays = st.fedDays - day, dayWeather = st.dayWeather - day)
                    commit(starters.map { if (it.id == st.id) updated else it })
                    Reminders.afterLogChange(ctx, updated)
                    if (nowFed) recordWeather(st.id, day)
                },
                onGetWeather = { day, done -> recordWeather(st.id, day, done) },
                onToggleReminders = { on ->
                    val updated = st.copy(remindersOn = on, snoozedUntil = 0L)
                    commit(starters.map { if (it.id == st.id) updated else it })
                    if (on) Reminders.schedule(ctx, updated) else Reminders.cancel(ctx, updated)
                },
                onNote = { day, text, kitchenC ->
                    val t = text.trim()
                    val updated = st.copy(
                        dayNotes = if (t.isEmpty()) st.dayNotes - day else st.dayNotes + (day to t),
                        kitchenTempsC = if (kitchenC == null) st.kitchenTempsC - day else st.kitchenTempsC + (day to kitchenC),
                    )
                    commit(starters.map { if (it.id == st.id) updated else it })
                    // Editing a fed day backfills its weather if it doesn't have any yet.
                    if (day in updated.fedDays && day !in updated.dayWeather) recordWeather(st.id, day)
                },
                onDelete = {
                    Reminders.cancel(ctx, st)
                    commit(starters.filter { it.id != st.id })
                    screen = Screen.List
                },
            )
        }
    }
}

private fun statusColor(s: DayStatus, scheme: androidx.compose.material3.ColorScheme): Color = when (s) {
    DayStatus.FED -> Color(0xFF6E8B3D)
    DayStatus.MISSED -> scheme.error
    DayStatus.DUE -> Oven
    DayStatus.UPCOMING -> scheme.surfaceVariant
}

@Composable
private fun DayDot(status: DayStatus, label: String, size: Int = 28, hasNote: Boolean = false) {
    Box(Modifier.size(size.dp)) {
        Box(
            Modifier.size(size.dp).background(statusColor(status, MaterialTheme.colorScheme), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when (status) {
                DayStatus.FED -> Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size((size * 0.6).dp))
                DayStatus.MISSED -> Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size((size * 0.6).dp))
                else -> Text(label, style = MaterialTheme.typography.labelSmall,
                    color = if (status == DayStatus.DUE) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (hasNote) {
            Box(
                Modifier.align(Alignment.TopEnd).size((size * 0.42).dp)
                    .background(CrustDark, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Edit, null, tint = Color.White, modifier = Modifier.size((size * 0.26).dp))
            }
        }
    }
}

private fun fmtTime(h: Int, m: Int): String =
    java.time.LocalTime.of(h, m).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StarterList(
    starters: List<Starter>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Starter) -> Unit,
    onWeatherLocation: () -> Unit,
) {
    BackHandler { onBack() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Active Starters", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = onWeatherLocation) { Icon(Icons.Filled.Place, "Weather location") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd, containerColor = Oven, contentColor = Color.White) {
                Icon(Icons.Filled.Add, "Log new starter")
            }
        },
    ) { pad ->
        if (starters.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No starters yet.\nTap + to log your first one.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(starters, key = { it.id }) { st ->
                    Card(
                        onClick = { onOpen(st) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(st.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Started ${st.startDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}" +
                                    " - reminder ${fmtTime(st.reminderHour, st.reminderMinute)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (d in st.recentDays()) DayDot(st.statusOf(d), "${d + 1}", hasNote = d in st.dayNotes)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddStarter(onCancel: () -> Unit, onSave: (Starter) -> Unit) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    var name by rememberSaveable { mutableStateOf("") }
    var flour by rememberSaveable { mutableStateOf("") }
    var ratio by rememberSaveable { mutableStateOf("1:1:1") }
    var notes by rememberSaveable { mutableStateOf("") }
    var startMillis by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    val now = LocalDateTime.now()
    var remH by rememberSaveable { mutableStateOf(now.hour) }
    var remM by rememberSaveable { mutableStateOf(0) }

    val start = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDateTime()

    // Days that are already in the past: user must answer fed (true) / missed (false) for each.
    val today = LocalDate.now()
    // Only the first week, or the most recent week for an older starter; earlier days count as missed.
    val startDate = start.toLocalDate()
    val window = maxOf(FEED_DAYS - 1, java.time.temporal.ChronoUnit.DAYS.between(startDate, today).toInt())
        .let { end -> maxOf(0, end - (FEED_DAYS - 1))..end }
    val pastDays = window.filter { startDate.plusDays(it.toLong()).isBefore(today) }
    val answers = remember { mutableStateMapOf<Int, Boolean>() }
    val allAnswered = pastDays.all { answers.containsKey(it) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("New starter") },
                navigationIcon = {
                    IconButton(onClick = onCancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Start", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    DatePickerDialog(ctx, { _, y, m, d ->
                        startMillis = start.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                            .atZone(zone).toInstant().toEpochMilli()
                    }, start.year, start.monthValue - 1, start.dayOfMonth).show()
                }) { Text(start.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))) }
                OutlinedButton(onClick = {
                    TimePickerDialog(ctx, { _, h, m ->
                        startMillis = start.withHour(h).withMinute(m)
                            .atZone(zone).toInstant().toEpochMilli()
                    }, start.hour, start.minute, false).show()
                }) { Text(fmtTime(start.hour, start.minute)) }
            }

            OutlinedTextField(flour, { flour = it }, label = { Text("Flour type") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(ratio, { ratio = it }, label = { Text("Feed ratio (starter:flour:water)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth(), minLines = 3)

            Text("Daily reminder time", style = MaterialTheme.typography.labelLarge)
            OutlinedButton(onClick = {
                TimePickerDialog(ctx, { _, h, m -> remH = h; remM = m }, remH, remM, false).show()
            }) { Text(fmtTime(remH, remM)) }

            if (pastDays.isNotEmpty()) {
                Text("Past feedings - did you feed on these days?", style = MaterialTheme.typography.labelLarge)
                pastDays.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Day ${d + 1} - " + start.toLocalDate().plusDays(d.toLong())
                                .format(DateTimeFormatter.ofPattern("EEE, MMM d")),
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = answers[d] == true,
                            onClick = { answers[d] = true },
                            label = { Text("Yes") },
                        )
                        FilterChip(
                            selected = answers[d] == false,
                            onClick = { answers[d] = false },
                            label = { Text("No") },
                        )
                    }
                }
                if (!allAnswered) {
                    Text(
                        "Answer Yes or No for every past day to save.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Text(
                "You get a reminder every day at this time until you turn reminders off. If a day isn't marked fed, " +
                    "a nudge follows 2 hours later, then a loud alarm 24 hours after that, repeating hourly until you feed. " +
                    "Days you don't mark as fed are marked missed automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
                onClick = {
                    onSave(
                        Starter(
                            id = UUID.randomUUID().toString(),
                            name = name.trim(),
                            startMillis = startMillis,
                            flour = flour.trim(),
                            ratio = ratio.trim(),
                            notes = notes.trim(),
                            reminderHour = remH,
                            reminderMinute = remM,
                            fedDays = pastDays.filter { answers[it] == true }.toSet(),
                        )
                    )
                },
                enabled = name.isNotBlank() && allAnswered,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save starter") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StarterDetail(
    starter: Starter,
    onBack: () -> Unit,
    onToggleFed: (Int) -> Unit,
    onToggleReminders: (Boolean) -> Unit,
    onNote: (day: Int, note: String, kitchenC: Double?) -> Unit,
    onGetWeather: (day: Int, done: (Boolean) -> Unit) -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var noteDay by remember { mutableStateOf<Int?>(null) }
    var noteText by remember { mutableStateOf("") }
    var kitchenText by remember { mutableStateOf("") }
    fun openNote(day: Int) {
        noteText = starter.dayNotes[day] ?: ""
        kitchenText = starter.kitchenTempsC[day]?.let { "%.0f".format(cToF(it)) } ?: ""
        noteDay = day
    }
    val fetchingWeather = remember { mutableStateMapOf<Int, Boolean>() }
    val weatherFailed = remember { mutableStateMapOf<Int, Boolean>() }
    val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    val today = LocalDate.now()
    val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d")
    var showAll by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    val fullScreenBlocked = Build.VERSION.SDK_INT >= 34 &&
        !ctx.getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(starter.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Reminder daily at ${fmtTime(starter.reminderHour, starter.reminderMinute)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        if (starter.remindersOn) "Missed-feeding nudge after 2 hours, alarm after 24 more"
                        else "Reminders and alarms are off",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = starter.remindersOn, onCheckedChange = onToggleReminders)
            }
            if (starter.remindersOn && fullScreenBlocked) {
                Card(
                    onClick = {
                        ctx.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                android.net.Uri.parse("package:${ctx.packageName}"),
                            )
                        )
                    },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        "Full-screen alarms are turned off for this app, so missed-feeding alarms only show " +
                            "as a notification. Tap to allow them.",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (starter.flour.isNotBlank()) Text("Flour: ${starter.flour}")
            if (starter.ratio.isNotBlank()) Text("Ratio: ${starter.ratio}")
            if (starter.notes.isNotBlank()) Text("Notes: ${starter.notes}")
            Spacer(Modifier.height(4.dp))

            val days = if (showAll) starter.allDays(today) else starter.recentDays(today)
            if (days.first > 0) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) "Show recent week only" else "Show all ${starter.allDays(today).last + 1} days")
                }
            } else if (showAll) {
                TextButton(onClick = { showAll = false }) { Text("Show recent week only") }
            }
            for (d in days) {
                val status = starter.statusOf(d, today)
                val canAct = status != DayStatus.UPCOMING // today or past
                Card(
                    onClick = { if (canAct) openNote(d) },
                    enabled = canAct,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DayDot(status, "${d + 1}", size = 36, hasNote = d in starter.dayNotes || d in starter.kitchenTempsC)
                        Column(Modifier.weight(1f)) {
                            Text("Day ${d + 1}", fontWeight = FontWeight.Bold)
                            Text(
                                starter.dateOf(d).format(dateFmt) + " - " + when (status) {
                                    DayStatus.FED -> "Fed"
                                    DayStatus.MISSED -> "Missed"
                                    DayStatus.DUE -> "Due today"
                                    DayStatus.UPCOMING -> "Upcoming"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            starter.dayWeather[d]?.let { w ->
                                val at = Instant.ofEpochMilli(w.atMillis).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFmt)
                                val where = if (w.place == WeatherSettings.PHONE_PLACE) "" else ", ${w.place}"
                                Text("Outside: ${w.summary()}", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Weather at $at$where",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (status == DayStatus.FED && d !in starter.dayWeather) {
                                if (fetchingWeather[d] == true) {
                                    Text("Getting weather...", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    Text(
                                        if (weatherFailed[d] == true) "Couldn't get weather. Tap to retry" else "Get weather",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable {
                                            fetchingWeather[d] = true
                                            onGetWeather(d) { ok ->
                                                fetchingWeather.remove(d)
                                                if (ok) weatherFailed.remove(d) else weatherFailed[d] = true
                                            }
                                        },
                                    )
                                }
                            }
                            starter.kitchenTempsC[d]?.let {
                                Text("Kitchen: ${fmtF(it)}", style = MaterialTheme.typography.bodyMedium)
                            }
                            starter.dayNotes[d]?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (canAct && d !in starter.dayNotes && d !in starter.kitchenTempsC) {
                                Text(
                                    "Tap to add a note or kitchen temp",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (status == DayStatus.FED) {
                            OutlinedButton(onClick = { onToggleFed(d) }) { Text("Fed ✓") }
                        } else if (canAct) {
                            Button(onClick = {
                                onToggleFed(d)
                                openNote(d)
                            }) { Text("Fed") }
                        }
                    }
                }
            }
        }
    }

    noteDay?.let { day ->
        AlertDialog(
            onDismissRequest = { noteDay = null },
            title = { Text("Day ${day + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        kitchenText, { kitchenText = it },
                        label = { Text("Kitchen temp (°F) - optional") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        noteText, { noteText = it },
                        label = { Text("Note") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                val kitchenF = kitchenText.trim().replace(',', '.').toDoubleOrNull()
                val kitchenOk = kitchenText.isBlank() || (kitchenF != null && kitchenF in 20.0..130.0)
                TextButton(
                    enabled = kitchenOk,
                    onClick = { onNote(day, noteText, kitchenF?.let(::fToC)); noteDay = null },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { noteDay = null }) { Text("Skip") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${starter.name}?") },
            text = { Text("This removes the starter, its log and its reminders.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun WeatherLocationScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var custom by remember { mutableStateOf(WeatherSettings.customPlace(ctx)) }
    var hasPermission by remember { mutableStateOf(Weather.hasLocationPermission(ctx)) }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<WeatherPlace>?>(null) }
    var searching by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }

    ToolPage("Weather location", onBack) {
        Text(
            "On days you mark fed, the app records the outdoor temperature and humidity here.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp).fillMaxWidth()) {
                Text("Using", style = MaterialTheme.typography.labelMedium)
                Text(custom?.name ?: "Phone location", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (custom == null && !hasPermission) {
                    Text(
                        "Location access is off, so weather can't be recorded until you allow it or pick a place.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        if (custom != null) {
            OutlinedButton(onClick = {
                WeatherSettings.setCustomPlace(ctx, null)
                custom = null
            }, modifier = Modifier.fillMaxWidth()) { Text("Use phone location") }
        }
        if (custom == null && !hasPermission) {
            Button(
                onClick = { permLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Allow location access") }
        }
        Spacer(Modifier.height(8.dp))
        Text("Or choose a place", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        fun search() {
            if (query.isBlank()) return
            searching = true
            scope.launch {
                results = Weather.searchPlaces(query)
                searching = false
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                query, { query = it }, label = { Text("City or town") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search() }),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { search() }, enabled = !searching) { Text("Search") }
        }
        when {
            searching -> Text("Searching...", style = MaterialTheme.typography.bodySmall)
            results?.isEmpty() == true -> Text(
                "No places found, or no internet connection.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        results?.forEach { place ->
            Card(
                onClick = {
                    WeatherSettings.setCustomPlace(ctx, place)
                    custom = place
                    results = null
                    query = ""
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(place.name, Modifier.padding(14.dp))
            }
        }
        Text(
            "Weather data from Open-Meteo.com (CC BY 4.0).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
