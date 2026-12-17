package co.ck.mon.uvindex

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.pow

/** Home-screen widget: the UV category colour, the latest UVI and its time. Tap for settings. */
class UvWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
        UvWorker.schedule(context)
        // Catch up when placed or after a reboot; during the day only, and not if checked recently
        // (WorkManager can trigger onUpdate itself, so this guard also prevents a loop).
        val now = System.currentTimeMillis()
        val stale = stationsInUse(context).any { now - UvStore(context, it).lastCheck > 15 * 60_000 }
        if (stale && UvWorker.isDaytime(ZonedDateTime.now(NZ).hour)) UvWorker.refreshNow(context, force = false)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val settings = UvSettings(context)
        ids.forEach { settings.remove(it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        render(context, manager, id)
    }

    override fun onEnabled(context: Context) = UvWorker.schedule(context)

    override fun onDisabled(context: Context) = UvWorker.cancel(context)

    companion object {
        private const val GREY = 0xFF8A8A8A.toInt()

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, UvWidget::class.java))

        /** The stations shown by placed widgets. */
        fun stationsInUse(context: Context): Set<Station> {
            val settings = UvSettings(context)
            return ids(context).map { settings.station(it) }.toSet()
        }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            ids(context).forEach { render(context, manager, it) }
        }

        fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val station = UvSettings(context).station(id)
            val store = UvStore(context, station)
            val reading = store.reading()
            val options = manager.getAppWidgetOptions(id)
            // Portrait size in dp: width is the minimum, height the maximum.
            val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 110
            val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 110

            val background = reading?.category?.rgb?.let { it or 0xFF000000.toInt() } ?: GREY
            val ink = inkFor(background)
            val value = reading?.let { String.format(Locale.ROOT, "%.1f", it.uvi) } ?: "–"
            val time = reading?.let { timeText(it) } ?: "Loading"
            val label = when {
                store.status == "unreadable" -> "Can't read"
                reading == null -> ""
                else -> reading.category.label
            }

            // 1x1: look like an app icon, with the time where the app name would be.
            val iconMode = w < 130 && h < 150
            val views: RemoteViews
            val root: Int
            if (iconMode) {
                views = RemoteViews(context.packageName, R.layout.uv_widget_icon)
                root = R.id.root
                // As wide as the cell lets it be (One UI reports a 1x1 as ~65 x 93 dp and scales widgets
                // by ~0.83, so the full width matches the app icons), leaving room under it for the time.
                val icon = minOf(w.toFloat(), h - 22f).coerceIn(32f, 96f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    views.setViewLayoutWidth(R.id.icon, icon, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutHeight(R.id.icon, icon, TypedValue.COMPLEX_UNIT_DIP)
                }
                val size = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) icon else 56f
                views.setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_DIP, size * (if (value.length > 3) 0.33f else 0.40f))
                views.setTextColor(R.id.value, ink)
                views.setTextViewText(R.id.time, if (store.status == "unreadable") label else time)
            } else {
                views = RemoteViews(context.packageName, R.layout.uv_widget)
                root = android.R.id.background
                val valueSize = minOf(h * 0.38f, w * 0.30f).coerceIn(14f, 96f)
                val smallSize = (valueSize * 0.3f).coerceIn(10f, 22f)
                // With room, also name the station, so several widgets can be told apart.
                val fullLabel = if (h >= 150 && w >= 140) listOf(label, station.short).filter { it.isNotEmpty() }.joinToString(" · ") else label
                val showLabel = h >= 110 && w >= 90 && fullLabel.isNotEmpty()
                views.setTextViewText(R.id.time, time)
                views.setTextViewText(R.id.label, fullLabel)
                views.setViewVisibility(R.id.label, if (showLabel) View.VISIBLE else View.GONE)
                views.setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_DIP, valueSize)
                views.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_DIP, smallSize)
                views.setTextViewTextSize(R.id.label, TypedValue.COMPLEX_UNIT_DIP, smallSize)
                for (v in intArrayOf(R.id.value, R.id.time, R.id.label)) views.setTextColor(v, ink)
            }
            views.setInt(R.id.bg, "setColorFilter", background)
            views.setTextViewText(R.id.value, value)
            views.setContentDescription(
                root,
                reading?.let { "UV index ${station.short} $value, ${it.category.label}, at $time" } ?: "UV index, loading",
            )

            val tap = Intent(context, SettingsActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val pending = PendingIntent.getActivity(
                context, id, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(root, pending)
            manager.updateAppWidget(id, views)
        }

        /** "17:30" today, "Wed 17:30" for an older reading. */
        private fun timeText(r: SavedReading): String {
            val hm = String.format(Locale.ROOT, "%02d:%02d", r.hour, r.minute)
            if (r.date == LocalDate.now(NZ)) return hm
            return r.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + hm
        }

        /** Black or white, whichever contrasts more with [argb]. */
        private fun inkFor(argb: Int): Int {
            fun lin(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            val l = 0.2126 * lin(argb shr 16 and 0xFF) + 0.7152 * lin(argb shr 8 and 0xFF) + 0.0722 * lin(argb and 0xFF)
            val onWhite = 1.05 / (l + 0.05)
            val onBlack = (l + 0.05) / 0.05
            return if (onWhite >= onBlack) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
    }
}
