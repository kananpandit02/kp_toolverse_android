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
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 100% Offline Flagship Native Google Drive-Style PDF Reader (v2.2.0).
 * - Clean White Google Drive UI + full Night Reading Mode (status bar synced!)
 * - Simple Top Bar: Back, PDF badge + Title, Search, Share, and vertical ⋮ Menu
 * - Password-Protected PDF support (Aadhaar, PAN, Bank Statements) via PdfBox decrypt
 * - Auto-Resume Reading Position & Page Bookmarks (☆ / ★) via SharedPreferences
 * - Keep Screen On toggle, Direct Print, Edit in PDF Studio
 * - Offline Find in Page pill bar with match count (1 / N) & ↑/↓ jump
 * - Smooth pinch/double-tap zoom, bounded pan, tap-to-hide fullscreen, clickable 1 / N jump
 */
class PdfViewerActivity : AppCompatActivity() {

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var tempPdfFile: File? = null
    private var originalPdfFile: File? = null
    private var sourceUri: Uri? = null
    private var docName = "Document.pdf"
    private var totalPages = 0
    private var currentPage = 0

    private lateinit var root: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var backBtn: TextView
    private lateinit var findBtn: TextView
    private lateinit var shareBtn: TextView
    private lateinit var moreBtn: TextView
    private lateinit var searchBar: LinearLayout
    private lateinit var searchPill: LinearLayout
    private lateinit var searchBackBtn: TextView
    private lateinit var searchInput: EditText
    private lateinit var searchCount: TextView
    private lateinit var searchPrevBtn: TextView
    private lateinit var searchNextBtn: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var pagePill: TextView
    private lateinit var titleText: TextView
    private lateinit var topDivider: View

    private val renderPool = Executors.newSingleThreadExecutor()
    private val searchPool = Executors.newSingleThreadExecutor()

    private var zoomScale = 1.0f
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private var nightMode = false
    private var keepScreenOn = false
    private var chromeVisible = true
    private var activePassword: String? = null

    private var cachedPageTexts: List<String>? = null
    private var extractingText = false
    private var matchPages: List<Int> = emptyList()
    private var matchIndex = -1

    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector

    private val readerPrefs by lazy { getSharedPreferences("kp_pdf_reader", Context.MODE_PRIVATE) }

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
            Toast.makeText(this, "No PDF selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sourceUri = uri
        docName = queryFileName(uri)

        root = FrameLayout(this)

        // Clean Google Drive Top Bar (Back + PDF badge + Title + Search + Share + ⋮ Menu)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(4).toFloat()
        }

        backBtn = makeIconBtn("←") { finish() }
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
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        findBtn = makeIconBtn("⌕") { openSearchBar() }
        shareBtn = makeIconBtn("↗") { sharePdf(docName) }
        moreBtn = makeIconBtn("⋮") { showMoreMenu(moreBtn) }

        topBar.addView(backBtn)
        topBar.addView(badge)
        topBar.addView(titleText)
        topBar.addView(findBtn)
        topBar.addView(shareBtn)
        topBar.addView(moreBtn)

        // Premium Pill Search Bar Overlay
        searchBar = buildSearchBar()
        searchBar.visibility = View.GONE

        // Vertical continuous scroll PDF pages
        layoutManager = LinearLayoutManager(this)
        recycler = RecyclerView(this).apply {
            this.layoutManager = this@PdfViewerActivity.layoutManager
            clipToPadding = false
            setPadding(dp(10), dp(68), dp(10), dp(52))
        }

