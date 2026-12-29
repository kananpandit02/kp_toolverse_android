package app.vercel.kananpandit.toolverse

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 100% Offline Native Google Drive-Style PDF Reader.
 * Features:
 * - Vertical continuous scroll via PdfRenderer (hardware accelerated)
 * - Smooth pinch-to-zoom, double-tap zoom (1x <-> 2x), and bounded drag/pan while zoomed
 * - Single-tap immersive hide/show chrome (top bar & page pill)
 * - Tap floating "1 / N" pill for quick Page Jump dialog
 * - 100% offline Find in Page text search (lazy PdfBox background extraction + cached matches)
 * - Direct Print (PrintManager), Night Reading Mode, Share, and Edit in PDF Studio
 */
class PdfViewerActivity : AppCompatActivity() {

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var tempPdfFile: File? = null
    private var sourceUri: Uri? = null
    private var totalPages = 0

    private lateinit var root: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchCount: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var pagePill: TextView
    private lateinit var titleText: TextView
    private lateinit var nightBtn: TextView

    private val renderPool = Executors.newSingleThreadExecutor()
    private val searchPool = Executors.newSingleThreadExecutor()

    private var zoomScale = 1.0f
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private var nightMode = false
    private var chromeVisible = true

    // Lazy cached page texts for instant offline Find in Page
    private var cachedPageTexts: List<String>? = null
    private var extractingText = false
    private var matchPages: List<Int> = emptyList()
    private var matchIndex = -1

    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = intent?.data
        if (uri == null) {
            Toast.makeText(this, "No PDF selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sourceUri = uri
        val docName = queryFileName(uri)

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#1B1F24"))
        }

        // Top Google Drive App Bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#20242A"))
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(4).toFloat()
        }

