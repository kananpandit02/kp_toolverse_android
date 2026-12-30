package app.vercel.kananpandit.toolverse

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.io.FileOutputStream

/**
 * 100% Offline Pro Image / Gallery Viewer ("Open with KP ToolVerse" for JPG/PNG/WebP).
 * - Clean White / Dark UI synced with system status/nav bars
 * - Smooth pinch-to-zoom, double-tap zoom (1x <-> 2.5x), bounded pan & Rotate 90°
 * - Live pixel dimension + KB metadata pill
 * - Share, Print & 1-tap Bottom Pro Action Bar (Edit/Crop, Resize KB, Smart Scan, To PDF)
 */
class ImageViewerActivity : AppCompatActivity() {

    private var tempImageFile: File? = null
    private var docName = "Image.jpg"
    private var currentBitmap: Bitmap? = null
    private var darkMode = false
    private var chromeVisible = true
    private var zoomScale = 1f
    private var rotationDeg = 0f
    private var flippedH = false
    private var origWidth = 0
    private var origHeight = 0
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private lateinit var root: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var topDivider: View
    private lateinit var titleText: TextView
    private lateinit var backBtn: TextView
    private lateinit var rotateBtn: TextView
    private lateinit var shareBtn: TextView
    private lateinit var moreBtn: TextView
    private lateinit var metaPill: TextView
    private lateinit var imageView: ImageView
    private lateinit var actionBar: LinearLayout

    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri: Uri? = intent?.data ?: run {
            @Suppress("DEPRECATION")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        }
        if (uri == null) {
            Toast.makeText(this, "No image selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        docName = queryFileName(uri)

        root = FrameLayout(this)

        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(4).toFloat()
        }
        backBtn = makeIconBtn("←") { finish() }
        val badge = TextView(this).apply {
            text = "IMG"
            setTextColor(Color.WHITE)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#059669"))
                cornerRadius = dp(6).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(2)
                marginEnd = dp(8)
            }
        }
        titleText = TextView(this).apply {
            text = docName
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        rotateBtn = makeIconBtn("↻") {
            rotationDeg = (rotationDeg + 90f) % 360f
            imageView.animate().rotation(rotationDeg).setDuration(200L).start()
        }
        shareBtn = makeIconBtn("↗") { shareImage() }
        moreBtn = makeIconBtn("⋮") { showMoreMenu(moreBtn) }

        topBar.addView(backBtn)
        topBar.addView(badge)
        topBar.addView(titleText)
        topBar.addView(rotateBtn)
        topBar.addView(shareBtn)
        topBar.addView(moreBtn)

        topDivider = View(this).apply { elevation = dp(5).toFloat() }

        metaPill = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(5), dp(12), dp(5))
            elevation = dp(4).toFloat()
            visibility = View.GONE
        }

        // Bottom Floating Pro Action Bar
        actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            elevation = dp(8).toFloat()
            addView(makeActionChip("✂", "Edit/Crop", "#059669", "https://kananpandit.vercel.app/tools/image-resizer.html"))
            addView(makeActionChip("⤢", "Resize KB", "#2563EB", "https://kananpandit.vercel.app/tools/ssc-photo-resizer.html"))
            addView(makeActionChip("📷", "Smart Scan", "#0891B2", "https://kananpandit.vercel.app/tools/image-resizer.html#scan"))
            addView(makeActionChip("📄", "To PDF", "#E11D48", "https://kananpandit.vercel.app/tools/pdf-merge.html"))
        }

        root.addView(imageView)
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(56), Gravity.TOP
        ))
        root.addView(topDivider, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, 1.coerceAtLeast(dp(1)), Gravity.TOP
        ).apply { topMargin = dp(56) })
        root.addView(metaPill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START
        ).apply {
            topMargin = dp(66)
            marginStart = dp(14)
        })
        root.addView(actionBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            bottomMargin = dp(16)
        })

        setContentView(root)
        applyTheme()
        setupGestures()
        loadImage(uri)
    }

    private fun applyTheme() {
        val bgStage = if (darkMode) Color.parseColor("#070A10") else Color.parseColor("#E9EEF5")
        val bgBar = if (darkMode) Color.parseColor("#111827") else Color.WHITE
        val fgText = if (darkMode) Color.parseColor("#F1F5F9") else Color.parseColor("#111827")
        val fgIcon = if (darkMode) Color.parseColor("#E2E8F0") else Color.parseColor("#1F2937")
        val pillBg = if (darkMode) Color.parseColor("#EB111827") else Color.parseColor("#F2FFFFFF")
        val pillStroke = if (darkMode) Color.parseColor("#33FFFFFF") else Color.parseColor("#1A0F172A")

        root.setBackgroundColor(bgStage)
        topBar.setBackgroundColor(bgBar)
        topDivider.setBackgroundColor(if (darkMode) Color.parseColor("#1F2937") else Color.parseColor("#E2E8F0"))
        titleText.setTextColor(fgText)
        listOf(backBtn, rotateBtn, shareBtn, moreBtn).forEach { it.setTextColor(fgIcon) }

        metaPill.setTextColor(fgText)
        metaPill.background = GradientDrawable().apply {
            setColor(pillBg)
            cornerRadius = dp(999).toFloat()
            setStroke(1, pillStroke)
        }
        actionBar.background = GradientDrawable().apply {
            setColor(pillBg)
            cornerRadius = dp(20).toFloat()
            setStroke(1, pillStroke)
        }
        for (i in 0 until actionBar.childCount) {
            val chip = actionBar.getChildAt(i) as? LinearLayout
            val lbl = chip?.getChildAt(1) as? TextView
            lbl?.setTextColor(fgIcon)
        }

        window.statusBarColor = bgBar
        window.navigationBarColor = bgStage
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }
    }

    private fun makeActionChip(emoji: String, label: String, colorHex: String, url: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(4), dp(2), dp(4), dp(2))
            isClickable = true
            isFocusable = true
            val ico = TextView(this@ImageViewerActivity).apply {
                text = emoji
                textSize = 15f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(colorHex))
                    cornerRadius = dp(12).toFloat()
                }
            }
            val txt = TextView(this@ImageViewerActivity).apply {
                text = label
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            }
            addView(ico)
            addView(txt)
            setOnClickListener {
                startActivity(Intent(this@ImageViewerActivity, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_START_URL, url)
                })
            }
        }
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, if (darkMode) "☀  Light Mode" else "☾  Dark Mode")
        popup.menu.add(0, 2, 1, "↻  Rotate 90°")
        popup.menu.add(0, 3, 2, "⇄  Flip Horizontal")
        popup.menu.add(0, 4, 3, "↺  Reset View")
        popup.menu.add(0, 5, 4, "↓  Save Copy to Downloads")
        popup.menu.add(0, 6, 5, "⎙  Print Image")
        popup.menu.add(0, 7, 6, "ℹ  Image Details")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    darkMode = !darkMode
                    applyTheme()
                }
                2 -> {
                    rotationDeg = (rotationDeg + 90f) % 360f
                    imageView.animate().rotation(rotationDeg).setDuration(200L).start()
                }
                3 -> {
                    flippedH = !flippedH
                    imageView.animate().scaleX(if (flippedH) -zoomScale else zoomScale).setDuration(180L).start()
                }
                4 -> {
                    zoomScale = 1f; rotationDeg = 0f; flippedH = false; panX = 0f; panY = 0f
                    imageView.animate().scaleX(1f).scaleY(1f).rotation(0f).translationX(0f).translationY(0f).setDuration(200L).start()
                }
                5 -> saveCopyToDownloads()
                6 -> printImage()
                7 -> showImageDetails()
            }
            true
        }
        popup.show()
    }

    private fun setupGestures() {
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1.0f, 4.0f)
                clampAndApplyTransform()
                return true
            }
        })
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                zoomScale = if (zoomScale > 1.3f) 1f else 2.4f
                if (zoomScale == 1f) { panX = 0f; panY = 0f }
                imageView.animate().scaleX(zoomScale).scaleY(zoomScale).translationX(panX).translationY(panY).setDuration(180L).start()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                chromeVisible = !chromeVisible
                val alpha = if (chromeVisible) 1f else 0f
                val vis = if (chromeVisible) View.VISIBLE else View.GONE
                listOf(topBar, topDivider, metaPill, actionBar).forEach { v ->
                    v.animate().alpha(alpha).setDuration(160L).withEndAction { v.visibility = vis }.start()
                }
                return true
            }
        })

        imageView.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            gestureDetector.onTouchEvent(ev)
            if (zoomScale > 1.02f && !scaleDetector.isInProgress) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lastTouchX = ev.rawX; lastTouchY = ev.rawY; isDragging = true }
                    MotionEvent.ACTION_MOVE -> if (isDragging && ev.pointerCount == 1) {
                        panX += ev.rawX - lastTouchX
                        panY += ev.rawY - lastTouchY
                        lastTouchX = ev.rawX; lastTouchY = ev.rawY
                        clampAndApplyTransform()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isDragging = false
                }
            }
            true
        }
    }

    private fun clampAndApplyTransform() {
        val maxX = (imageView.width * (zoomScale - 1f)) / 2f
        val maxY = (imageView.height * (zoomScale - 1f)) / 2f
        panX = if (zoomScale <= 1.01f) 0f else panX.coerceIn(-maxX, maxX)
        panY = if (zoomScale <= 1.01f) 0f else panY.coerceIn(-maxY, maxY)
        imageView.scaleX = if (flippedH) -zoomScale else zoomScale
        imageView.scaleY = zoomScale
        imageView.translationX = panX
        imageView.translationY = panY
    }

    private fun loadImage(uri: Uri) {
        try {
            val dir = File(cacheDir, "shared_images").apply { if (!exists()) mkdirs() }
            val ext = docName.substringAfterLast('.', "jpg").lowercase().take(4)
            val copy = File(dir, "viewer_current.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(copy).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot read image")
            tempImageFile = copy

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(copy.absolutePath, bounds)
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            origWidth = origW
            origHeight = origH

            var sample = 1
            while (origW / sample > 2048 || origH / sample > 2048) sample *= 2
            val bmp = BitmapFactory.decodeFile(copy.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: throw IllegalStateException("Invalid image")
            currentBitmap = bmp
            imageView.setImageBitmap(bmp)

            val kb = (copy.length() / 1024L).coerceAtLeast(1L)
            metaPill.text = "${origW}×${origH} px · ${kb} KB"
            metaPill.visibility = View.VISIBLE
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open image", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun saveCopyToDownloads() {
        val src = tempImageFile ?: return
        try {
            val outDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            if (!outDir.exists()) outDir.mkdirs()
            val safeName = docName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "kp_image.jpg" }
            val dest = File(outDir, safeName)
            src.copyTo(dest, overwrite = true)
            Toast.makeText(this, "✓ Saved to Downloads/$safeName", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not save copy — use Share instead", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImageDetails() {
        val file = tempImageFile ?: return
        val bytes = file.length()
        val sizeStr = if (bytes >= 1024L * 1024L) {
            String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        } else {
            "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        }
        val ext = file.extension.uppercase().ifBlank { "IMG" }
        val info = buildString {
            appendLine("File: $docName")
            appendLine("Dimensions: ${origWidth} × ${origHeight} px")
            appendLine("Size: $sizeStr (${bytes.toString()} bytes)")
            appendLine("Format: $ext")
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Image Details")
            .setMessage(info.trim())
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareImage() {
        try {
            val file = tempImageFile ?: return
            val shareUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share $docName"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not share image", Toast.LENGTH_SHORT).show()
        }
    }

    private fun printImage() {
        val file = tempImageFile ?: return
        try {
            val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print(docName, object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldA: PrintAttributes?, newA: PrintAttributes, sig: CancellationSignal?,
                    cb: LayoutResultCallback, extras: Bundle?
                ) {
                    if (sig?.isCanceled == true) { cb.onLayoutCancelled(); return }
                    cb.onLayoutFinished(PrintDocumentInfo.Builder(docName).setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO).build(), true)
                }

                override fun onWrite(
                    pages: Array<out android.print.PageRange>?, dest: ParcelFileDescriptor,
                    sig: CancellationSignal?, cb: WriteResultCallback
                ) {
                    try {
                        file.inputStream().use { i -> FileOutputStream(dest.fileDescriptor).use { o -> i.copyTo(o) } }
                        cb.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                    } catch (e: Exception) { cb.onWriteFailed(e.message) }
                }
            }, null)
        } catch (_: Exception) {
            Toast.makeText(this, "Print unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun queryFileName(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "Image.jpg"
        } catch (_: Exception) { "Image.jpg" }
    }

    private fun makeIconBtn(symbol: String, onClick: () -> Unit): TextView {
        val out = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        return TextView(this).apply {
            text = symbol
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            if (out.resourceId != 0) setBackgroundResource(out.resourceId)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onDestroy() {
        currentBitmap?.recycle()
        super.onDestroy()
    }
}
