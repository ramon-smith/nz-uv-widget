package co.ck.mon.uvindex

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** One check of every station that has a widget: fetch the image start (or learn nothing changed), save, redraw. */
class UvWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val force = inputData.getBoolean(KEY_FORCE, false)
        val hour = ZonedDateTime.now(NZ).hour
        if (!force && !isDaytime(hour)) {
            // No new readings overnight: skip the requests, just redraw (the day label may change).
            UvWidget.updateAll(ctx)
            return@withContext Result.success()
        }
        for (station in UvWidget.stationsInUse(ctx)) check(ctx, station)
        UvWidget.updateAll(ctx)
        Result.success()
    }

    private fun check(ctx: Context, station: Station) {
        val store = UvStore(ctx, station)
        try {
            when (val outcome = UviFetcher(station.id).fetch(store.lastModified)) {
                UviFetcher.Outcome.NotModified -> store.markChecked("ok")
                is UviFetcher.Outcome.Updated -> {
                    store.lastModified = outcome.lastModified
                    when (val r = outcome.result) {
                        is LineResult.Reading -> {
                            store.saveReading(r, outcome.lastModified)
                            store.markChecked("ok")
                        }
                        LineResult.NoReading -> store.markChecked("none")
                        is LineResult.Unreadable -> {
                            Log.w(TAG, "${station.id} unreadable: ${r.reason} [${r.detail}]")
                            store.markChecked("unreadable", "${r.reason} [${r.detail}]")
                        }
                    }
                    Log.i(TAG, "${station.id}: fetched ${outcome.bytes} bytes: ${outcome.result}")
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "${station.id}: fetch failed", e)
            store.markChecked("error", e.toString())
        }
    }

    companion object {
        private const val TAG = "UvWorker"
        private const val KEY_FORCE = "force"

        fun isDaytime(hour: Int) = hour in 6..20

        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /**
         * Periodic checks at the interval chosen in settings. [changed]: the interval was just changed,
         * so replace the schedule; otherwise keep an existing one as it is.
         */
        fun schedule(context: Context, changed: Boolean = false) {
            val minutes = UvSettings(context).intervalMinutes.toLong()
            val request = PeriodicWorkRequestBuilder<UvWorker>(minutes, TimeUnit.MINUTES).setConstraints(network).build()
            val policy = if (changed) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("uv-poll", policy, request)
        }

        /** Check now; [force] also at night (after changing settings). */
        fun refreshNow(context: Context, force: Boolean = true) {
            val request = OneTimeWorkRequestBuilder<UvWorker>()
                .setConstraints(network)
                .setInputData(workDataOf(KEY_FORCE to force))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("uv-now", ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("uv-poll")
            WorkManager.getInstance(context).cancelUniqueWork("uv-now")
        }
    }
}
