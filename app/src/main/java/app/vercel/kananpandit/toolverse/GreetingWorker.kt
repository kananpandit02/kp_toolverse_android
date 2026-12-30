package app.vercel.kananpandit.toolverse

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class GreetingWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val work = PeriodicWorkRequest.Builder(GreetingWorker::class.java, 30, TimeUnit.MINUTES)
                .setConstraints(constraints).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "kp-festival-greetings", ExistingPeriodicWorkPolicy.KEEP, work
            )
        }
    }

    override fun doWork(): Result {
        val connection = URL("https://kananpandit.vercel.app/api/announcements?type=greetings")
            .openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.useCaches = false
            if (connection.responseCode != 200) return Result.retry()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val items = JSONObject(body).optJSONArray("greetings") ?: return Result.success()
            val prefs = applicationContext.getSharedPreferences("kp_greetings", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val saved = prefs.edit()
            for ((key, end) in prefs.all) if (end is Long && end < now) saved.remove(key)
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val id = item.optString("id")
                val end = item.optLong("end")
                if (!item.optBoolean("android") || id.isBlank() || prefs.contains(id)) continue
                if (now < item.optLong("start") || now >= end) continue
                val posted = UpdateChecker.postNotification(
                    applicationContext, 2000 + (id.hashCode() and 0x3fffffff),
                    item.getString("title"), item.getString("message"),
                    "https://kananpandit.vercel.app/tools/bengali-calendar.html", end - now
                )
                if (posted) saved.putLong(id, end)
            }
            saved.apply()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            connection.disconnect()
        }
    }
}
