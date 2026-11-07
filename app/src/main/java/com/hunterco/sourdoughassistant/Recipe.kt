package com.hunterco.sourdoughassistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Category(val title: String, val hint: String) {
    FLOUR("Flour", "e.g. Bread flour, Whole wheat"),
    LIQUID("Liquid", "e.g. Water, Milk"),
    PREFERMENT("Starter / preferment", "e.g. Sourdough starter, Poolish"),
    SALT("Salt", "e.g. Sea salt"),
    FAT("Fat", "e.g. Butter, Olive oil"),
    SWEETENER("Sweetener", "e.g. Honey, Sugar"),
    OTHER("Other", "e.g. Seeds, Cheese"),
}

data class Ingredient(
    val id: String,
    val category: Category,
    val name: String,
    val grams: Double,
    /** Only used for PREFERMENT: its own hydration in percent (100 = equal flour and water). */
    val hydration: Double = 100.0,
)

data class Recipe(
    val id: String,
    val name: String,
    val breadType: String,
    val method: String,
    val notes: String,
    /** When true, a preferment's own flour and water are counted in the totals and baker's %. */
    val countPreferment: Boolean,
    val items: List<Ingredient>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("breadType", breadType)
        put("method", method)
        put("notes", notes)
        put("countPreferment", countPreferment)
        put("items", JSONArray().also { arr ->
            items.forEach {
                arr.put(JSONObject().apply {
                    put("id", it.id)
                    put("category", it.category.name)
                    put("name", it.name)
                    put("grams", it.grams)
                    put("hydration", it.hydration)
                })
            }
        })
    }

    companion object {
        fun fromJson(o: JSONObject): Recipe {
            val arr = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).map {
                val i = arr.getJSONObject(it)
                Ingredient(
                    id = i.getString("id"),
                    category = Category.valueOf(i.getString("category")),
                    name = i.optString("name"),
                    grams = i.optDouble("grams", 0.0),
                    hydration = i.optDouble("hydration", 100.0),
                )
            }
            return Recipe(
                id = o.getString("id"),
                name = o.getString("name"),
                breadType = o.optString("breadType"),
                method = o.optString("method"),
                notes = o.optString("notes"),
                countPreferment = o.optBoolean("countPreferment", false),
                items = items,
            )
        }
    }
}

/** Baker's-percentage math: total flour (all flours, plus preferment flour if counted) = 100%. */
class BakersMath(r: Recipe) {
    private val prefs = r.items.filter { it.category == Category.PREFERMENT }
    val directFlour = r.items.filter { it.category == Category.FLOUR }.sumOf { it.grams }
    val prefFlour = if (r.countPreferment) prefs.sumOf { it.grams * 100.0 / (100.0 + it.hydration) } else 0.0
    val prefWater = if (r.countPreferment) prefs.sumOf { it.grams } - prefFlour else 0.0
    val flourTotal = directFlour + prefFlour
    val liquidTotal = r.items.filter { it.category == Category.LIQUID }.sumOf { it.grams } + prefWater
    val totalWeight = r.items.sumOf { it.grams }
    val hydration: Double get() = if (flourTotal > 0) liquidTotal / flourTotal * 100.0 else 0.0
    fun pct(grams: Double): Double = if (flourTotal > 0) grams / flourTotal * 100.0 else 0.0
}

object RecipeStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "recipes.json")

    @Synchronized
    fun load(ctx: Context): List<Recipe> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { Recipe.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(ctx: Context, list: List<Recipe>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(ctx.filesDir, "recipes.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file(ctx))
    }
}
