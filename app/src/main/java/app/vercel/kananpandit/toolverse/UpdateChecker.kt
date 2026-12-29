package app.vercel.kananpandit.toolverse

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Lightweight, zero-dependency In-App Update Checker backed by GitHub Releases.
 * Compares remote tag_name against BuildConfig.VERSION_NAME (throttled to every 12h).
 */
object UpdateChecker {
    private const val PREFS = "kp_tv_updater"
    private const val KEY_LAST = "last_check_ms"
    private const val INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val RELEASES_API =
        "https://api.github.com/repos/kananpandit02/kp_portfolio/releases/latest"

    fun checkSilently(activity: Activity, force: Boolean = false) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST, 0L) < INTERVAL_MS) return
        prefs.edit().putLong(KEY_LAST, now).apply()

        thread(start = true) {
            try {
                val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode != 200) return@thread
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val remoteVer = tag.removePrefix("v").removePrefix("V")
                if (remoteVer.isBlank() || !isNewer(remoteVer, BuildConfig.VERSION_NAME)) return@thread

                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                var apkName = "KP-ToolVerse-$tag.apk"
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            apkName = name
                            break
                        }
                    }
                }
                val notes = json.optString("body", "Bug fixes and improvements.").take(280)

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    AlertDialog.Builder(activity)
                        .setTitle("Update Available ($tag)")
                        .setMessage("A newer version of KP ToolVerse is ready.\n\n$notes")
                        .setPositiveButton("Update Now") { _, _ ->
                            if (apkUrl.isNotBlank()) {
                                downloadApk(activity, apkUrl, apkName)
                            } else {
                                activity.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/kananpandit02/kp_portfolio/releases/latest")
                                    )
                                )
                            }
                        }
                        .setNegativeButton("Later", null)
                        .show()
                }
            } catch (_: Exception) {
                // Silent fail — never annoy user offline
            }
        }
    }

    private fun downloadApk(ctx: Context, url: String, fileName: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("Downloading KP ToolVerse update")
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            Toast.makeText(ctx, "Downloading $fileName… Tap notification to install!", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        val max = maxOf(r.size, l.size)
        for (i in 0 until max) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }
}