        val backBtn = makeIconBtn("←") { finish() }
        val badge = TextView(this).apply {
            text = "PDF"
            setTextColor(Color.WHITE)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EA4335"))
                cornerRadius = dp(6).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(2)
                marginEnd = dp(8)
            }
        }
        titleText = TextView(this).apply {
            text = docName
            setTextColor(Color.parseColor("#F1F3F4"))
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val findBtn = makeIconBtn("⌕") { openSearchBar() }
        nightBtn = makeIconBtn("☾") {
            nightMode = !nightMode
            nightBtn.text = if (nightMode) "☀" else "☾"
            recycler.adapter?.notifyDataSetChanged()
        }
        val printBtn = makeIconBtn("⎙") { printPdf(docName) }
        val shareBtn = makeIconBtn("↗") { sharePdf(docName) }
        val editBtn = makeIconBtn("✎") {
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_START_URL, "https://kananpandit.vercel.app/tools/pdf-merge.html")
            })
        }

        topBar.addView(backBtn)
        topBar.addView(badge)
        topBar.addView(titleText)
        topBar.addView(findBtn)
        topBar.addView(nightBtn)
        topBar.addView(printBtn)
        topBar.addView(editBtn)
        topBar.addView(shareBtn)

        // Sleek Find-in-Page Search Bar Overlay
        searchBar = buildSearchBar()
        searchBar.visibility = View.GONE

        // Vertical continuous scroll PDF pages
        layoutManager = LinearLayoutManager(this)
        recycler = RecyclerView(this).apply {
            this.layoutManager = this@PdfViewerActivity.layoutManager
            setBackgroundColor(Color.parseColor("#1B1F24"))
            clipToPadding = false
            setPadding(dp(10), dp(68), dp(10), dp(48))
        }

        // Floating clickable page pill (1 / N → opens quick Page Jump dialog!)
        pagePill = TextView(this).apply {
            text = "1 / 1"
            setTextColor(Color.parseColor("#F1F3F4"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D920242A"))
                cornerRadius = dp(999).toFloat()
                setStroke(1, Color.parseColor("#44FFFFFF"))
            }
            visibility = View.GONE
            setOnClickListener { showJumpDialog() }
        }

        root.addView(recycler, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(56),
            Gravity.TOP
        ))
        root.addView(searchBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(56),
            Gravity.TOP
        ))
        root.addView(pagePill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            topMargin = dp(66)
            marginStart = dp(14)
        })

        setContentView(root)

        setupGestures()
        openPdf(uri, docName)
    }

    private fun buildSearchBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#20242A"))
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(6).toFloat()
        }

        val closeSearch = makeIconBtn("←") { closeSearchBar() }
        searchInput = EditText(this).apply {
            hint = "Find in PDF…"
            setHintTextColor(Color.parseColor("#9AA0A6"))
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            background = null
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    runSearch(s?.toString()?.trim().orEmpty())
                }
            })
        }
        searchCount = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#9AA0A6"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), 0, dp(6), 0)
        }
        val prevMatch = makeIconBtn("↑") { stepMatch(-1) }
        val nextMatch = makeIconBtn("↓") { stepMatch(1) }

        bar.addView(closeSearch)
        bar.addView(searchInput)
        bar.addView(searchCount)
        bar.addView(prevMatch)
        bar.addView(nextMatch)
        return bar
    }

    private fun openSearchBar() {
        topBar.visibility = View.GONE
        searchBar.visibility = View.VISIBLE
        searchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        ensureTextExtracted()
    }

    private fun closeSearchBar() {
        searchBar.visibility = View.GONE
        topBar.visibility = View.VISIBLE
        searchInput.setText("")
        searchCount.text = ""
        matchPages = emptyList()
        matchIndex = -1
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun ensureTextExtracted() {
        if (cachedPageTexts != null || extractingText) return
        val file = tempPdfFile ?: return
        extractingText = true
        searchCount.text = "…"
        searchPool.execute {
            val extracted = mutableListOf<String>()
            try {
                PDFBoxResourceLoader.init(applicationContext)
                PDDocument.load(file).use { doc ->
                    val stripper = PDFTextStripper()
                    val count = doc.numberOfPages
                    for (p in 1..count) {
                        stripper.startPage = p
                        stripper.endPage = p
                        extracted.add(stripper.getText(doc).lowercase())
                    }
                }
            } catch (_: Exception) {
                extracted.clear()
            }
            runOnUiThread {
                extractingText = false
                cachedPageTexts = extracted
                val q = searchInput.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) runSearch(q) else searchCount.text = ""
            }
        }
    }

    private fun runSearch(rawQuery: String) {
        if (rawQuery.isEmpty()) {
            matchPages = emptyList()
            matchIndex = -1
            searchCount.text = ""
            return
        }
        val texts = cachedPageTexts
        if (texts == null) {
            searchCount.text = "…"
            ensureTextExtracted()
            return
        }
        val q = rawQuery.lowercase()
        val hits = mutableListOf<Int>()
        texts.forEachIndexed { idx, body ->
            if (body.contains(q)) hits.add(idx)
        }
        matchPages = hits
        if (hits.isEmpty()) {
            matchIndex = -1
            searchCount.text = "0 / 0"
        } else {
            matchIndex = 0
            searchCount.text = "1 / ${hits.size}"
            layoutManager.scrollToPositionWithOffset(hits[0], dp(10))
        }
    }

    private fun stepMatch(delta: Int) {
        if (matchPages.isEmpty()) return
        matchIndex = (matchIndex + delta + matchPages.size) % matchPages.size
        searchCount.text = "${matchIndex + 1} / ${matchPages.size}"
        layoutManager.scrollToPositionWithOffset(matchPages[matchIndex], dp(10))
    }

    private fun setupGestures() {
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1.0f, 3.5f)
                clampAndApplyTransform()
                return true
            }
        })

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val target = if (zoomScale > 1.25f) 1.0f else 2.0f
                zoomScale = target
                if (target == 1.0f) {
                    panX = 0f
                    panY = 0f
                }
                recycler.animate()
                    .scaleX(target)
                    .scaleY(target)
                    .translationX(panX)
                    .translationY(panY)
                    .setDuration(180L)
                    .start()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (searchBar.visibility == View.VISIBLE) return false
                chromeVisible = !chromeVisible
                val targetAlpha = if (chromeVisible) 1f else 0f
                topBar.animate().alpha(targetAlpha).setDuration(160L)
                    .withEndAction { topBar.visibility = if (chromeVisible) View.VISIBLE else View.GONE }
                    .start()
                if (totalPages > 0) {
                    pagePill.animate().alpha(targetAlpha).setDuration(160L)
                        .withEndAction { pagePill.visibility = if (chromeVisible) View.VISIBLE else View.GONE }
                        .start()
                }
                return true
            }
        })

        recycler.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            gestureDetector.onTouchEvent(ev)

            // Smooth drag/pan when zoomed in
            if (zoomScale > 1.02f && !scaleDetector.isInProgress) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchX = ev.rawX
                        lastTouchY = ev.rawY
                        isDragging = true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (isDragging && ev.pointerCount == 1) {
                            panX += (ev.rawX - lastTouchX)
                            panY += (ev.rawY - lastTouchY)
                            lastTouchX = ev.rawX
                            lastTouchY = ev.rawY
                            clampAndApplyTransform()
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isDragging = false
                }
            } else if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                isDragging = false
            }
            false
        }
    }

    private fun clampAndApplyTransform() {
        val maxPanX = (recycler.width * (zoomScale - 1f)) / 2f
        val maxPanY = (recycler.height * (zoomScale - 1f)) / 2f
        panX = if (zoomScale <= 1.01f) 0f else panX.coerceIn(-maxPanX, maxPanX)
        panY = if (zoomScale <= 1.01f) 0f else panY.coerceIn(-maxPanY, maxPanY)
        recycler.scaleX = zoomScale
        recycler.scaleY = zoomScale
        recycler.translationX = panX
        recycler.translationY = panY
    }

    private fun showJumpDialog() {
        if (totalPages <= 1) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "1 – $totalPages"
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("Jump to page (1–$totalPages)")
            .setView(input)
            .setPositiveButton("Go") { _, _ ->
                val p = input.text?.toString()?.toIntOrNull()
                if (p != null && p in 1..totalPages) {
                    layoutManager.scrollToPositionWithOffset(p - 1, dp(10))
                    pagePill.text = "$p / $totalPages"
                } else {
                    Toast.makeText(this, "Enter 1 to $totalPages", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openPdf(uri: Uri, docName: String) {
        try {
            val cacheDir = File(cacheDir, "shared_pdfs").apply { if (!exists()) mkdirs() }
            val copy = File(cacheDir, "viewer_current.pdf")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(copy).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot read PDF stream")
            tempPdfFile = copy

            val fd = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)
            fileDescriptor = fd
            pdfRenderer = renderer

            totalPages = renderer.pageCount
            if (totalPages <= 0) throw IllegalStateException("PDF has no pages")

            pagePill.text = "1 / $totalPages"
            pagePill.visibility = View.VISIBLE
            recycler.adapter = PdfPageAdapter(renderer)

            recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val pos = layoutManager.findFirstCompletelyVisibleItemPosition()
                        .takeIf { it >= 0 } ?: layoutManager.findFirstVisibleItemPosition()
                    if (pos >= 0) pagePill.text = "${pos + 1} / $totalPages"
                }
            })
        } catch (_: SecurityException) {
            showError("This PDF is password-protected.\nOpen it in KP ToolVerse PDF Unlocker.")
        } catch (_: Exception) {
            showError("Could not open \"$docName\".\nThe file may be damaged or protected.")
        }
    }

    private fun showError(message: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1B1F24"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            addView(TextView(this@PdfViewerActivity).apply {
                text = message
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(20))
            })
            addView(Button(this@PdfViewerActivity).apply {
                text = "Open PDF Studio"
                setBackgroundColor(Color.parseColor("#FACC15"))
                setTextColor(Color.parseColor("#0F172A"))
                setOnClickListener {
                    startActivity(Intent(this@PdfViewerActivity, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_START_URL, "https://kananpandit.vercel.app/tools/pdf-merge.html#unlock")
                    })
                    finish()
                }
            })
        }
        root.addView(box, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ).apply { topMargin = dp(56) })
    }

    private fun printPdf(docName: String) {
        val file = tempPdfFile ?: return
        try {
            val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val adapter = object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder(docName)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .build()
                    callback.onLayoutFinished(info, true)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback
                ) {
                    try {
                        file.inputStream().use { input ->
                            FileOutputStream(destination.fileDescriptor).use { output ->
                                input.copyTo(output)
                            }
                        }
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: Exception) {
                        callback.onWriteFailed(e.message)
                    }
                }
            }
            pm.print(docName, adapter, null)
        } catch (_: Exception) {
            Toast.makeText(this, "Print unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sharePdf(docName: String) {
        try {
            val file = tempPdfFile ?: return
            val shareUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                putExtra(Intent.EXTRA_SUBJECT, docName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share $docName"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not share PDF", Toast.LENGTH_SHORT).show()
        }
    }

    private fun queryFileName(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "Document.pdf"
        } catch (_: Exception) {
            "Document.pdf"
        }
    }

    private fun makeIconBtn(symbol: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            setTextColor(Color.parseColor("#F1F3F4"))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onDestroy() {
        renderPool.shutdownNow()
        searchPool.shutdownNow()
        try { pdfRenderer?.close() } catch (_: Exception) {}
        try { fileDescriptor?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    private inner class PdfPageAdapter(private val renderer: PdfRenderer) :
        RecyclerView.Adapter<PdfPageAdapter.VH>() {

        inner class VH(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val img = ImageView(parent.context).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                elevation = dp(4).toFloat()
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(14)
                }
            }
            return VH(img)
        }

        override fun getItemCount(): Int = renderer.pageCount

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.img.tag = position
            holder.img.setImageBitmap(null)
            holder.img.minimumHeight = dp(320)
            holder.img.colorFilter = if (nightMode) {
                ColorMatrixColorFilter(
                    ColorMatrix(
                        floatArrayOf(
                            -1f, 0f, 0f, 0f, 255f,
                            0f, -1f, 0f, 0f, 255f,
                            0f, 0f, -1f, 0f, 255f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            } else null

            renderPool.execute {
                try {
                    val bmp = synchronized(renderer) {
                        val page = renderer.openPage(position)
                        val targetW = resources.displayMetrics.widthPixels.coerceAtMost(1440)
                        val targetH = (targetW.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        bitmap
                    }
                    runOnUiThread {
                        if (holder.img.tag == position) {
                            holder.img.setImageBitmap(bmp)
                        } else {
                            bmp.recycle()
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }
}
