package com.hunterco.sourdoughassistant

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Length of the first schedule, and of the rolling window shown after it. */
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
    /** Daily reminder, missed-feeding nudge and alarm. Optional in saved data, on by default. */
    val remindersOn: Boolean = true,
    /** While in the future, the missed-feeding alarm stays quiet until this time. 0 = not snoozed. */
    val snoozedUntil: Long = 0L,
    /** Day whose missed-feeding alarm was dismissed, so it stops repeating. -1 = none. */
    val alarmDismissedDay: Int = -1,
    /** Outdoor weather recorded on fed days, keyed by day index. Optional in saved data. */
    val dayWeather: Map<Int, DayWeather> = emptyMap(),
    /** Kitchen temperature typed in by the user (°C), keyed by day index. Optional in saved data. */
    val kitchenTempsC: Map<Int, Double> = emptyMap(),
) {
    val startDate: LocalDate
        get() = Instant.ofEpochMilli(startMillis).atZone(ZoneId.systemDefault()).toLocalDate()

    fun dateOf(day: Int): LocalDate = startDate.plusDays(day.toLong())

    /** Day index of a date: 0 is the start date. Negative before the start. */
    fun dayIndexOf(date: LocalDate): Int = ChronoUnit.DAYS.between(startDate, date).toInt()

    /** Every day from the start through today (at least the first $FEED_DAYS days). */
    fun allDays(today: LocalDate = LocalDate.now()): IntRange =
        0..maxOf(FEED_DAYS - 1, dayIndexOf(today))

    /** The first $FEED_DAYS days, then a rolling window of the most recent $FEED_DAYS days. */
    fun recentDays(today: LocalDate = LocalDate.now()): IntRange {
        val end = allDays(today).last
        return maxOf(0, end - (FEED_DAYS - 1))..end
    }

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
        put("remindersOn", remindersOn)
        put("snoozedUntil", snoozedUntil)
        put("alarmDismissedDay", alarmDismissedDay)
        put("dayWeather", JSONObject().also { o -> dayWeather.forEach { (k, v) -> o.put(k.toString(), v.toJson()) } })
        put("kitchenTempsC", JSONObject().also { o -> kitchenTempsC.forEach { (k, v) -> o.put(k.toString(), v) } })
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
            val weather = mutableMapOf<Int, DayWeather>()
            o.optJSONObject("dayWeather")?.let { n ->
                n.keys().forEach { k ->
                    val d = k.toIntOrNull() ?: return@forEach
                    n.optJSONObject(k)?.let { DayWeather.fromJson(it) }?.let { weather[d] = it }
                }
            }
            val kitchen = mutableMapOf<Int, Double>()
            o.optJSONObject("kitchenTempsC")?.let { n ->
                n.keys().forEach { k -> k.toIntOrNull()?.let { d -> n.optDouble(k).takeIf { !it.isNaN() }?.let { kitchen[d] = it } } }
            }
            return Starter(
                dayWeather = weather,
                kitchenTempsC = kitchen,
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
                remindersOn = o.optBoolean("remindersOn", true),
                snoozedUntil = o.optLong("snoozedUntil", 0L),
                alarmDismissedDay = o.optInt("alarmDismissedDay", -1),
            )
        }
    }
}

/** Bumped when starters change outside the UI (for example from a notification button). */
object StarterEvents {
    var version by mutableIntStateOf(0)
        private set

    fun bump() { version++ }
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

    /** Load, change one starter, save. Returns the updated starter, or null if it's gone. */
    @Synchronized
    fun update(ctx: Context, id: String, change: (Starter) -> Starter): Starter? {
        var out: Starter? = null
        save(ctx, load(ctx).map { if (it.id == id) change(it).also { u -> out = u } else it })
        return out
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
