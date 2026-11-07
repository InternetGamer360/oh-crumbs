package com.hunterco.sourdoughassistant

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.UUID

private fun fmtG(d: Double): String =
    if (d == Math.rint(d)) d.toLong().toString() else String.format("%.1f", d)

private fun fmtPct(d: Double): String = String.format("%.1f%%", d)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecipeTopBar(
    title: String,
    onBack: () -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.primary,
            titleContentColor = MaterialTheme.colorScheme.onPrimary,
            navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
            actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}

@Composable
fun RecipeList(recipes: List<Recipe>, onBack: () -> Unit, onAdd: () -> Unit, onOpen: (Recipe) -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { RecipeTopBar("Recipes", onBack) },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd, containerColor = Oven, contentColor = Color.White) {
                Icon(Icons.Filled.Add, "New recipe")
            }
        },
    ) { pad ->
        if (recipes.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No recipes yet.\nTap + to add your first one.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(recipes, key = { it.id }) { r ->
                    val m = BakersMath(r)
                    Card(
                        onClick = { onOpen(r) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (r.breadType.isNotBlank()) Text(r.breadType, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Hydration ${fmtPct(m.hydration)} - dough ${fmtG(m.totalWeight)} g",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class IngRow(
    val key: String,
    val category: Category,
    val name: String = "",
    val grams: String = "",
    val hydration: String = "100",
)

@Composable
fun RecipeEditor(initial: Recipe?, onCancel: () -> Unit, onSave: (Recipe) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var breadType by rememberSaveable { mutableStateOf(initial?.breadType ?: "") }
    var method by rememberSaveable { mutableStateOf(initial?.method ?: "") }
    var notes by rememberSaveable { mutableStateOf(initial?.notes ?: "") }
    var countPref by rememberSaveable { mutableStateOf(initial?.countPreferment ?: false) }
    val rows = remember {
        mutableStateListOf<IngRow>().also { list ->
            initial?.items?.forEach {
                list.add(IngRow(it.id, it.category, it.name, fmtG(it.grams), fmtG(it.hydration)))
            }
        }
    }

    fun build(): Recipe = Recipe(
        id = initial?.id ?: UUID.randomUUID().toString(),
        name = name.trim(),
        breadType = breadType.trim(),
        method = method.trim(),
        notes = notes.trim(),
        countPreferment = countPref,
        items = rows.filter { it.name.isNotBlank() || (it.grams.toDoubleOrNull() ?: 0.0) > 0 }.map {
            Ingredient(
                id = it.key,
                category = it.category,
                name = it.name.trim(),
                grams = it.grams.toDoubleOrNull() ?: 0.0,
                hydration = it.hydration.toDoubleOrNull() ?: 100.0,
            )
        },
    )

    val live = BakersMath(build())
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { RecipeTopBar(if (initial == null) "New recipe" else "Edit recipe", onCancel) },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Recipe name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(breadType, { breadType = it }, label = { Text("Bread type (e.g. sourdough, sandwich loaf)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Ingredients (grams)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Baker's % = grams / total flour. Hydration ${fmtPct(live.hydration)} - total flour ${fmtG(live.flourTotal)} g.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Category.entries.forEach { cat ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { rows.add(IngRow(UUID.randomUUID().toString(), cat)) }) {
                        Icon(Icons.Filled.Add, "Add ${cat.title}", tint = Oven)
                    }
                }
                rows.indices.filter { rows[it].category == cat }.forEach { i ->
                    val r = rows[i]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            r.name, { rows[i] = r.copy(name = it) },
                            placeholder = { Text(cat.hint) }, singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            r.grams, { rows[i] = r.copy(grams = it) },
                            label = { Text("g") }, singleLine = true, keyboardOptions = decimal,
                            modifier = Modifier.width(90.dp),
                        )
                        IconButton(onClick = { rows.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            fmtPct(live.pct(r.grams.toDoubleOrNull() ?: 0.0)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (cat == Category.PREFERMENT) {
                            OutlinedTextField(
                                r.hydration, { rows[i] = r.copy(hydration = it) },
                                label = { Text("Its hydration %") }, singleLine = true, keyboardOptions = decimal,
                                modifier = Modifier.width(150.dp),
                            )
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Count preferment flour & water", fontWeight = FontWeight.Bold)
                    Text(
                        "Splits each starter/preferment into its flour and water using its hydration and adds them to total flour and hydration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(countPref, { countPref = it })
            }

            OutlinedTextField(method, { method = it }, label = { Text("Method / steps") }, minLines = 4, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 3, modifier = Modifier.fillMaxWidth())

            Button(onClick = { onSave(build()) }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Save recipe")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun RecipeDetail(recipe: Recipe, onBack: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    var flourTarget by remember { mutableStateOf("") }
    var doughTarget by remember { mutableStateOf("") }
    val m = BakersMath(recipe)
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    val factor: Double = run {
        val f = flourTarget.toDoubleOrNull()
        val d = doughTarget.toDoubleOrNull()
        when {
            f != null && f > 0 && m.flourTotal > 0 -> f / m.flourTotal
            d != null && d > 0 && m.totalWeight > 0 -> d / m.totalWeight
            else -> 1.0
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RecipeTopBar(recipe.name, onBack) {
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (recipe.breadType.isNotBlank()) Text(recipe.breadType, style = MaterialTheme.typography.bodyMedium)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Total flour: ${fmtG(m.flourTotal * factor)} g (100%)")
                    Text("Hydration: ${fmtPct(m.hydration)}")
                    Text("Total dough: ${fmtG(m.totalWeight * factor)} g")
                    if (recipe.countPreferment) {
                        Text("Preferment flour & water counted in totals", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Scale (view only)", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            flourTarget, { flourTarget = it; if (it.isNotEmpty()) doughTarget = "" },
                            label = { Text("Total flour g") }, singleLine = true, keyboardOptions = decimal,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            doughTarget, { doughTarget = it; if (it.isNotEmpty()) flourTarget = "" },
                            label = { Text("Total dough g") }, singleLine = true, keyboardOptions = decimal,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (factor != 1.0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("x${String.format("%.2f", factor)}", modifier = Modifier.weight(1f))
                            TextButton(onClick = { flourTarget = ""; doughTarget = "" }) { Text("Reset") }
                        }
                    }
                }
            }

            Category.entries.forEach { cat ->
                val list = recipe.items.filter { it.category == cat }
                if (list.isNotEmpty()) {
                    Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    list.forEach { ing ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(ing.name.ifBlank { cat.title })
                                if (cat == Category.PREFERMENT) {
                                    Text("${fmtG(ing.hydration)}% hydration", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text("${fmtG(ing.grams * factor)} g", fontWeight = FontWeight.Bold)
                            Text(
                                fmtPct(m.pct(ing.grams)),
                                modifier = Modifier.width(72.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            )
                        }
                    }
                }
            }

            if (recipe.method.isNotBlank()) {
                Text("Method", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(recipe.method)
            }
            if (recipe.notes.isNotBlank()) {
                Text("Notes", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(recipe.notes)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${recipe.name}?") },
            text = { Text("This removes the recipe.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
