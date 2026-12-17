package co.ck.mon.uvindex

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

val NZ: ZoneId = ZoneId.of("Pacific/Auckland")

/** NIWA UV measuring sites; [id] is the name in the image URL. */
enum class Station(val id: String, val label: String, val short: String) {
    LEIGH("leigh", "Leigh (Auckland)", "Leigh"),
    PARAPARAUMU("paraparaumu", "Paraparaumu", "Paraparaumu"),
    CHRISTCHURCH("christchurch", "Christchurch", "Christchurch"),
    LAUDER("lauder", "Lauder (Central Otago)", "Lauder"),
    INVERCARGILL("invercargill", "Invercargill", "Invercargill");

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: LEIGH
    }
}

/** User choices: the station of each widget, and how often to check (shared by all widgets). */
class UvSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun station(widgetId: Int): Station = Station.byId(prefs.getString("station.$widgetId", null))

    fun setStation(widgetId: Int, station: Station) = prefs.edit { putString("station.$widgetId", station.id) }

    fun remove(widgetId: Int) = prefs.edit { remove("station.$widgetId") }

    var intervalMinutes: Int
        get() = prefs.getInt("interval", MIN_INTERVAL).coerceAtLeast(MIN_INTERVAL)
        set(v) = prefs.edit { putInt("interval", v.coerceAtLeast(MIN_INTERVAL)) }

    companion object {
        /** Android runs periodic background work at most every 15 minutes. */
        const val MIN_INTERVAL = 15
    }
}

data class SavedReading(val date: LocalDate, val hour: Int, val minute: Int, val uvi: Double, val category: UvCategory)

/** The last good reading of one station and what happened on its last check. */
class UvStore(context: Context, station: Station) {
    private val prefs = context.getSharedPreferences("uv", Context.MODE_PRIVATE)
    private val p = station.id + "."

    var lastModified: String?
        get() = prefs.getString(p + "lastModified", null)
        set(v) = prefs.edit { putString(p + "lastModified", v) }

    /** "ok", "none" (no reading line), "unreadable" or "error" (network). */
    val status: String get() = prefs.getString(p + "status", "ok")!!
    val problem: String? get() = prefs.getString(p + "problem", null)
    val lastCheck: Long get() = prefs.getLong(p + "lastCheck", 0)

    fun reading(): SavedReading? {
        val date = prefs.getString(p + "date", null) ?: return null
        return SavedReading(
            LocalDate.parse(date),
            prefs.getInt(p + "hour", 0),
            prefs.getInt(p + "minute", 0),
            prefs.getFloat(p + "uvi", 0f).toDouble(),
            UvCategory.valueOf(prefs.getString(p + "category", UvCategory.LOW.name)!!),
        )
    }

    fun saveReading(r: LineResult.Reading, lastModified: String?) = prefs.edit {
        putString(p + "date", readingDate(lastModified).toString())
        putInt(p + "hour", r.hour)
        putInt(p + "minute", r.minute)
        putFloat(p + "uvi", r.uvi.toFloat())
        putString(p + "category", r.category.name)
    }

    fun markChecked(status: String, problem: String? = null) = prefs.edit {
        putString(p + "status", status)
        putString(p + "problem", problem)
        putLong(p + "lastCheck", System.currentTimeMillis())
    }

    /** The NZ date the image was made, from its Last-Modified header (today if missing). */
    private fun readingDate(lastModified: String?): LocalDate = try {
        ZonedDateTime.parse(lastModified, DateTimeFormatter.RFC_1123_DATE_TIME).withZoneSameInstant(NZ).toLocalDate()
    } catch (e: Exception) {
        LocalDate.now(NZ)
    }
}
