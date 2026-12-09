package com.hunterco.sourdoughassistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Outdoor weather recorded for a feeding day. Temperature is stored in °C. */
data class DayWeather(
    val tempC: Double,
    val humidity: Int,
    /** The time the reading is for. */
    val atMillis: Long,
    /** Where the reading is for, e.g. "Phone location" or a city name. */
    val place: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("tempC", tempC)
        put("humidity", humidity)
        put("atMillis", atMillis)
        put("place", place)
    }

    companion object {
        fun fromJson(o: JSONObject): DayWeather? = try {
            DayWeather(o.getDouble("tempC"), o.getInt("humidity"), o.optLong("atMillis"), o.optString("place"))
        } catch (e: Exception) {
            null
        }
    }
}

fun cToF(c: Double): Double = c * 9.0 / 5.0 + 32.0
fun fToC(f: Double): Double = (f - 32.0) * 5.0 / 9.0
fun fmtF(c: Double): String = "${cToF(c).roundToInt()}°F"

/** Where weather comes from: the phone's location, or a place the user picked. */
data class WeatherPlace(val name: String, val lat: Double, val lon: Double)

object WeatherSettings {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)

    /** The user's chosen place, or null to use the phone's location. */
    fun customPlace(ctx: Context): WeatherPlace? {
        val p = prefs(ctx)
        val name = p.getString("customName", null) ?: return null
        return WeatherPlace(name, p.getFloat("customLat", 0f).toDouble(), p.getFloat("customLon", 0f).toDouble())
    }

    fun setCustomPlace(ctx: Context, place: WeatherPlace?) {
        prefs(ctx).edit().apply {
            if (place == null) {
                remove("customName"); remove("customLat"); remove("customLon")
            } else {
                putString("customName", place.name)
                putFloat("customLat", place.lat.toFloat())
                putFloat("customLon", place.lon.toFloat())
            }
        }.apply()
    }

    /** Last phone location we saw, used when a fresh one isn't available (e.g. from a notification). */
    fun lastPhonePlace(ctx: Context): WeatherPlace? {
        val p = prefs(ctx)
        if (!p.contains("lastLat")) return null
        return WeatherPlace(PHONE_PLACE, p.getFloat("lastLat", 0f).toDouble(), p.getFloat("lastLon", 0f).toDouble())
    }

    fun saveLastPhonePlace(ctx: Context, loc: Location) {
        prefs(ctx).edit().putFloat("lastLat", loc.latitude.toFloat()).putFloat("lastLon", loc.longitude.toFloat()).apply()
    }

    /** Whether we've already asked for location once from the feeding log. */
    fun askedForLocation(ctx: Context) = prefs(ctx).getBoolean("askedLocation", false)
    fun setAskedForLocation(ctx: Context) = prefs(ctx).edit().putBoolean("askedLocation", true).apply()

    const val PHONE_PLACE = "Phone location"
}

object Weather {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hasLocationPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** The place to use right now, or null if there isn't one (no permission and no saved location). */
    suspend fun currentPlace(ctx: Context): WeatherPlace? {
        WeatherSettings.customPlace(ctx)?.let { return it }
        phoneLocation(ctx)?.let {
            WeatherSettings.saveLastPhonePlace(ctx, it)
            return WeatherPlace(WeatherSettings.PHONE_PLACE, it.latitude, it.longitude)
        }
        return WeatherSettings.lastPhonePlace(ctx)
    }