        // Floating clickable page pill (1 / N → quick Page Jump dialog!)
        pagePill = TextView(this).apply {
            text = "1 / 1"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            elevation = dp(4).toFloat()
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
        topDivider = View(this).apply {
            elevation = dp(5).toFloat()
        }
        root.addView(topDivider, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            1.coerceAtLeast(dp(1)),
            Gravity.TOP
        ).apply { topMargin = dp(56) })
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
        applyTheme()
        setupGestures()
        copyAndOpenPdf(uri)
    }

    private fun applyTheme() {
        val bgStage = if (nightMode) Color.parseColor("#14171C") else Color.parseColor("#EEF2F6")
        val bgBar = if (nightMode) Color.parseColor("#1E2228") else Color.WHITE
        val fgText = if (nightMode) Color.parseColor("#F1F5F9") else Color.parseColor("#111827")
        val fgIcon = if (nightMode) Color.parseColor("#E2E8F0") else Color.parseColor("#1F2937")
        val fgMuted = if (nightMode) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val pillBg = if (nightMode) Color.parseColor("#EB1E2228") else Color.parseColor("#F2FFFFFF")
        val pillStroke = if (nightMode) Color.parseColor("#33FFFFFF") else Color.parseColor("#1A0F172A")
        val searchBg = if (nightMode) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")

        root.setBackgroundColor(bgStage)
        recycler.setBackgroundColor(bgStage)
        topBar.setBackgroundColor(bgBar)
        searchBar.setBackgroundColor(bgBar)
        topDivider.setBackgroundColor(if (nightMode) Color.parseColor("#2A313C") else Color.parseColor("#E2E8F0"))
        titleText.setTextColor(fgText)

        listOf(backBtn, findBtn, shareBtn, moreBtn, searchBackBtn, searchPrevBtn, searchNextBtn).forEach {
            it.setTextColor(fgIcon)
        }
        searchInput.setTextColor(fgText)
        searchInput.setHintTextColor(fgMuted)
        searchCount.setTextColor(fgMuted)
        searchPill.background = GradientDrawable().apply {
            setColor(searchBg)
            cornerRadius = dp(999).toFloat()
        }
        pagePill.setTextColor(fgText)
        pagePill.background = GradientDrawable().apply {
            setColor(pillBg)
            cornerRadius = dp(999).toFloat()
            setStroke(1, pillStroke)
        }

        // Sync system status bar & nav bar cleanly
        window.statusBarColor = bgBar
        window.navigationBarColor = bgStage
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !nightMode
            isAppearanceLightNavigationBars = !nightMode
        }

        recycler.adapter?.notifyDataSetChanged()
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val isBookmarked = getBookmarks().contains(currentPage)
        popup.menu.add(0, 1, 0, if (nightMode) "☀  Day Reading Mode" else "☾  Night Reading Mode")
        popup.menu.add(0, 2, 1, if (isBookmarked) "★  Remove Bookmark (P.${currentPage + 1})" else "☆  Bookmark Page ${currentPage + 1}")
        popup.menu.add(0, 3, 2, "🔖  View Bookmarks (${getBookmarks().size})")
        popup.menu.add(0, 4, 3, if (keepScreenOn) "✓  Keep Screen On (ON)" else "💡  Keep Screen On")
        popup.menu.add(0, 5, 4, "⎙  Print PDF")
        popup.menu.add(0, 6, 5, "✎  Edit in PDF Studio")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    nightMode = !nightMode
                    applyTheme()
                }
                2 -> toggleBookmark(currentPage)
                3 -> showBookmarksDialog()
                4 -> {
                    keepScreenOn = !keepScreenOn
                    if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    Toast.makeText(
                        this,
                        if (keepScreenOn) "Screen will stay on while reading" else "Normal screen timeout restored",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                5 -> printPdf(docName)
                6 -> {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_START_URL, "https://kananpandit.vercel.app/tools/pdf-merge.html")
                    })
                }
            }
            true
        }
        popup.show()
    }

    private fun docKey(): String {
        val safe = docName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)
        return "${safe}_$totalPages"
    }

    private fun getBookmarks(): Set<Int> {
        val raw = readerPrefs.getString("bm_${docKey()}", "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0 until totalPages }.toSet()
    }

    private fun toggleBookmark(pageIdx: Int) {
        val set = getBookmarks().toMutableSet()
        val added = if (set.contains(pageIdx)) { set.remove(pageIdx); false } else { set.add(pageIdx); true }
        readerPrefs.edit().putString("bm_${docKey()}", set.sorted().joinToString(",")).apply()
        Toast.makeText(
            this,
            if (added) "★ Bookmarked page ${pageIdx + 1}" else "Removed bookmark for page ${pageIdx + 1}",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showBookmarksDialog() {
        val list = getBookmarks().sorted()
        if (list.isEmpty()) {
            Toast.makeText(this, "No bookmarks saved yet for this PDF", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = list.map { "★  Page ${it + 1}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bookmarks ($docName)")
            .setItems(labels) { _, which ->
                val target = list[which]
                layoutManager.scrollToPositionWithOffset(target, dp(10))
                pagePill.text = "${target + 1} / $totalPages"
                currentPage = target
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun buildSearchBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(6).toFloat()
        }

        searchBackBtn = makeIconBtn("←") { closeSearchBar() }
        searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(8), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginEnd = dp(4)
            }
        }
        searchInput = EditText(this).apply {
            hint = "Search in PDF…"
            textSize = 15f
            isSingleLine = true
            background = null
            setPadding(0, 0, dp(6), 0)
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
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), 0)
        }
        searchPill.addView(searchInput)
        searchPill.addView(searchCount)

        searchPrevBtn = makeIconBtn("↑") { stepMatch(-1) }
        searchNextBtn = makeIconBtn("↓") { stepMatch(1) }

        bar.addView(searchBackBtn)
        bar.addView(searchPill)
        bar.addView(searchPrevBtn)
        bar.addView(searchNextBtn)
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
                val pw = activePassword
                val doc = if (!pw.isNullOrEmpty()) PDDocument.load(file, pw) else PDDocument.load(file)
                doc.use {
                    val stripper = PDFTextStripper()
                    for (p in 1..it.numberOfPages) {
                        stripper.startPage = p
                        stripper.endPage = p
                        extracted.add(stripper.getText(it).lowercase())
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
            currentPage = hits[0]
            pagePill.text = "${hits[0] + 1} / $totalPages"
        }
    }

    private fun stepMatch(delta: Int) {
        if (matchPages.isEmpty()) return
        matchIndex = (matchIndex + delta + matchPages.size) % matchPages.size
        searchCount.text = "${matchIndex + 1} / ${matchPages.size}"
        val p = matchPages[matchIndex]
        layoutManager.scrollToPositionWithOffset(p, dp(10))
        currentPage = p
        pagePill.text = "${p + 1} / $totalPages"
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
                topDivider.animate().alpha(targetAlpha).setDuration(160L)
                    .withEndAction { topDivider.visibility = if (chromeVisible) View.VISIBLE else View.GONE }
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
                    currentPage = p - 1
                    pagePill.text = "$p / $totalPages"
                } else {
                    Toast.makeText(this, "Enter 1 to $totalPages", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun copyAndOpenPdf(uri: Uri) {
        try {
            val dir = File(cacheDir, "shared_pdfs").apply { if (!exists()) mkdirs() }
            val copy = File(dir, "viewer_current.pdf")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(copy).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot read PDF stream")
            originalPdfFile = copy
            openPdfFile(copy)
        } catch (_: Exception) {
            showError("Could not open \"$docName\".\nThe file may be damaged.")
        }
    }

    private fun openPdfFile(file: File) {
        try {
            tempPdfFile = file
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)
            fileDescriptor = fd
            pdfRenderer = renderer

            totalPages = renderer.pageCount
            if (totalPages <= 0) throw IllegalStateException("PDF has no pages")

            recycler.adapter = PdfPageAdapter(renderer)
            pagePill.visibility = View.VISIBLE

            // Auto-resume last reading page!
            val savedPage = if (totalPages > 1) {
                readerPrefs.getInt("pos_${docKey()}", 0).coerceIn(0, totalPages - 1)
            } else 0
            currentPage = savedPage
            pagePill.text = "${savedPage + 1} / $totalPages"

            if (savedPage > 0) {
                recycler.post {
                    layoutManager.scrollToPositionWithOffset(savedPage, dp(10))
                    Toast.makeText(this, "Resumed at page ${savedPage + 1}", Toast.LENGTH_SHORT).show()
                }
            }

            recycler.clearOnScrollListeners()
            recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val pos = layoutManager.findFirstCompletelyVisibleItemPosition()
                        .takeIf { it >= 0 } ?: layoutManager.findFirstVisibleItemPosition()
                    if (pos >= 0 && pos != currentPage) {
                        currentPage = pos
                        pagePill.text = "${pos + 1} / $totalPages"
                        if (totalPages > 1) {
                            readerPrefs.edit().putInt("pos_${docKey()}", pos).apply()
                        }
                    }
                }
            })
        } catch (_: SecurityException) {
            promptForPassword()
        } catch (_: Exception) {
            showError("Could not open \"$docName\".\nThe file may be damaged or unsupported.")
        }
    }

    private fun promptForPassword(wrongBefore: Boolean = false) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Enter PDF password"
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle(if (wrongBefore) "Wrong Password — Try Again" else "Password-Protected PDF")
            .setMessage("\"$docName\" is locked (e.g. Aadhaar, PAN or Bank Statement). Enter password to view offline:")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Unlock") { _, _ ->
                val pw = input.text?.toString().orEmpty()
                if (pw.isEmpty()) {
                    promptForPassword(true)
                    return@setPositiveButton
                }
                decryptAndOpen(pw)
            }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .show()
    }

    private fun decryptAndOpen(password: String) {
        val src = originalPdfFile ?: return
        Toast.makeText(this, "Unlocking PDF…", Toast.LENGTH_SHORT).show()
        searchPool.execute {
            try {
                PDFBoxResourceLoader.init(applicationContext)
                val out = File(src.parentFile, "viewer_unlocked.pdf")
                PDDocument.load(src, password).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    doc.save(out)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    activePassword = null
                    openPdfFile(out)
                }
            } catch (_: InvalidPasswordException) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) promptForPassword(true)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showError("Could not unlock \"$docName\".\nPlease check the password or try PDF Unlocker.")
                    }
                }
            }
        }
    }

    private fun showError(message: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(if (nightMode) Color.parseColor("#14171C") else Color.parseColor("#EEF2F6"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            addView(TextView(this@PdfViewerActivity).apply {
                text = message
                setTextColor(if (nightMode) Color.parseColor("#E2E8F0") else Color.parseColor("#1E293B"))
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(20))
            })
            addView(Button(this@PdfViewerActivity).apply {
                text = "Open PDF Studio"
                setBackgroundColor(Color.parseColor("#2563EB"))
                setTextColor(Color.WHITE)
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
        val outValue = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
        return TextView(this).apply {
            text = symbol
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            if (outValue.resourceId != 0) setBackgroundResource(outValue.resourceId)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { onClick() }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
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
                setPadding(1, 1, 1, 1)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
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
                        val targetW = resources.displayMetrics.widthPixels.coerceAtMost(1800)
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
