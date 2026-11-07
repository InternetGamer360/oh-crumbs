package com.hunterco.sourdoughassistant

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val decimalKb = KeyboardOptions(keyboardType = KeyboardType.Decimal)

internal fun g1(d: Double): String =
    if (d == Math.rint(d)) d.toLong().toString() else String.format("%.1f", d)

/** Accepts "1.5", "1/2" and "1 1/2". */
internal fun parseAmount(s: String): Double? {
    val t = s.trim()
    if (t.isEmpty()) return null
    val parts = t.split(Regex("\\s+"))
    fun frac(p: String): Double? {
        if (!p.contains("/")) return p.toDoubleOrNull()
        val (a, b) = p.split("/").let { it.getOrNull(0) to it.getOrNull(1) }
        val x = a?.toDoubleOrNull() ?: return null
        val y = b?.toDoubleOrNull() ?: return null
        return if (y == 0.0) null else x / y
    }
    return when (parts.size) {
        1 -> frac(parts[0])
        2 -> {
            val w = parts[0].toDoubleOrNull() ?: return null
            val f = frac(parts[1]) ?: return null
            w + f
        }
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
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
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun ResultCard(content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

// ---------------------------------------------------------------- Starter feed calculator

@Composable
fun FeedCalcScreen(onBack: () -> Unit) {
    ToolPage("Starter feed calculator", onBack) {
        var mode by remember { mutableIntStateOf(0) } // 0 = total wanted, 1 = starter on hand
        var a by remember { mutableStateOf("1") }
        var b by remember { mutableStateOf("1") }
        var c by remember { mutableStateOf("1") }
        var amount by remember { mutableStateOf("") }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(mode == 0, { mode = 0 }, label = { Text("Total wanted") })
            FilterChip(mode == 1, { mode = 1 }, label = { Text("Starter on hand") })
        }
        Text("Feeding ratio (starter : flour : water)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(a, { a = it }, label = { Text("Starter") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.weight(1f))
            OutlinedTextField(b, { b = it }, label = { Text("Flour") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.weight(1f))
            OutlinedTextField(c, { c = it }, label = { Text("Water") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(
            amount, { amount = it },
            label = { Text(if (mode == 0) "Total starter wanted (g)" else "Starter you're keeping (g)") },
            singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth(),
        )

        val ra = a.toDoubleOrNull()
        val rb = b.toDoubleOrNull()
        val rc = c.toDoubleOrNull()
        val amt = amount.toDoubleOrNull()
        if (ra != null && rb != null && rc != null && amt != null && ra > 0 && rb >= 0 && rc >= 0 && amt > 0) {
            val starter: Double
            val flour: Double
            val water: Double
            if (mode == 0) {
                val sum = ra + rb + rc
                starter = amt * ra / sum; flour = amt * rb / sum; water = amt * rc / sum
            } else {
                starter = amt; flour = amt * rb / ra; water = amt * rc / ra
            }
            ResultCard {
                Text("Starter: ${g1(starter)} g", fontWeight = FontWeight.Bold)
                Text("Flour: ${g1(flour)} g", fontWeight = FontWeight.Bold)
                Text("Water: ${g1(water)} g", fontWeight = FontWeight.Bold)
                Text("Total: ${g1(starter + flour + water)} g - hydration ${g1(if (rb > 0) rc / rb * 100 else 0.0)}%")
            }
        } else {
            Text(
                "Enter a ratio (starter must be above 0) and an amount.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- Dough temperature calculator

@Composable
fun DoughTempScreen(onBack: () -> Unit) {
    ToolPage("Dough temperature", onBack) {
        var fahrenheit by remember { mutableStateOf(true) }
        var flour by remember { mutableStateOf("") }
        var room by remember { mutableStateOf("") }
        var starter by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("") }
        var friction by remember { mutableStateOf("") }
        val unit = if (fahrenheit) "°F" else "°C"

        fun convert(value: String, delta: Boolean, toF: Boolean): String {
            val v = value.toDoubleOrNull() ?: return value
            val out = when {
                delta -> if (toF) v * 9 / 5 else v * 5 / 9
                toF -> v * 9 / 5 + 32
                else -> (v - 32) * 5 / 9
            }
            return String.format("%.1f", out)
        }

        fun switchUnits(toF: Boolean) {
            if (toF == fahrenheit) return
            flour = convert(flour, false, toF)
            room = convert(room, false, toF)
            starter = convert(starter, false, toF)
            target = convert(target, false, toF)
            friction = convert(friction, true, toF)
            fahrenheit = toF
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(fahrenheit, { switchUnits(true) }, label = { Text("°F") })
            FilterChip(!fahrenheit, { switchUnits(false) }, label = { Text("°C") })
        }
        OutlinedTextField(target, { target = it }, label = { Text("Desired dough temp ($unit)") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(flour, { flour = it }, label = { Text("Flour temp ($unit)") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(room, { room = it }, label = { Text("Room temp ($unit)") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(starter, { starter = it }, label = { Text("Starter / preferment temp ($unit) - optional") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(friction, { friction = it }, label = { Text("Friction factor ($unit) - optional, 0 for hand mixing") }, singleLine = true, keyboardOptions = decimalKb, modifier = Modifier.fillMaxWidth())

        val t = target.toDoubleOrNull()
        val f = flour.toDoubleOrNull()
        val r = room.toDoubleOrNull()
        val s = starter.toDoubleOrNull()
        val fr = friction.toDoubleOrNull() ?: 0.0
        if (t != null && f != null && r != null) {
            val factors = if (s != null) 4 else 3
            val water = factors * t - f - r - (s ?: 0.0) - fr
            ResultCard {
                Text("Water temperature", style = MaterialTheme.typography.labelLarge)
                Text("${String.format("%.1f", water)}$unit", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                val hot = if (fahrenheit) 105.0 else 40.5
                val cold = if (fahrenheit) 33.0 else 0.5
                if (water > hot) Text("Above ${g1(hot)}$unit may harm the starter and yeast.", color = MaterialTheme.colorScheme.error)
                if (water < cold) Text("Below freezing - not achievable. Use colder flour or a cooler target.", color = MaterialTheme.colorScheme.error)
            }
        } else {
            Text(
                "Fill in desired, flour and room temps. Add the starter temp to use the 4-factor formula.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- Unit converter

private data class Ing(val name: String, val gramsPerCup: Double)

private val ingredients = listOf(
    Ing("All-purpose flour", 120.0),
    Ing("Bread flour", 120.0),
    Ing("Whole wheat flour", 113.0),
    Ing("Rye flour", 102.0),
    Ing("Granulated sugar", 198.0),
    Ing("Brown sugar (packed)", 213.0),
    Ing("Powdered sugar", 113.0),
    Ing("Butter", 227.0),
    Ing("Honey", 340.0),
    Ing("Water", 237.0),
    Ing("Milk", 245.0),
    Ing("Vegetable / olive oil", 218.0),
    Ing("Table salt", 288.0),
    Ing("Yeast (dry)", 144.0),
    Ing("Rolled oats", 90.0),
)

private enum class U(val label: String, val cups: Double?, val grams: Double?) {
    CUP("cup", 1.0, null),
    TBSP("tbsp", 1.0 / 16, null),
    TSP("tsp", 1.0 / 48, null),
    ML("mL", 1.0 / 236.588, null),
    FLOZ("fl oz", 1.0 / 8, null),
    G("g", null, 1.0),
    OZ("oz (weight)", null, 28.3495),
}

private fun convertUnit(amount: Double, from: U, to: U, ing: Ing): Double {
    val grams = from.grams?.let { amount * it } ?: (amount * from.cups!! * ing.gramsPerCup)
    return to.grams?.let { grams / it } ?: (grams / ing.gramsPerCup / to.cups!!)
}

@Composable
fun UnitConverterScreen(onBack: () -> Unit) {
    ToolPage("Unit converter", onBack) {
        var ing by remember { mutableStateOf(ingredients[0]) }
        var menu by remember { mutableStateOf(false) }
        var amount by remember { mutableStateOf("1") }
        var from by remember { mutableStateOf(U.CUP) }
        var to by remember { mutableStateOf(U.G) }

        Text("Ingredient", style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) { Text(ing.name) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                ingredients.forEach {
                    DropdownMenuItem(text = { Text(it.name) }, onClick = { ing = it; menu = false })
                }
            }
        }
        OutlinedTextField(
            amount, { amount = it },
            label = { Text("Amount (e.g. 1.5 or 1 1/2)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("From", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            U.entries.forEach { FilterChip(from == it, { from = it }, label = { Text(it.label) }) }
        }
        Text("To", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            U.entries.forEach { FilterChip(to == it, { to = it }, label = { Text(it.label) }) }
        }

        val amt = parseAmount(amount)
        if (amt != null && amt >= 0) {
            val out = convertUnit(amt, from, to, ing)
            ResultCard {
                Text("${amount.trim()} ${from.label} ${ing.name.lowercase()} =", style = MaterialTheme.typography.bodyMedium)
                Text("${if (out < 10) String.format("%.2f", out) else g1(Math.round(out * 10) / 10.0)} ${to.label}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Text("Approximate: ${g1(ing.gramsPerCup)} g per cup.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
