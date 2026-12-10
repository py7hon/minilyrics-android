package com.iqbalrifai.minilyrics

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.JsonReader
import android.util.JsonToken
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.GridView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import kotlin.concurrent.thread

/** One family from the live Google Fonts catalog metadata. */
data class GFontFamily(val family: String, val category: String,
                       val popularity: Int, val subsets: List<String>) {
    fun previewText(): String = when {
        "japanese" in subsets -> "続きはしないことを知った ♪ Aa 123"
        "korean" in subsets -> "사랑해요 그대를 ♪ Aa 123"
        "chinese-simplified" in subsets || "chinese-traditional" in subsets ->
            "月亮代表我的心 ♪ Aa 123"
        "arabic" in subsets -> "أغنية جميلة ♪ Aa 123"
        "devanagari" in subsets -> "गीत गाओ ♪ Aa 123"
        "thai" in subsets -> "เพลงเพราะ ♪ Aa 123"
        else -> "The quick brown fox jumps over the lazy dog"
    }
}

/**
 * Live Google Fonts catalog: https://fonts.google.com/metadata/fonts
 * (~2.7 MB JSON, 1900+ families, no API key). Cached in app storage,
 * parsed with a streaming JsonReader off the main thread so only
 * family/category/popularity/subsets are kept in memory.
 */
object GoogleFontCatalog {
    @Volatile var lastError: String = ""
        private set
    fun cacheFile(ctx: android.content.Context): File =
        File(File(ctx.filesDir, "google_fonts").apply { mkdirs() }, "catalog.json")

    fun parse(file: File): List<GFontFamily> {
        val out = ArrayList<GFontFamily>(2000)
        JsonReader(InputStreamReader(file.inputStream(), "UTF-8")).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "familyMetadataList") {
                    r.beginArray()
                    while (r.hasNext()) parseFamily(r)?.let { out.add(it) }
                    r.endArray()
                } else r.skipValue()
            }
            r.endObject()
        }
        return out.distinctBy { it.family.lowercase() }
    }

    private fun parseFamily(r: JsonReader): GFontFamily? {
        var family = ""; var category = ""; var popularity = Int.MAX_VALUE
        var subsets: List<String> = emptyList()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "family" -> family = if (r.peek() == JsonToken.STRING) r.nextString() else { r.skipValue(); "" }
                "category" -> category = if (r.peek() == JsonToken.STRING) r.nextString() else { r.skipValue(); "" }
                "popularity" -> popularity = if (r.peek() == JsonToken.NUMBER) r.nextInt() else { r.skipValue(); Int.MAX_VALUE }
                "subsets" -> {
                    val list = mutableListOf<String>()
                    if (r.peek() == JsonToken.BEGIN_ARRAY) {
                        r.beginArray()
                        while (r.hasNext()) {
                            if (r.peek() == JsonToken.STRING) list.add(r.nextString())
                            else r.skipValue()
                        }
                        r.endArray()
                    } else r.skipValue()
                    subsets = list
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return if (family.isBlank()) null
            else GFontFamily(family, category.ifBlank { "Sans Serif" }, popularity, subsets)
    }

    fun loadCached(ctx: android.content.Context): List<GFontFamily>? = try {
        val f = cacheFile(ctx)
        if (f.exists() && f.length() > 100_000) parse(f) else null
    } catch (e: Exception) { null }

    /** Downloads fresh catalog to cache and parses it. Blocking, off main thread. */
    fun fetch(ctx: android.content.Context): List<GFontFamily>? {
        val dest = cacheFile(ctx)
        val tmp = File(dest.parentFile, "catalog.json.tmp")
        val uas = listOf("Mozilla/5.0 (X11; Linux x86_64)",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
            "Dalvik/2.1.0 (Linux; U; Android 14)")
        var last = ""
        for (ua in uas) {
            try {
                val conn = URL("https://fonts.google.com/metadata/fonts")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", ua)
                conn.setRequestProperty("Accept", "application/json,*/*")
                val code = conn.responseCode
                if (code !in 200..299) { last = L.catalogHttp(code); continue }
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (tmp.length() < 100_000) {
                    last = L.catalogTooSmall(tmp.length())
                    tmp.delete(); continue
                }
                val parsed = parse(tmp)
                if (parsed.isEmpty()) { last = L.catalogEmpty; tmp.delete(); continue }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                lastError = ""
                return parsed
            } catch (t: Throwable) {
                last = L.catalogError("${t.javaClass.simpleName}: ${t.message}")
                try { tmp.delete() } catch (_: Exception) {}
            }
        }
        lastError = last.ifBlank { L.catalogFailedGeneric }
        return null
    }
}