    @SuppressLint("MissingPermission")
    private suspend fun phoneLocation(ctx: Context): Location? {
        if (!hasLocationPermission(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // A fix from the last 3 hours is close enough for weather.
        val recent = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 3 * 60 * 60 * 1000L }
            .maxByOrNull { it.time }
        if (recent != null) return recent
        if (Build.VERSION.SDK_INT < 30) return null
        val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return null
        return withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                try {
                    lm.getCurrentLocation(provider, cancel, ctx.mainExecutor) { loc -> if (cont.isActive) cont.resume(loc) }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    /**
     * Outdoor temperature and humidity at [place] for [at]. Uses the current reading when [at] is
     * within the last hour, otherwise the hourly reading for that hour. Null on any failure.
     */
    suspend fun fetch(place: WeatherPlace, at: LocalDateTime): DayWeather? = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now()
        val atMillis = at.atZone(zone).toInstant().toEpochMilli()
        val base = "latitude=${place.lat}&longitude=${place.lon}&timezone=${enc(zone.id)}"
        try {
            if (!at.isAfter(now) && ChronoUnit.MINUTES.between(at, now) <= 60) {
                val o = getJson("https://api.open-meteo.com/v1/forecast?$base&current=temperature_2m,relative_humidity_2m")
                val c = o.getJSONObject("current")
                return@withContext DayWeather(c.getDouble("temperature_2m"), c.getDouble("relative_humidity_2m").roundToInt(), atMillis, place.name)
            }
            val day = at.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            // The forecast service keeps about 3 months of past data; older days come from the archive.
            val host = if (ChronoUnit.DAYS.between(at.toLocalDate(), LocalDate.now()) <= 80)
                "https://api.open-meteo.com/v1/forecast" else "https://archive-api.open-meteo.com/v1/archive"
            val o = getJson("$host?$base&hourly=temperature_2m,relative_humidity_2m&start_date=$day&end_date=$day")
            val h = o.getJSONObject("hourly")
            val i = at.hour.coerceIn(0, h.getJSONArray("time").length() - 1)
            val t = h.getJSONArray("temperature_2m")
            val rh = h.getJSONArray("relative_humidity_2m")
            if (t.isNull(i) || rh.isNull(i)) return@withContext null
            DayWeather(t.getDouble(i), rh.getDouble(i).roundToInt(), atMillis, place.name)
        } catch (e: Exception) {
            null
        }
    }

    /** Search places by name for the location setting. */
    suspend fun searchPlaces(query: String): List<WeatherPlace> = withContext(Dispatchers.IO) {
        try {
            val o = getJson("https://geocoding-api.open-meteo.com/v1/search?count=8&language=en&name=${enc(query.trim())}")
            val arr = o.optJSONArray("results") ?: return@withContext emptyList()
            (0 until arr.length()).map { arr.getJSONObject(it) }.map { r ->
                val label = listOf(r.optString("name"), r.optString("admin1"), r.optString("country"))
                    .filter { it.isNotBlank() }.distinct().joinToString(", ")
                WeatherPlace(label, r.getDouble("latitude"), r.getDouble("longitude"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Records weather for a fed day that doesn't have it yet, in the background.
     * Today uses the weather right now; a past day uses the starter's reminder time on that day.
     */
    fun recordIfMissing(ctx: Context, starterId: String, day: Int, onDone: (Boolean) -> Unit = {}) {
        val app = ctx.applicationContext
        scope.launch {
            val ok = record(app, starterId, day)
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    private suspend fun record(ctx: Context, starterId: String, day: Int): Boolean {
        val st = StarterStore.load(ctx).firstOrNull { it.id == starterId } ?: return false
        if (day !in st.fedDays || day in st.dayWeather) return day in st.dayWeather
        val date = st.dateOf(day)
        val today = LocalDate.now()
        if (date.isAfter(today)) return false
        val at = if (date.isEqual(today)) LocalDateTime.now()
        else date.atTime(st.reminderHour, st.reminderMinute)
        val place = currentPlace(ctx) ?: return false
        val w = fetch(place, at) ?: return false
        // Only keep it if the day is still fed and nothing else filled it meanwhile.
        StarterStore.update(ctx, starterId) { s ->
            if (day in s.fedDays && day !in s.dayWeather) s.copy(dayWeather = s.dayWeather + (day to w)) else s
        }
        StarterEvents.bump()
        return true
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun getJson(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }
}

/** e.g. "48°F, 82% humidity" */
fun DayWeather.summary(): String = "${fmtF(tempC)}, $humidity% humidity"
