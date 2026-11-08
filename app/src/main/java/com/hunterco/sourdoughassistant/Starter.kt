package com.hunterco.sourdoughassistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val FEED_DAYS = 7

enum class DayStatus { FED, MISSED, DUE, UPCOMING }

data class Starter(
    val id: String,
    val name: String,
    val startMillis: Long,
    val flour: String,
    val ratio: String,
    val notes: String,
    val reminderHour: Int,
    val reminderMinute: Int,
    val fedDays: Set<Int> = emptySet(),
    /** Per-day notes, keyed by day index. */
    val dayNotes: Map<Int, String> = emptyMap(),
) {
    val startDate: LocalDate
        get() = Instant.ofEpochMilli(startMillis).atZone(ZoneId.systemDefault()).toLocalDate()

    fun dateOf(day: Int): LocalDate = startDate.plusDays(day.toLong())

    /** Fed if marked; otherwise Missed once the day has passed, Due today, Upcoming later. */
    fun statusOf(day: Int, today: LocalDate = LocalDate.now()): DayStatus {
        if (day in fedDays) return DayStatus.FED
        val date = dateOf(day)
        return when {
            date.isBefore(today) -> DayStatus.MISSED
            date.isEqual(today) -> DayStatus.DUE
            else -> DayStatus.UPCOMING
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("startMillis", startMillis)
        put("flour", flour)
        put("ratio", ratio)
        put("notes", notes)
        put("reminderHour", reminderHour)
        put("reminderMinute", reminderMinute)
        put("fedDays", JSONArray(fedDays.toList()))
        put("dayNotes", JSONObject().also { o -> dayNotes.forEach { (k, v) -> o.put(k.toString(), v) } })
    }

    companion object {
        fun fromJson(o: JSONObject): Starter {
            val fed = mutableSetOf<Int>()
            val arr = o.optJSONArray("fedDays") ?: JSONArray()
            for (i in 0 until arr.length()) fed.add(arr.getInt(i))
            val notes = mutableMapOf<Int, String>()
            o.optJSONObject("dayNotes")?.let { n ->
                n.keys().forEach { k -> k.toIntOrNull()?.let { notes[it] = n.getString(k) } }
            }
            return Starter(
                dayNotes = notes,
                id = o.getString("id"),
                name = o.getString("name"),
                startMillis = o.getLong("startMillis"),
                flour = o.optString("flour"),
                ratio = o.optString("ratio"),
                notes = o.optString("notes"),
                reminderHour = o.getInt("reminderHour"),
                reminderMinute = o.getInt("reminderMinute"),
                fedDays = fed,
            )
        }
    }
}

/** Simple JSON-file storage, local to the phone. */
object StarterStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "starters.json")

    @Synchronized
    fun load(ctx: Context): List<Starter> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { Starter.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(ctx: Context, list: List<Starter>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(ctx.filesDir, "starters.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file(ctx))
    }
}