/**
 * Dedicated Google Fonts page (v1.5): live catalog, search, category chips,
 * sort, and a viewer list where each row's preview lyric is rendered in that
 * font. Preview subset TTFs are lazy-downloaded only for visible rows
 * (max 4 concurrent, off-screen requests dropped, disk cache capped).
 * Tap = download full font and apply immediately to overlay + AOD.
 */
class FontBrowserActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var statusTv: TextView
    private lateinit var headerPreviewTv: TextView
    private lateinit var headerFamilyTv: TextView
    private lateinit var listView: AbsListView
    private lateinit var adapter: FontAdapter

    private var all: List<GFontFamily> = emptyList()
    private var filtered: List<GFontFamily> = emptyList()
    private var query = ""
    private var category = L.all
    private var sortByName = false
    private var downloadingFamily = ""
    private var destroyed = false
    @Volatile private var flinging = false

    private val handler = Handler(Looper.getMainLooper())
    private val previewExecutor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "font-preview").apply { isDaemon = true }
    } as ThreadPoolExecutor
    private val inFlight = ConcurrentHashMap<String, Future<*>>()
    private val failedUntil = ConcurrentHashMap<String, Long>()
    @Volatile private var visibleFamilies: Set<String> = emptySet()
    private val typefaceCache = object : LinkedHashMap<String, Typeface>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Typeface>) = size > 90
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val bg = Ui.BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            // Centered max-width column on tablet/TV, phone unchanged.
            val maxW = Responsive.contentMaxWidthDp(this@FontBrowserActivity)
            val sidePad = if (maxW == Int.MAX_VALUE) dp(16) else
                maxOf(dp(16), (resources.displayMetrics.widthPixels -
                    dp(minOf(maxW,
                        Responsive.widthDp(this@FontBrowserActivity)))) / 2)
            setPadding(sidePad, dp(12), sidePad, dp(8))
        }
        fun tv(text: String, size: Float, color: Int) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            setPadding(0, dp(4), 0, dp(4))
        }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        titleRow.addView(Button(this).apply {
            text = "‹"; textSize = 26f; isAllCaps = false
            setTextColor(Ui.ACCENT_TEXT); background = null
            setOnClickListener { finish() }
        })
        titleRow.addView(tv("Google Fonts", 26f, Ui.TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
        })
        titleRow.addView(Button(this).apply {
            text = L.refresh; isAllCaps = false; setTextColor(Ui.TEXT)
            background = Ui.rounded(this@FontBrowserActivity, Ui.CARD2, 12)
            setOnClickListener { loadCatalog(force = true) }
        })
        root.addView(titleRow)

        // Viewer header: current lyric line in the currently chosen font.
        headerFamilyTv = tv("", 13f, Ui.SECONDARY)
        root.addView(headerFamilyTv)
        headerPreviewTv = tv("", 24f, Ui.TEXT).apply {
            background = Ui.rounded(this@FontBrowserActivity, Ui.CARD, 16)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            maxLines = 2
        }
        root.addView(headerPreviewTv)
        statusTv = tv(L.loadingCatalog, 13f, Ui.SECONDARY)
        root.addView(statusTv)

        val searchEt = EditText(this).apply {
            hint = L.searchFont
            setTextColor(Ui.TEXT); setHintTextColor(Ui.SECONDARY)
            background = Ui.rounded(this@FontBrowserActivity, Ui.CARD, 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setSingleLine(true)
        }
        var searchRunnable: Runnable? = null
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                searchRunnable?.let { handler.removeCallbacks(it) }
                val r = Runnable { query = s?.toString()?.trim().orEmpty(); applyFilter() }
                searchRunnable = r; handler.postDelayed(r, 250)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(searchEt)

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val categories = listOf(L.all, L.popular, "Sans Serif", "Serif",
            "Display", "Handwriting", "Monospace")
        val chipButtons = mutableListOf<Button>()
        fun refreshChips() {
            chipButtons.forEach { b ->
                val selected = b.text.toString() == category
                b.background = Ui.rounded(this, if (selected) Ui.ACCENT else Ui.CARD2, 20)
                b.setTextColor(Ui.TEXT); b.isAllCaps = false
            }
        }
        for (cat in categories) {
            val b = Button(this).apply {
                text = cat; textSize = 13f; isAllCaps = false
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(8); topMargin = dp(8); bottomMargin = dp(4)
                }
                setOnClickListener { category = cat; refreshChips(); applyFilter() }
            }
            chipButtons.add(b); chipRow.addView(b)
        }
        refreshChips()
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        })

        val sortBtn = Button(this).apply {
            text = L.sortPopular; isAllCaps = false; setTextColor(Ui.ACCENT_TEXT)
            background = null; gravity = Gravity.START
            setOnClickListener {
                sortByName = !sortByName
                text = if (sortByName) L.sortName else L.sortPopular
                applyFilter()
            }
        }
        root.addView(sortBtn)

        adapter = FontAdapter()
        val columns = Responsive.fontColumns(this)
        listView = if (columns > 1) GridView(this).apply {
            numColumns = columns
            horizontalSpacing = dp(8); verticalSpacing = dp(8)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
        } else ListView(this).apply {
            divider = null; dividerHeight = dp(8)
        }
        listView.apply {
            adapter = this@FontBrowserActivity.adapter
            setPadding(0, dp(4), 0, dp(8)); clipToPadding = false
            setBackgroundColor(bg)
            // Visible D-pad focus on TV; touch selection unchanged.
            selector = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(0x00000000)
                setStroke(dp(2), Ui.ACCENT_TEXT)
            }
            isFocusable = true
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView?, s: Int) {
                    flinging = s == AbsListView.OnScrollListener.SCROLL_STATE_FLING
                    if (!flinging) this@FontBrowserActivity.adapter.notifyDataSetChanged()
                }
                override fun onScroll(v: AbsListView?, first: Int, count: Int, total: Int) {
                    val from = (first - 4).coerceAtLeast(0)
                    val to = (first + count + 4).coerceAtMost(filtered.size)
                    visibleFamilies = if (from < to)
                        filtered.subList(from, to).map { it.family }.toSet() else emptySet()
                }
            })
            setOnItemClickListener { _, _, pos, _ ->
                filtered.getOrNull(pos)?.let { chooseFont(it) }
            }
        }
        root.addView(listView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refreshHeader()
        loadCatalog(force = false)
    }

    private fun currentFamilyName(): String =
        prefs.fontFamily.removePrefix("Google:").trim()

    private fun refreshHeader() {
        // Preview text is the fox pangram, never the current lyric line
        // (which may be in any language).
        headerPreviewTv.text =
            "The quick brown fox jumps over the lazy dog"
        headerPreviewTv.typeface = FontUtil.bold(prefs)
        headerFamilyTv.text = L.selectedFontHint(prefs.fontFamily)
    }

    private fun catalogDateText(): String {
        val f = GoogleFontCatalog.cacheFile(this)
        if (!f.exists()) return ""
        val d = SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault())
            .format(Date(f.lastModified()))
        return L.catalogDate(d)
    }

    private fun loadCatalog(force: Boolean) {
        statusTv.text = if (force) L.refreshingCatalog else L.loadingCatalog
        thread(name = "font-catalog", isDaemon = true) {
            val cached = if (force) null else GoogleFontCatalog.loadCached(applicationContext)
            if (cached != null && !destroyed) {
                handler.post {
                    if (destroyed) return@post
                    all = cached; applyFilter()
                    statusTv.text = L.fontsCountCache(all.size, catalogDateText())
                }
            }
            val cacheFile = GoogleFontCatalog.cacheFile(applicationContext)
            val stale = !cacheFile.exists() ||
                System.currentTimeMillis() - cacheFile.lastModified() > 24 * 3600 * 1000L
            if (!force && cached != null && !stale) {
                handler.post {
                    if (!destroyed) statusTv.text = L.fontsCount(filtered.size, all.size, catalogDateText())
                }
                return@thread
            }
            val fresh = GoogleFontCatalog.fetch(applicationContext)
            handler.post {
                if (destroyed) return@post
                when {
                    fresh != null -> {
                        all = fresh; applyFilter()
                        statusTv.text = L.fontsCountLive(filtered.size, all.size, catalogDateText())
                    }
                    cached != null -> statusTv.text = L.fontsCountOffline(filtered.size, all.size, catalogDateText())
                    else -> statusTv.text = L.catalogFailed(GoogleFontCatalog.lastError)
                }
            }
        }
    }

    private fun applyFilter() {
        val q = query.lowercase()
        var list = all.filter { f ->
            (category == L.all || f.category == category ||
                (category == L.popular && f.family in FontUtil.GOOGLE_FAMILIES)) &&
                (q.isEmpty() || f.family.lowercase().contains(q))
        }
        list = when {
            category == L.popular && !sortByName ->
                list.sortedBy { FontUtil.GOOGLE_FAMILIES.indexOf(it.family) }
            sortByName -> list.sortedBy { it.family.lowercase() }
            else -> list.sortedWith(compareBy<GFontFamily> { it.popularity }
                .thenBy { it.family.lowercase() })
        }
        filtered = list
        visibleFamilies = filtered.take(16).map { it.family }.toSet()
        adapter.notifyDataSetChanged()
        if (all.isNotEmpty()) statusTv.text = L.fontsCount(filtered.size, all.size, catalogDateText())
    }

    private fun chooseFont(f: GFontFamily) {
        if (downloadingFamily.isNotEmpty()) {
            Toast.makeText(this, L.waitFontDownload, Toast.LENGTH_SHORT).show()
            return
        }
        downloadingFamily = f.family
        adapter.notifyDataSetChanged()
        statusTv.text = L.downloadingFont(f.family)
        val prevFamily = prefs.fontFamily
        val prevPath = prefs.googleFontPath
        val prevBold = prefs.googleFontBoldPath
        thread(name = "font-full", isDaemon = true) {
            val result = try {
                GoogleFonts.downloadFull(applicationContext, f.family) { msg ->
                    handler.post { if (!destroyed) statusTv.text = msg }
                }
            } catch (t: Throwable) {
                AodLog.log(applicationContext,
                    L.logFontFailed(f.family, "${t.javaClass.simpleName} ${t.message}"))
                null
            }
            handler.post {
                downloadingFamily = ""
                if (destroyed) return@post
                try {
                if (result != null && FontUtil.safeTypeface(result.first) != null) {
                    prefs.fontFamily = "Google: ${f.family}"
                    prefs.googleFontPath = result.first.absolutePath
                    prefs.googleFontBoldPath = result.second?.absolutePath ?: ""
                    refreshHeader()
                    statusTv.text = L.fontInstalledSize(f.family, result.first.length() / 1024, result.second != null)
                    Toast.makeText(this, L.fontInstalledName(f.family),
                        Toast.LENGTH_SHORT).show()
                    // Apply immediately to overlay service (AOD polls prefs).
                    try {
                        startService(Intent(this, OverlayService::class.java)
                            .setAction(OverlayService.ACTION_FONT_CHANGED))
                    } catch (t: Throwable) { /* overlay not running */ }
                } else {
                    // Restore previous font, never leave a broken selection.
                    prefs.fontFamily = prevFamily
                    prefs.googleFontPath = prevPath
                    prefs.googleFontBoldPath = prevBold
                    val detail = GoogleFonts.lastError.ifBlank { L.fontDownloadInvalid }
                    AodLog.log(this, L.logFontFailed(f.family, detail))
                    statusTv.text = L.fontDownloadFailed(f.family, detail)
                    Toast.makeText(this, L.fontDownloadFailedShort(f.family),
                        Toast.LENGTH_SHORT).show()
                }
                } catch (t: Throwable) {
                    prefs.fontFamily = prevFamily
                    prefs.googleFontPath = prevPath
                    prefs.googleFontBoldPath = prevBold
                    AodLog.log(this, L.logFontError(f.family, "${t.javaClass.simpleName} ${t.message}"))
                    Toast.makeText(this, L.fontInstallFailed(t.javaClass.simpleName),
                        Toast.LENGTH_LONG).show()
                }
                try { adapter.notifyDataSetChanged() } catch (t: Throwable) {}
            }
        }
    }

    private fun requestPreview(f: GFontFamily, holder: Holder) {
        synchronized(typefaceCache) { typefaceCache[f.family] }?.let {
            if (holder.family == f.family) holder.previewTv.typeface = it
            return
        }
        if (inFlight.containsKey(f.family)) return
        if ((failedUntil[f.family] ?: 0L) > System.currentTimeMillis()) return
        val future = previewExecutor.submit {
            try {
                // Drop queued work for rows scrolled far away; rebinding re-requests.
                if (f.family !in visibleFamilies && f.family != downloadingFamily) return@submit
                val file = GoogleFonts.downloadPreview(
                    applicationContext, f.family, f.previewText())
                if (file == null) {
                    failedUntil[f.family] = System.currentTimeMillis() + 60_000
                    return@submit
                }
                val tf = FontUtil.safeTypeface(file) ?: run {
                    failedUntil[f.family] = System.currentTimeMillis() + 60_000
                    return@submit
                }
                synchronized(typefaceCache) { typefaceCache[f.family] = tf }
                handler.post {
                    if (!destroyed && holder.family == f.family)
                        holder.previewTv.typeface = tf
                }
            } catch (t: Throwable) {
                failedUntil[f.family] = System.currentTimeMillis() + 60_000
            } finally {
                inFlight.remove(f.family)
            }
        }
        inFlight[f.family] = future
    }

    private class Holder(val root: LinearLayout, val nameTv: TextView,
                         val previewTv: TextView, val metaTv: TextView,
                         val stateTv: TextView) {
        var family: String = ""
    }

    private inner class FontAdapter : BaseAdapter() {
        override fun getCount() = filtered.size
        override fun getItem(pos: Int) = filtered[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
            val holder: Holder
            if (convertView == null) {
                val nameTv = TextView(this@FontBrowserActivity).apply {
                    textSize = 13f; setTextColor(Ui.SECONDARY)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val stateTv = TextView(this@FontBrowserActivity).apply {
                    textSize = 13f; setTextColor(Ui.ACCENT_TEXT)
                }
                val topRow = LinearLayout(this@FontBrowserActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(nameTv); addView(stateTv)
                }
                val previewTv = TextView(this@FontBrowserActivity).apply {
                    textSize = 23f; setTextColor(Ui.TEXT)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, dp(2))
                }
                val metaTv = TextView(this@FontBrowserActivity).apply {
                    textSize = 11f; setTextColor(Ui.SECONDARY)
                }
                val root = LinearLayout(this@FontBrowserActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    addView(topRow); addView(previewTv); addView(metaTv)
                }
                holder = Holder(root, nameTv, previewTv, metaTv, stateTv)
                root.tag = holder
            } else {
                holder = convertView.tag as Holder
            }
            val f = filtered[pos]
            holder.family = f.family
            visibleFamilies = visibleFamilies + f.family
            val selected = prefs.fontFamily == "Google: ${f.family}"
            holder.root.background = Ui.rounded(this@FontBrowserActivity, 
                if (selected) Ui.CARD2 else Ui.CARD, 14)
            holder.nameTv.text = f.family
            holder.metaTv.text = L.subsetsMeta(f.category, f.subsets.size, f.subsets.take(4).joinToString(", "))
            holder.stateTv.text = when {
                downloadingFamily == f.family -> L.downloading
                selected -> "✓ " + L.selected
                FontUtil.googleFile(this@FontBrowserActivity, f.family)
                    .let { it.exists() && it.length() > 1000 } -> L.downloaded
                else -> "⬇"
            }
            // Reset first so recycled rows never show the previous font.
            holder.previewTv.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            holder.previewTv.text = f.previewText()
            val cached = synchronized(typefaceCache) { typefaceCache[f.family] }
            if (cached != null) holder.previewTv.typeface = cached
            else if (!flinging) requestPreview(f, holder)
            return holder.root
        }
    }

    override fun onResume() {
        super.onResume()
        AmbientVisibility.ownAppResumed()
        refreshHeader()
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
    }

    override fun onPause() {
        AmbientVisibility.ownAppPaused()
        super.onPause()
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        previewExecutor.shutdownNow()
        super.onDestroy()
    }
}
