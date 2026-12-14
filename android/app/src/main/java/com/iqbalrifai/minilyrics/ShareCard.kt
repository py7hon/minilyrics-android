package com.iqbalrifai.minilyrics

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.widget.Toast
import java.io.File

/**
 * Share lyric card, Apple Music / Spotify style. Tapping share opens
 * its own page ([SharePreviewActivity]) with a live preview: pick any
 * lines from the whole song, pick a theme, then share the rendered
 * 1080x1350 (4:5) PNG through the system share sheet.
 */
object ShareCard {
    private const val W = 1080
    private const val H = 1350
    private const val PAD = 72f
    const val MAX_LINES = 6
    val THEMES = listOf("album", "dark", "light", "purple", "code")

    data class CardLines(val prev: String, val main: String, val next: String)

    /** Frozen song state for the preview page; the song keeps playing
     *  underneath without changing what the user is picking from. */
    data class Snapshot(
        val title: String, val artist: String, val coverPath: String,
        val lines: List<String>, val defaultSelected: Set<Int>,
        val translit: String, val translitIndex: Int)

    /** Handed to [SharePreviewActivity] (too big for intent extras). */
    @Volatile var pendingSnapshot: Snapshot? = null

    /**
     * Which lines go on the card when only prev/current/next are
     * known. During an instrumental gap the current line can be
     * blank; the next line becomes the main one instead of sharing
     * an empty card.
     */
    fun pickLines(prev: String, current: String, next: String): CardLines? {
        val p = prev.trim(); val c = current.trim(); val n = next.trim()
        return when {
            c.isNotEmpty() -> CardLines(p, c, n)
            n.isNotEmpty() -> CardLines(p, n, "")
            p.isNotEmpty() -> CardLines("", p, "")
            else -> null
        }
    }

    /**
     * Toggle one line in the selection. Returns null when the tap
     * would leave the card empty or exceed [MAX_LINES].
     */
    fun toggleSelection(selected: Set<Int>, index: Int): Set<Int>? {
        val next = if (index in selected) selected - index
            else selected + index
        return if (next.isEmpty() || next.size > MAX_LINES) null else next
    }

    fun snapshot(ctx: Context): Snapshot? {
        LyricsState.restore(ctx)
        val title = LyricsState.songTitle.ifBlank { OverlayService.nowTitle }
        val artist = LyricsState.songArtist.ifBlank { OverlayService.nowArtist }
        if (title.isBlank()) return null
        val shared = OverlayService.sharedLines
            .filter { !it.isBg && it.text.isNotBlank() }
        if (shared.isNotEmpty()) {
            val pos = if (OverlayService.sharedPlaying)
                OverlayService.sharedAnchorPosMs +
                    ((SystemClock.elapsedRealtime() -
                        OverlayService.sharedAnchorElapsed) *
                        OverlayService.sharedAnchorSpeed).toLong()
            else OverlayService.sharedAnchorPosMs
            var current = shared.indexOfLast { pos >= it.startMs }
            if (current < 0) current = 0
            return Snapshot(title, artist, LyricsState.coverPath,
                shared.map { it.text }, setOf(current),
                LyricsState.translitLine.trim(), current)
        }
        // Overlay not running: only prev/current/next were persisted.
        val lines = pickLines(LyricsState.prevLine,
            LyricsState.currentLine, LyricsState.nextLine) ?: return null
        val texts = listOf(lines.prev, lines.main, lines.next)
            .filter { it.isNotEmpty() }
        val mainIdx = texts.indexOf(lines.main).coerceAtLeast(0)
        return Snapshot(title, artist, LyricsState.coverPath, texts,
            setOf(mainIdx), LyricsState.translitLine.trim(), mainIdx)
    }

