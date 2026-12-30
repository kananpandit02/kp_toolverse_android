package app.vercel.kananpandit.toolverse

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.graphics.Typeface
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    companion object {
        const val HOME_URL = "https://kananpandit.vercel.app/daily-tools.html"
        const val EXTRA_START_URL = "extra_start_url"
        private const val SITE_HOST = "kananpandit.vercel.app"
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var splashView: FrameLayout
    private lateinit var offlineView: LinearLayout
    private var splashDismissed = false

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null
    private var lastBackPressMs = 0L

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val cb = filePathCallback ?: return@registerForActivityResult
            filePathCallback = null
            if (result.resultCode != RESULT_OK || result.data == null) {
                cb.onReceiveValue(null)
                return@registerForActivityResult
            }
            val data = result.data!!
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val req = pendingWebPermission
            pendingWebPermission = null
            if (req != null) {
                if (granted) req.grant(req.resources) else req.deny()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val localPdfPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                startActivity(Intent(this, PdfViewerActivity::class.java).apply {
                    setDataAndType(uri, "application/pdf")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#080F21")
        window.navigationBarColor = Color.parseColor("#080F21")

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#080F21"))
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#080F21"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = false
                displayZoomControls = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = "$userAgentString KPToolVerseAndroid/${BuildConfig.VERSION_NAME}"
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(DownloadBridge(this@MainActivity), "KPAndroidDownload")
            addJavascriptInterface(UpdaterBridge(this@MainActivity), "KPAndroidUpdater")
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2563EB"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (3 * resources.displayMetrics.density).toInt().coerceAtLeast(4),
                Gravity.TOP
            )
        }

        offlineView = buildOfflineView()
        offlineView.visibility = View.GONE

        splashView = buildSplashView()

        root.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(progressBar)
        root.addView(offlineView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(splashView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)

        setupWebViewClients()
        setupBackNavigation()

        val startUrl = intent?.getStringExtra(EXTRA_START_URL) ?: HOME_URL
        webView.loadUrl(startUrl)

        // Quietly check GitHub Releases + live notices for updates & Android notifications (12h throttled)
        UpdateChecker.checkSilently(this)
        UpdateChecker.checkAnnouncements(this)
        GreetingWorker.schedule(applicationContext)
        requestNotificationPermissionOnce()
    }

    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = getSharedPreferences("kp_tv_updater", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked_notif_perm", false)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.edit().putBoolean("asked_notif_perm", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.getStringExtra(EXTRA_START_URL)
        if (!url.isNullOrBlank()) {
            webView.loadUrl(url)
        }
    }

    private fun setupWebViewClients() {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: ""
                val host = uri.host?.lowercase() ?: ""

                // Handle UPI, tel, mailto, WhatsApp, intent links natively
                if (scheme != "http" && scheme != "https") {
                    openExternal(Intent(Intent.ACTION_VIEW, uri))
                    return true
                }

                // Keep ToolVerse inside the app; open portfolio/external links in browser
                val isToolVerse = host == SITE_HOST && (
                    uri.path.isNullOrBlank() ||
                        uri.path!!.startsWith("/daily-tools") ||
                        uri.path!!.startsWith("/tools/")
                    )
                if (isToolVerse) return false

                openExternal(Intent(Intent.ACTION_VIEW, uri))
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
                offlineView.visibility = View.GONE
                hideSplash()
                // Inject helper so client-side blob: downloads work seamlessly in Android WebView
                view?.evaluateJavascript(
                    """
                    (function(){
                      if (window.__kpBlobHook) return;
                      window.__kpBlobHook = true;
                      document.addEventListener('click', function(e){
                        var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
                        if (!a || !a.href || !a.href.startsWith('blob:')) return;
                        e.preventDefault();
                        var name = a.getAttribute('download') || 'kp-toolverse-file';
                        fetch(a.href).then(function(r){ return r.blob(); }).then(function(b){
                          var fr = new FileReader();
                          fr.onloadend = function(){
                            if (window.KPAndroidDownload) {
                              window.KPAndroidDownload.saveBase64(fr.result, name, b.type || 'application/octet-stream');
                            }
                          };
                          fr.readAsDataURL(b);
                        }).catch(function(){});
                      }, true);
                    })();
                    """.trimIndent(),
                    null
                )
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    hideSplash()
                    offlineView.visibility = View.VISIBLE
                    progressBar.visibility = View.GONE
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val needsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                if (!needsCamera) {
                    request.grant(request.resources)
                    return
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    request.grant(request.resources)
                } else {
                    pendingWebPermission = request
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val intent = try {
                    params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "*/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                } catch (_: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "*/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                }
                if (params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    filePathCallback = null
                    Toast.makeText(this@MainActivity, "No file picker found", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("http://") || url.startsWith("https://")) {
                enqueueDownload(url, userAgent, contentDisposition, mimeType)
            }
        }
    }

    private fun enqueueDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("Downloading via KP ToolVerse")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            Toast.makeText(this, "Downloading $fileName…", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Download failed — please retry", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternal(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "No app available to open this link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressMs < 2000L) {
                        finish()
                    } else {
                        lastBackPressMs = now
                        Toast.makeText(this@MainActivity, "Press back again to exit", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun buildSplashView(): FrameLayout {
        val density = resources.displayMetrics.density
        val iconPx = (92 * density).toInt()
        val padFrame = (10 * density).toInt()

        val rootSplash = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#11224D"),
                    Color.parseColor("#080F21"),
                    Color.parseColor("#040711")
                )
            )
        }

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = 0f
            scaleX = 0.90f
            scaleY = 0.90f
            setPadding((32 * density).toInt(), (32 * density).toInt(), (32 * density).toInt(), (32 * density).toInt())

            val iconFrame = FrameLayout(this@MainActivity).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#1A38BDF8"))
                    cornerRadius = 28 * density
                    setStroke((1.5f * density).toInt(), Color.parseColor("#6638BDF8"))
                }
                setPadding(padFrame, padFrame, padFrame, padFrame)
                elevation = 12 * density
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.mipmap.ic_launcher)
                    layoutParams = FrameLayout.LayoutParams(iconPx, iconPx)
                })
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (20 * density).toInt() }
            }
            addView(iconFrame)

            addView(TextView(this@MainActivity).apply {
                text = "KP ToolVerse"
                textSize = 27f
                letterSpacing = 0.03f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = "Free · Safe · Fast · Reliable"
                textSize = 13f
                letterSpacing = 0.04f
                setTextColor(Color.parseColor("#93C5FD"))
                gravity = Gravity.CENTER
                setPadding(0, (6 * density).toInt(), 0, (28 * density).toInt())
            })
            addView(ProgressBar(this@MainActivity).apply {
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FACC15"))
                layoutParams = LinearLayout.LayoutParams((32 * density).toInt(), (32 * density).toInt())
            })
            addView(TextView(this@MainActivity).apply {
                text = "Opening studio…"
                textSize = 11.5f
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(0, (12 * density).toInt(), 0, 0)
            })
        }

        val footer = TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} · Built by Kanan Pandit"
            textSize = 11.5f
            letterSpacing = 0.03f
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (28 * density).toInt())
        }

        rootSplash.addView(center, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        rootSplash.addView(footer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        center.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .start()

        return rootSplash
    }

    private fun hideSplash() {
        if (splashDismissed) return
        splashDismissed = true
        splashView.animate()
            .alpha(0f)
            .setDuration(260L)
            .withEndAction { splashView.visibility = View.GONE }
            .start()
    }

    private fun buildOfflineView(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#080F21"))
            setPadding(64, 64, 64, 64)

            val title = TextView(this@MainActivity).apply {
                text = "You're Offline"
                textSize = 22f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            val msg = TextView(this@MainActivity).apply {
                text = "Check your internet connection to open KP ToolVerse.\nLocal PDFs can still be opened directly from File Manager."
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, 20, 0, 36)
            }
            val retry = Button(this@MainActivity).apply {
                text = "Retry"
                setBackgroundColor(Color.parseColor("#FACC15"))
                setTextColor(Color.parseColor("#0F172A"))
                setOnClickListener {
                    offlineView.visibility = View.GONE
                    webView.reload()
                }
            }
            val openPdfBtn = Button(this@MainActivity).apply {
                text = "Open Local PDF Offline"
                setBackgroundColor(Color.parseColor("#1E293B"))
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 20 }
                setOnClickListener {
                    localPdfPickerLauncher.launch(arrayOf("application/pdf"))
                }
            }
            addView(title)
            addView(msg)
            addView(retry)
            addView(openPdfBtn)
        }
    }

    inner class UpdaterBridge(private val activity: AppCompatActivity) {
        @JavascriptInterface
        fun checkNow() {
            runOnUiThread {
                Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show()
                UpdateChecker.checkSilently(activity, force = true)
            }
        }
    }

    inner class DownloadBridge(private val ctx: Context) {
        @JavascriptInterface
        fun saveBase64(dataUrl: String, rawName: String, mimeType: String) {
            runOnUiThread {
                try {
                    val base64 = dataUrl.substringAfter("base64,", "")
                    if (base64.isEmpty()) return@runOnUiThread
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safeName = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "document" }
                    val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "")
                    if (!dir.exists()) dir.mkdirs()
                    val out = File(dir, safeName)
                    FileOutputStream(out).use { it.write(bytes) }

                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", out)
                    val resolvedMime = mimeType.ifBlank {
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(out.extension.lowercase())
                            ?: "application/octet-stream"
                    }

                    Toast.makeText(ctx, "Saved $safeName", Toast.LENGTH_SHORT).show()

                    // If it's a PDF, open directly in our Native Offline PDF Reader!
                    if (resolvedMime == "application/pdf" || out.extension.equals("pdf", true)) {
                        val open = Intent(ctx, PdfViewerActivity::class.java).apply {
                            setDataAndType(uri, "application/pdf")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        ctx.startActivity(open)
                    } else {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = resolvedMime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        ctx.startActivity(Intent.createChooser(share, "Open or Save $safeName"))
                    }
                } catch (_: Exception) {
                    Toast.makeText(ctx, "Could not save file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
