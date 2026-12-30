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
    private const val KEY_LAST_TAG = "last_notified_tag"
    private const val KEY_LAST_ANN = "last_notified_ann_id"
    private const val KEY_LAST_ANN_MS = "last_ann_check_ms"
    private const val CHANNEL_ID = "kp_tv_alerts"
    private const val INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val RELEASES_API =
        "https://api.github.com/repos/kananpandit02/kp_portfolio/releases/latest"
    private const val ANNOUNCEMENTS_API =
        "https://kananpandit.vercel.app/api/announcements"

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
                if (remoteVer.isBlank() || !isNewer(remoteVer, BuildConfig.VERSION_NAME)) {
                    if (force) {
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(
                                    activity,
                                    "✓ You're on the latest version (v${BuildConfig.VERSION_NAME})",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    return@thread
                }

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
                val rawNotes = json.optString("body", "Bug fixes and performance improvements.")
                val cleanNotes = formatReleaseNotes(rawNotes)

                if (prefs.getString(KEY_LAST_TAG, "") != tag) {
                    prefs.edit().putString(KEY_LAST_TAG, tag).apply()
                    postNotification(
                        activity,
                        notifId = 1001,
                        title = "🚀 Update Ready: KP ToolVerse $tag",
                        body = "Tap to update to the latest faster & safer version.",
                        targetUrl = MainActivity.HOME_URL
                    )
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    showStyledUpdateDialog(activity, tag, cleanNotes, apkUrl, apkName)
                }
            } catch (_: Exception) {
                // Silent fail — never annoy user offline
            }
        }
    }

    private fun formatReleaseNotes(raw: String): String {
        val bullets = raw.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") }
            .map { line ->
                line.removePrefix("- ")
                    .removePrefix("* ")
                    .replace("**", "")
                    .replace("`", "")
                    .replace("—", "-")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .take(5)
        return if (bullets.isEmpty()) {
            "• Faster performance & smoother reading experience\n• Bug fixes & security improvements"
        } else {
            bullets.joinToString("\n") { "• $it" }
        }
    }

    private fun showStyledUpdateDialog(
        activity: Activity,
        tag: String,
        notes: String,
        apkUrl: String,
        apkName: String
    ) {
        val d = activity.resources.displayMetrics.density
        val card = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            clipToOutline = true
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#0F172A"))
                cornerRadius = 24 * d
                setStroke((1.5f * d).toInt(), android.graphics.Color.parseColor("#6366F1"))
            }

            // Colorful gradient hero header
            val header = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (18 * d).toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        android.graphics.Color.parseColor("#4C1D95"),
                        android.graphics.Color.parseColor("#1D4ED8"),
                        android.graphics.Color.parseColor("#0E7490")
                    )
                ).apply {
                    cornerRadii = floatArrayOf(24 * d, 24 * d, 24 * d, 24 * d, 0f, 0f, 0f, 0f)
                }

                val rocket = android.widget.TextView(activity).apply {
                    text = "🚀"
                    textSize = 22f
                    gravity = android.view.Gravity.CENTER
                    layoutParams = android.widget.LinearLayout.LayoutParams((46 * d).toInt(), (46 * d).toInt()).apply {
                        marginEnd = (12 * d).toInt()
                    }
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(android.graphics.Color.parseColor("#33FFFFFF"))
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setStroke((1f * d).toInt(), android.graphics.Color.parseColor("#66FFFFFF"))
                    }
                }
                val titles = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(android.widget.TextView(activity).apply {
                        text = "NEW · $tag"
                        textSize = 10.5f
                        letterSpacing = 0.08f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        setTextColor(android.graphics.Color.parseColor("#0F172A"))
                        setPadding((9 * d).toInt(), (3 * d).toInt(), (9 * d).toInt(), (3 * d).toInt())
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(android.graphics.Color.parseColor("#FACC15"))
                            cornerRadius = 999 * d
                        }
                        layoutParams = android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (5 * d).toInt() }
                    })
                    addView(android.widget.TextView(activity).apply {
                        text = "Update Ready!"
                        textSize = 20f
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                        setTextColor(android.graphics.Color.WHITE)
                    })
                }
                addView(rocket)
                addView(titles)
            }
            addView(header)

            var laterRef: android.widget.TextView? = null
            var updateRef: android.widget.TextView? = null

            // Clean body + crisp bullets + colorful CTA
            val body = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (18 * d).toInt())

                addView(android.widget.TextView(activity).apply {
                    text = "WHAT'S NEW"
                    textSize = 10.5f
                    letterSpacing = 0.1f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(android.graphics.Color.parseColor("#38BDF8"))
                    setPadding(0, 0, 0, (8 * d).toInt())
                })

                val notesBox = android.widget.TextView(activity).apply {
                    text = notes
                    textSize = 13.5f
                    setLineSpacing(0f, 1.38f)
                    setTextColor(android.graphics.Color.parseColor("#E2E8F0"))
                    setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(android.graphics.Color.parseColor("#1E293B"))
                        cornerRadius = 14 * d
                        setStroke((1f * d).toInt(), android.graphics.Color.parseColor("#334155"))
                    }
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (18 * d).toInt() }
                }
                addView(notesBox)

                val btnRow = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
                }
                val laterBtn = android.widget.TextView(activity).apply {
                    text = "Later"
                    textSize = 13.5f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(android.graphics.Color.parseColor("#CBD5E1"))
                    setPadding((18 * d).toInt(), (11 * d).toInt(), (18 * d).toInt(), (11 * d).toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(android.graphics.Color.parseColor("#1E293B"))
                        cornerRadius = 999 * d
                        setStroke((1f * d).toInt(), android.graphics.Color.parseColor("#475569"))
                    }
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (10 * d).toInt() }
                }
                val updateBtn = android.widget.TextView(activity).apply {
                    text = "Update Now →"
                    textSize = 13.5f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(android.graphics.Color.parseColor("#0F172A"))
                    setPadding((22 * d).toInt(), (11 * d).toInt(), (22 * d).toInt(), (11 * d).toInt())
                    background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(
                            android.graphics.Color.parseColor("#34D399"),
                            android.graphics.Color.parseColor("#38BDF8")
                        )
                    ).apply { cornerRadius = 999 * d }
                }
                btnRow.addView(laterBtn)
                btnRow.addView(updateBtn)
                addView(btnRow)
                laterRef = laterBtn
                updateRef = updateBtn
            }
            addView(body)

            val dialog = AlertDialog.Builder(activity)
                .setView(this)
                .setCancelable(true)
                .create()
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            laterRef?.setOnClickListener { dialog.dismiss() }
            updateRef?.setOnClickListener {
                dialog.dismiss()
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
            dialog.show()
        }
    }

    private fun downloadApk(ctx: Context, url: String, fileName: String) {
        try {
            // Opens official APK download in the system browser — no REQUEST_INSTALL_PACKAGES permission required
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            Toast.makeText(ctx, "Downloading $fileName…", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(ctx, "Could not open update link", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Checks live announcements managed in analytics.html (/api/announcements)
     * and posts a single clean Android notification per new notice ID.
     */
    fun checkAnnouncements(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_ANN_MS, 0L) < INTERVAL_MS) return
        prefs.edit().putLong(KEY_LAST_ANN_MS, now).apply()

        thread(start = true) {
            try {
                val conn = (URL(ANNOUNCEMENTS_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode != 200) return@thread
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val items = json.optJSONArray("announcements") ?: json.optJSONArray("items") ?: return@thread
                if (items.length() == 0) return@thread
                val first = items.getJSONObject(0)
                val id = first.optString("id", "").trim()
                val title = first.optString("title", "").trim()
                val msg = first.optString("message", first.optString("body", "")).trim()
                val rawLink = first.optString("url", first.optString("link", "")).trim()
                if (id.isEmpty() || title.isEmpty()) return@thread

                val lastId = prefs.getString(KEY_LAST_ANN, "")
                if (lastId == id) return@thread
                prefs.edit().putString(KEY_LAST_ANN, id).apply()

                val safeUrl = when {
                    rawLink.startsWith("https://kananpandit.vercel.app") -> rawLink
                    rawLink.startsWith("/") -> "https://kananpandit.vercel.app$rawLink"
                    else -> MainActivity.HOME_URL
                }
                postNotification(
                    context,
                    notifId = 1002,
                    title = "📢 $title",
                    body = msg.ifBlank { "Tap to view in KP ToolVerse." },
                    targetUrl = safeUrl
                )
            } catch (_: Exception) {
                // Silent fail offline
            }
        }
    }

    internal fun postNotification(
        ctx: Context,
        notifId: Int,
        title: String,
        body: String,
        targetUrl: String,
        expiryMs: Long = 0L
    ): Boolean {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val ok = androidx.core.content.ContextCompat.checkSelfPermission(
                    ctx,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!ok) return false
            }
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (!nm.areNotificationsEnabled()) return false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val ch = android.app.NotificationChannel(
                    CHANNEL_ID,
                    "Updates & Notices",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "KP ToolVerse app updates, new tools & live exam notices"
                }
                nm.createNotificationChannel(ch)
                if (nm.getNotificationChannel(CHANNEL_ID)?.importance == android.app.NotificationManager.IMPORTANCE_NONE) return false
            }
            val tapIntent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_START_URL, targetUrl)
            }
            val pi = android.app.PendingIntent.getActivity(
                ctx,
                notifId,
                tapIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val largeLogo = try {
                android.graphics.BitmapFactory.decodeResource(ctx.resources, R.mipmap.ic_launcher)
            } catch (_: Exception) { null }
            val notif = androidx.core.app.NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setColor(android.graphics.Color.parseColor("#2563EB"))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setTimeoutAfter(expiryMs)
                .setContentIntent(pi)
                .apply { if (largeLogo != null) setLargeIcon(largeLogo) }
                .build()
            nm.notify(notifId, notif)
            return true
        } catch (_: Exception) { return false }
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