    /** Open the share-card page with a fresh snapshot. */
    fun openPreview(ctx: Context): Boolean {
        val snap = snapshot(ctx)
        if (snap == null) {
            Toast.makeText(ctx, L.shareNoLyric, Toast.LENGTH_SHORT).show()
            return false
        }
        pendingSnapshot = snap
        ctx.startActivity(Intent(ctx, SharePreviewActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /** Save the rendered card and open the system share sheet. */
    fun shareBitmap(ctx: Context, bmp: Bitmap, snap: Snapshot,
                    selectedTexts: List<String>): Boolean {
        return try {
            val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
            // Keep only the newest card; old shares are throwaway.
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "lyric-card-${System.currentTimeMillis()}.png")
            file.outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            val uri = Uri.Builder().scheme("content")
                .authority(ctx.packageName + ".sharefiles")
                .appendPath(file.name).build()
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT,
                    "${snap.title} — ${snap.artist}\n" +
                        selectedTexts.joinToString("\n"))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, L.shareCard).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
            true
        } catch (e: Exception) {
            AodLog.log(ctx, "share card failed: ${e.javaClass.simpleName}")
            Toast.makeText(ctx, L.shareFailed, Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun render(ctx: Context, snap: Snapshot, selected: List<Int>,
               themeName: String, showTranslit: Boolean): Bitmap {
        val prefs = Prefs(ctx)
        val theme = Themes.preset(prefs.themeName, prefs)
        val code = themeName == "code"
        val light = themeName == "light"
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cover = snap.coverPath.takeIf { it.isNotBlank() }
            ?.let { BitmapFactory.decodeFile(it) }

        // Background per theme.
        when (themeName) {
            "album" -> if (cover != null) {
                val tiny = centerCrop(cover, 135, 169)
                canvas.drawBitmap(tiny, null, Rect(0, 0, W, H),
                    Paint(Paint.FILTER_BITMAP_FLAG))
                val dim = Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, H.toFloat(),
                        Color.argb(110, 0, 0, 0), Color.argb(205, 0, 0, 0),
                        Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), dim)
            } else gradient(canvas, theme.card, Color.BLACK)
            "light" -> gradient(canvas, Color.WHITE, 0xFFE8E8ED.toInt())
            "purple" -> {
                val bg = Paint().apply {
                    shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(),
                        0xFF3B0764.toInt(), 0xFFDB2777.toInt(),
                        Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
            }
            "code" -> {
                canvas.drawColor(0xFF1E1E1E.toInt())
                // Editor window dots.
                val dot = Paint(Paint.ANTI_ALIAS_FLAG)
                listOf(0xFFFF5F57.toInt(), 0xFFFEBC2E.toInt(),
                    0xFF28C840.toInt()).forEachIndexed { i, c ->
                    dot.color = c
                    canvas.drawCircle(W - PAD - (2 - i) * 44f, PAD - 18f,
                        13f, dot)
                }
            }
            else -> gradient(canvas, 0xFF1C1C1E.toInt(), Color.BLACK)
        }

        val regular = if (code) Typeface.create("monospace", Typeface.NORMAL)
            else FontUtil.typeface(prefs)
        val bold = if (code) Typeface.create("monospace", Typeface.BOLD)
            else FontUtil.bold(prefs)
        val mainColor = if (light) Color.BLACK else Color.WHITE
        val sideColor = if (light) Color.argb(160, 0, 0, 0)
            else Color.argb(205, 255, 255, 255)

        // Header: cover thumbnail + title/artist.
        val thumb = 128f
        val thumbRect = RectF(PAD, PAD, PAD + thumb, PAD + thumb)
        val clip = android.graphics.Path().apply {
            addRoundRect(thumbRect, 24f, 24f, android.graphics.Path.Direction.CW)
        }
        canvas.save(); canvas.clipPath(clip)
        if (cover != null && !code) {
            canvas.drawBitmap(centerCrop(cover, 256, 256), null, thumbRect,
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        } else {
            canvas.drawRect(thumbRect, Paint().apply {
                color = if (code) 0xFF252526.toInt() else theme.karaoke
            })
            val note = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (code) CodeSyntax.STRING else Color.WHITE
                textSize = 72f; typeface = bold
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(if (code) "</>" else "♪", thumbRect.centerX(),
                thumbRect.centerY() + 26f, note)
        }
        canvas.restore()

        val headerX = PAD + thumb + 36f
        val headerW = (W - headerX - PAD).toInt()
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (code) CodeSyntax.FUNCTION else mainColor
            textSize = 46f; typeface = bold
        }
        val titleLayout = layout(snap.title, titlePaint, headerW, maxLines = 2)
        canvas.save(); canvas.translate(headerX, PAD + 6f)
        titleLayout.draw(canvas); canvas.restore()
        if (snap.artist.isNotBlank()) {
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (code) CodeSyntax.COMMENT else sideColor
                textSize = 38f; typeface = regular
            }
            val artistLayout = layout(snap.artist, artistPaint, headerW,
                maxLines = 1)
            canvas.save()
            canvas.translate(headerX, PAD + 6f + titleLayout.height + 8f)
            artistLayout.draw(canvas); canvas.restore()
        }

        // Selected lyric lines, left aligned, auto-shrunk to fit.
        val textW = (W - PAD * 2).toInt()
        val texts = selected.sorted().map { snap.lines[it] }
        var size = if (texts.size == 1) 78f else 64f
        var layouts: List<StaticLayout>
        while (true) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = mainColor; textSize = size; typeface = bold
            }
            layouts = texts.map {
                layout(if (code) syntaxSpans(it) else it, p, textW)
            }
            val total = layouts.sumOf { it.height } +
                (layouts.size - 1) * 30
            if (total <= 660 || size <= 36f) break
            size -= 6f
        }
        val translitLayout = snap.translit.takeIf {
            showTranslit && it.isNotEmpty() &&
                selected == listOf(snap.translitIndex)
        }?.let {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (code) CodeSyntax.COMMENT else sideColor
                textSize = 40f
                typeface = Typeface.create(regular, Typeface.ITALIC)
            }
            layout(it, p, textW)
        }
        var blockH = layouts.sumOf { it.height }.toFloat() +
            (layouts.size - 1) * 30f
        if (translitLayout != null) blockH += translitLayout.height + 20f
        var y = maxOf(380f, (H - blockH) / 2f + 40f)
        for (l in layouts) {
            canvas.save(); canvas.translate(PAD, y); l.draw(canvas)
            canvas.restore(); y += l.height + 30f
        }
        if (translitLayout != null) {
            canvas.save(); canvas.translate(PAD, y - 10f)
            translitLayout.draw(canvas); canvas.restore()
        }

        // Footer mark.
        if (code) {
            val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = CodeSyntax.COMMENT; textSize = 38f; typeface = regular
            }
            canvas.drawText("// Minilyrics", PAD, H - 56f, mark)
        } else {
            val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.karaoke
            }
            canvas.drawRoundRect(RectF(PAD, H - 118f, PAD + 54f, H - 106f),
                6f, 6f, accent)
            val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = mainColor; textSize = 38f; typeface = bold
            }
            canvas.drawText("Minilyrics", PAD, H - 56f, mark)
        }
        return bmp
    }

    /** JS syntax colours per word, for the code theme. */
    private fun syntaxSpans(text: String): SpannableString {
        val span = SpannableString(text)
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            val start = i
            while (i < text.length && !text[i].isWhitespace()) i++
            if (start < i) span.setSpan(
                ForegroundColorSpan(CodeSyntax.colorFor(
                    text.substring(start, i))),
                start, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return span
    }

    private fun gradient(canvas: Canvas, from: Int, to: Int) {
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), from, to,
                Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
    }

    private fun layout(text: CharSequence, paint: TextPaint, width: Int,
                       maxLines: Int = Int.MAX_VALUE): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.12f)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    /** Center-crop scale of [src] to exactly [tw]x[th]. */
    private fun centerCrop(src: Bitmap, tw: Int, th: Int): Bitmap {
        val scale = maxOf(tw.toFloat() / src.width, th.toFloat() / src.height)
        val sw = (src.width * scale).toInt().coerceAtLeast(tw)
        val sh = (src.height * scale).toInt().coerceAtLeast(th)
        val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
        return Bitmap.createBitmap(scaled, (sw - tw) / 2, (sh - th) / 2, tw, th)
    }
}

/**
 * Serves share-card PNGs from cacheDir/shared to the share sheet.
 * Hand-rolled because the app has no AndroidX FileProvider.
 */
class ShareFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val name = uri.lastPathSegment ?: return null
        // Single file name only; never let a URI walk out of the folder.
        if (name.contains('/') || name.contains('\\') || name.contains(".."))
            return null
        val file = File(File(context!!.cacheDir, "shared"), name)
        if (!file.exists()) return null
        return ParcelFileDescriptor.open(file,
            ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "image/png"
    override fun query(uri: Uri, projection: Array<out String>?,
                       selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0
}
