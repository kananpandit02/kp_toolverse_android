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
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 100% Offline Native Google Drive-Style PDF Reader.
 * Triggered directly by Android "Open with KP ToolVerse" (ACTION_VIEW + application/pdf)
 * or from saved PDFs inside MainActivity.
 */
class PdfViewerActivity : AppCompatActivity() {

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var tempPdfFile: File? = null
    private var sourceUri: Uri? = null

    private lateinit var recycler: RecyclerView
    private lateinit var pagePill: TextView
    private lateinit var titleText: TextView

    private val renderPool = Executors.newSingleThreadExecutor()
    private var zoomScale = 1.0f
    private var nightMode = false
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector
    private lateinit var nightBtn: TextView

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

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#1B1F24"))
        }

        // Top Google Drive App Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#20242A"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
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
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                marginStart = dp(4)
                marginEnd = dp(10)
            }
        }
        titleText = TextView(this).apply {
            text = docName
            setTextColor(Color.parseColor("#F1F3F4"))
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        nightBtn = makeIconBtn("☾") {
            nightMode = !nightMode
            nightBtn.text = if (nightMode) "☀" else "☾"
            recycler.adapter?.notifyDataSetChanged()
        }
        val printBtn = makeIconBtn("⎙") { printPdf(docName) }
        val editBtn = makeIconBtn("✎") {
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_START_URL, "https://kananpandit.vercel.app/tools/pdf-merge.html")
            })
        }
        val shareBtn = makeIconBtn("↗") { sharePdf(docName) }
        val closeBtn = makeIconBtn("✕") { finish() }.apply {
            setTextColor(Color.parseColor("#FECACA"))
        }

        topBar.addView(backBtn)
        topBar.addView(badge)
        topBar.addView(titleText)
        topBar.addView(nightBtn)
        topBar.addView(printBtn)
        topBar.addView(editBtn)
        topBar.addView(shareBtn)
        topBar.addView(closeBtn)

        // Vertical continuous scroll PDF pages
        val layoutManager = LinearLayoutManager(this)
        recycler = RecyclerView(this).apply {
            this.layoutManager = layoutManager
            setBackgroundColor(Color.parseColor("#1B1F24"))
            clipToPadding = false
            setPadding(dp(10), dp(68), dp(10), dp(48))
        }

        // Floating page pill (1 / N)
        pagePill = TextView(this).apply {
            text = "1 / 1"
            setTextColor(Color.parseColor("#F1F3F4"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC20242A"))
                cornerRadius = dp(999).toFloat()
                setStroke(1, Color.parseColor("#33FFFFFF"))
            }
            visibility = View.GONE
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
        root.addView(pagePill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            topMargin = dp(66)
            marginStart = dp(14)
        })

        setContentView(root)

        // Pinch-to-zoom + Double-tap zoom smoothly like Google Drive
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1.0f, 3.0f)
                recycler.scaleX = zoomScale
                recycler.scaleY = zoomScale
                return true
            }
        })
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val target = if (zoomScale > 1.25f) 1.0f else 2.0f
                zoomScale = target
                recycler.animate().scaleX(target).scaleY(target).setDuration(180L).start()
                return true
            }
        })
        recycler.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            gestureDetector.onTouchEvent(ev)
            false
        }

        // Open PDF safely on background thread
        openPdf(uri, root, docName, layoutManager)
    }

    private fun openPdf(
        uri: Uri,
        root: FrameLayout,
        docName: String,
        lm: LinearLayoutManager
    ) {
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

            val total = renderer.pageCount
            if (total <= 0) throw IllegalStateException("PDF has no pages")

            pagePill.text = "1 / $total"
            pagePill.visibility = View.VISIBLE
            recycler.adapter = PdfPageAdapter(renderer)

            recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val pos = lm.findFirstCompletelyVisibleItemPosition()
                        .takeIf { it >= 0 } ?: lm.findFirstVisibleItemPosition()
                    if (pos >= 0) pagePill.text = "${pos + 1} / $total"
                }
            })
        } catch (_: SecurityException) {
            showError(root, "This PDF is password-protected.\nOpen it in KP ToolVerse PDF Unlocker.")
        } catch (_: Exception) {
            showError(root, "Could not open \"$docName\".\nThe file may be damaged or protected.")
        }
    }

    private fun showError(root: FrameLayout, message: String) {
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
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onDestroy() {
        renderPool.shutdownNow()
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
