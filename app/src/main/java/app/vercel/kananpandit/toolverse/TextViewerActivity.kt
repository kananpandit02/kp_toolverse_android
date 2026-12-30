package app.vercel.kananpandit.toolverse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 100% Offline Clean Text / CSV / Markdown Viewer ("Open with" & "Share to KP ToolVerse").
 * - Clean White / Night Mode UI with synced status/nav bars
 * - Offline Search with live yellow match highlighting
 * - Font size A- / A+, Copy All, Share, Word & Line count pill
 */
class TextViewerActivity : AppCompatActivity() {

    private var rawText = ""
    private var docName = "Note.txt"
    private var darkMode = false
    private var fontSizeSp = 14.5f

    private lateinit var root: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var topDivider: View
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchCount: TextView
    private lateinit var titleText: TextView
    private lateinit var backBtn: TextView
    private lateinit var findBtn: TextView
    private lateinit var shareBtn: TextView
    private lateinit var moreBtn: TextView
    private lateinit var searchBackBtn: TextView
    private lateinit var metaPill: TextView
    private lateinit var bodyText: TextView
    private lateinit var scrollView: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri: Uri? = intent?.data ?: run {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        }
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)

        if (uri != null) {
            docName = queryFileName(uri)
            val isDocx = docName.endsWith(".docx", ignoreCase = true) ||
                intent?.type?.contains("wordprocessingml", ignoreCase = true) == true
            rawText = try {
                if (isDocx) readDocxText(uri)
                else contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Exception) {
                "Could not read file."
            }
        } else if (!sharedText.isNullOrBlank()) {
            docName = "Shared Note.txt"
            rawText = sharedText
        } else {
            Toast.makeText(this, "No text selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        root = FrameLayout(this)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            elevation = dp(4).toFloat()
        }
        backBtn = makeIconBtn("←") { finish() }
        val badge = TextView(this).apply {
            text = "TXT"
            setTextColor(Color.WHITE)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4F46E5"))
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
        findBtn = makeIconBtn("⌕") { openSearch() }
        shareBtn = makeIconBtn("↗") { shareText() }
        moreBtn = makeIconBtn("⋮") { showMoreMenu(moreBtn) }
        topBar.addView(backBtn)
        topBar.addView(badge)
        topBar.addView(titleText)
        topBar.addView(findBtn)
        topBar.addView(shareBtn)
        topBar.addView(moreBtn)

        topDivider = View(this).apply { elevation = dp(5).toFloat() }

        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(10), dp(8))
            elevation = dp(6).toFloat()
            visibility = View.GONE
        }
        searchBackBtn = makeIconBtn("←") { closeSearch() }
        searchInput = EditText(this).apply {
            hint = "Search text…"
            isSingleLine = true
            background = null
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    renderHighlighted(s?.toString()?.trim().orEmpty())
                }
            })
        }
        searchCount = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), 0, dp(4), 0)
        }
        searchBar.addView(searchBackBtn)
        searchBar.addView(searchInput)
        searchBar.addView(searchCount)

        bodyText = TextView(this).apply {
            text = rawText
            textSize = fontSizeSp
            setLineSpacing(0f, 1.45f)
            setTextIsSelectable(true)
            setPadding(dp(16), dp(104), dp(16), dp(48))
        }
        scrollView = ScrollView(this).apply {
            addView(bodyText)
        }

        val words = if (rawText.isBlank()) 0 else rawText.trim().split(Regex("\\s+")).size
        val lines = if (rawText.isEmpty()) 0 else rawText.lines().size
        metaPill = TextView(this).apply {
            text = "$words words · $lines lines"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(5), dp(12), dp(5))
            elevation = dp(4).toFloat()
        }

        root.addView(scrollView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(56), Gravity.TOP
        ))
        root.addView(topDivider, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, 1.coerceAtLeast(dp(1)), Gravity.TOP
        ).apply { topMargin = dp(56) })
        root.addView(searchBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(56), Gravity.TOP
        ))
        root.addView(metaPill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START
        ).apply {
            topMargin = dp(66)
            marginStart = dp(14)
        })

        setContentView(root)
        applyTheme()
    }

    private fun applyTheme() {
        val bgStage = if (darkMode) Color.parseColor("#0F172A") else Color.parseColor("#F8FAFC")
        val bgBar = if (darkMode) Color.parseColor("#1E2228") else Color.WHITE
        val fgText = if (darkMode) Color.parseColor("#E2E8F0") else Color.parseColor("#1E293B")
        val fgMuted = if (darkMode) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")

        root.setBackgroundColor(bgStage)
        topBar.setBackgroundColor(bgBar)
        searchBar.setBackgroundColor(bgBar)
        topDivider.setBackgroundColor(if (darkMode) Color.parseColor("#2A313C") else Color.parseColor("#E2E8F0"))
        titleText.setTextColor(fgText)
        bodyText.setTextColor(fgText)
        searchInput.setTextColor(fgText)
        searchInput.setHintTextColor(fgMuted)
        searchCount.setTextColor(fgMuted)
        listOf(backBtn, findBtn, shareBtn, moreBtn, searchBackBtn).forEach { it.setTextColor(fgText) }

        metaPill.setTextColor(fgText)
        metaPill.background = GradientDrawable().apply {
            setColor(if (darkMode) Color.parseColor("#EB1E2228") else Color.parseColor("#F2FFFFFF"))
            cornerRadius = dp(999).toFloat()
            setStroke(1, if (darkMode) Color.parseColor("#33FFFFFF") else Color.parseColor("#1A0F172A"))
        }

        window.statusBarColor = bgBar
        window.navigationBarColor = bgStage
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }
    }

    private fun openSearch() {
        topBar.visibility = View.GONE
        searchBar.visibility = View.VISIBLE
        searchInput.requestFocus()
    }

    private fun closeSearch() {
        searchBar.visibility = View.GONE
        topBar.visibility = View.VISIBLE
        searchInput.setText("")
        searchCount.text = ""
        bodyText.text = rawText
    }

    private fun renderHighlighted(query: String) {
        if (query.isEmpty()) {
            bodyText.text = rawText
            searchCount.text = ""
            return
        }
        val span = SpannableString(rawText)
        val lowBody = rawText.lowercase()
        val lowQ = query.lowercase()
        var from = 0
        var count = 0
        val hiColor = if (darkMode) Color.parseColor("#92400E") else Color.parseColor("#FDE047")
        while (from <= lowBody.length - lowQ.length) {
            val at = lowBody.indexOf(lowQ, from)
            if (at < 0) break
            span.setSpan(BackgroundColorSpan(hiColor), at, at + lowQ.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            count++
            from = at + lowQ.length.coerceAtLeast(1)
        }
        bodyText.text = span
        searchCount.text = "$count"
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, if (darkMode) "☀  Light Mode" else "☾  Night Mode")
        popup.menu.add(0, 2, 1, "A+  Larger Text")
        popup.menu.add(0, 3, 2, "A−  Smaller Text")
        popup.menu.add(0, 4, 3, "⎘  Copy All Text")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { darkMode = !darkMode; applyTheme() }
                2 -> { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(26f); bodyText.textSize = fontSizeSp }
                3 -> { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(11f); bodyText.textSize = fontSizeSp }
                4 -> {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText(docName, rawText))
                    Toast.makeText(this, "✓ Copied all text", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        popup.show()
    }

    private fun shareText() {
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, docName)
                putExtra(Intent.EXTRA_TEXT, rawText.take(100_000))
            }, "Share $docName"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not share text", Toast.LENGTH_SHORT).show()
        }
    }

    private fun readDocxText(uri: Uri): String {
        val sb = StringBuilder()
        contentResolver.openInputStream(uri)?.use { stream ->
            java.util.zip.ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val parser = android.util.Xml.newPullParser()
                        parser.setInput(zis, "UTF-8")
                        var event = parser.eventType
                        var inText = false
                        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                            when (event) {
                                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                                    if (parser.name == "t") inText = true
                                    else if (parser.name == "br" || parser.name == "cr") sb.append('\n')
                                    else if (parser.name == "tab") sb.append('\t')
                                }
                                org.xmlpull.v1.XmlPullParser.TEXT -> {
                                    if (inText) sb.append(parser.text)
                                }
                                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                                    if (parser.name == "t") inText = false
                                    else if (parser.name == "p") sb.append("\n\n")
                                }
                            }
                            event = parser.next()
                        }
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
            .ifEmpty { "No readable text found in this DOCX file." }
    }

    private fun queryFileName(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "Note.txt"
        } catch (_: Exception) { "Note.txt" }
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
}
