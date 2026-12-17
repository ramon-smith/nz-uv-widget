package co.ck.mon.uvindex

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.slider.Slider
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Widget settings: opened when the widget is added and when it is tapped.
 * The station is per widget; the update interval applies to all of them.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Backing out while adding the widget means it is not placed.
        setResult(RESULT_CANCELED)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setContentView(R.layout.activity_settings)

        // Edge to edge: keep the content clear of the status and navigation bars.
        val root = findViewById<View>(R.id.settings_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val settings = UvSettings(this)
        val current = settings.station(widgetId)

        // Stations
        val group = findViewById<RadioGroup>(R.id.stations)
        val status = findViewById<TextView>(R.id.station_status)
        val minHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 48f, resources.displayMetrics).toInt()
        for (station in Station.entries) {
            val button = RadioButton(this).apply {
                id = View.generateViewId()
                text = station.label
                tag = station
                textSize = 16f
                this.minHeight = minHeight
            }
            group.addView(button)
            if (station == current) group.check(button.id)
        }
        fun selected(): Station = group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? Station ?: current
        fun showStatus() {
            status.text = describe(selected())
        }
        group.setOnCheckedChangeListener { _, _ -> showStatus() }
        showStatus()

        // Interval
        val slider = findViewById<Slider>(R.id.interval)
        val intervalText = findViewById<TextView>(R.id.interval_value)
        val start = ((settings.intervalMinutes / 5.0).roundToInt() * 5)
            .coerceIn(slider.valueFrom.toInt(), slider.valueTo.toInt())
        slider.value = start.toFloat()
        slider.setLabelFormatter { "${it.toInt()} min" }
        intervalText.text = minutesText(start)
        slider.addOnChangeListener { _, value, _ -> intervalText.text = minutesText(value.toInt()) }

        findViewById<Button>(R.id.save).setOnClickListener {
            settings.setStation(widgetId, selected())
            val minutes = slider.value.toInt()
            val changed = minutes != settings.intervalMinutes
            settings.intervalMinutes = minutes
            UvWorker.schedule(this, changed)
            UvWidget.render(this, AppWidgetManager.getInstance(this), widgetId)
            UvWorker.refreshNow(this)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
            finish()
        }
    }

    /** The station's last reading, as this phone has it. */
    private fun describe(station: Station): String {
        val store = UvStore(this, station)
        val r = store.reading() ?: return if (store.lastCheck > 0 && store.status == "none") {
            "No reading published for this station today."
        } else {
            "No reading checked yet. It will check when you save."
        }
        val day = if (r.date == LocalDate.now(NZ)) "today" else r.date.dayOfWeek.getDisplayName(
            java.time.format.TextStyle.FULL, Locale.getDefault(),
        )
        return String.format(Locale.ROOT, "Last reading: %.1f (%s) at %02d:%02d %s.", r.uvi, r.category.label, r.hour, r.minute, day)
    }

    private fun minutesText(m: Int): String {
        val h = m / 60
        val rest = m % 60
        return when {
            h == 0 -> "$m minutes"
            rest == 0 -> if (h == 1) "1 hour" else "$h hours"
            else -> (if (h == 1) "1 hour " else "$h hours ") + "$rest minutes"
        }
    }
}
