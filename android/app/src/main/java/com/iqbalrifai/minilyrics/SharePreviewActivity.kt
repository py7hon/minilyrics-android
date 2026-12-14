package com.iqbalrifai.minilyrics

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Share-card page: live preview on top, theme chips, then every lyric
 * line of the song as tappable rows (up to [ShareCard.MAX_LINES]
 * selected), transliteration toggle when available, and the share
 * button. Works from a frozen [ShareCard.Snapshot] so the choices do
 * not shift while the song keeps playing.
 */
class SharePreviewActivity : Activity() {
    private lateinit var snap: ShareCard.Snapshot
    private var selected: Set<Int> = emptySet()
    private var themeName = "album"
    private var showTranslit = true
    private lateinit var preview: ImageView
    private var previewBmp: Bitmap? = null
    private val themeChips = mutableListOf<Pair<String, Button>>()
    private val lineRows = mutableListOf<Pair<Int, TextView>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val snapshot = ShareCard.pendingSnapshot
        if (snapshot == null) { finish(); return }
        snap = snapshot
        selected = snap.defaultSelected
        showTranslit = Prefs(this).showTranslit

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(Ui.dp(this@SharePreviewActivity, 16),
                Ui.dp(this@SharePreviewActivity, 16),
                Ui.dp(this@SharePreviewActivity, 16),
                Ui.dp(this@SharePreviewActivity, 24))
        }

        // Header: back + title.
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@SharePreviewActivity).apply {
                text = "‹"; textSize = 30f; setTextColor(Ui.TEXT)
                setPadding(0, 0, Ui.dp(this@SharePreviewActivity, 14), 0)
                isClickable = true
                setOnClickListener { finish() }
            })
            addView(TextView(this@SharePreviewActivity).apply {
                text = L.sharePageTitle; textSize = 22f
                setTextColor(Ui.TEXT)
                typeface = android.graphics.Typeface.create(
                    "sans-serif", android.graphics.Typeface.BOLD)
            })
        })

        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.rounded(this@SharePreviewActivity, Ui.CARD, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(this@SharePreviewActivity, 14)
            }
        }
        col.addView(preview)

        // Theme chips, applied to the preview immediately.
        col.addView(Ui.sectionTitle(this, L.shareThemeLabel))
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        for (theme in ShareCard.THEMES) {
            val chip = Button(this).apply {
                text = L.shareThemeName(theme); textSize = 15f
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = Ui.dp(this@SharePreviewActivity, 8)
                }
                setOnClickListener {
                    themeName = theme
                    refreshChips(); refreshPreview()
                }
            }
            themeChips += theme to chip
            chipRow.addView(chip)
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        // Every lyric line, tap to select/deselect.
        col.addView(Ui.sectionTitle(this, L.sharePickLyrics))
        col.addView(Ui.note(this, L.sharePickNote))
        val linesCard = Ui.card(this)
        snap.lines.forEachIndexed { index, text ->
            val row = TextView(this).apply {
                this.text = text; textSize = 16f
                setPadding(Ui.dp(this@SharePreviewActivity, 12),
                    Ui.dp(this@SharePreviewActivity, 12),
                    Ui.dp(this@SharePreviewActivity, 12),
                    Ui.dp(this@SharePreviewActivity, 12))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(this@SharePreviewActivity, 4)
                    bottomMargin = Ui.dp(this@SharePreviewActivity, 4)
                }
                setOnClickListener {
                    val next = ShareCard.toggleSelection(selected, index)
                    if (next == null) {
                        Toast.makeText(this@SharePreviewActivity,
                            L.sharePickNote, Toast.LENGTH_SHORT).show()
                    } else {
                        selected = next
                        refreshRows(); refreshPreview()
                    }
                }
            }
            lineRows += index to row
            linesCard.addView(row)
        }
        col.addView(linesCard)

        if (snap.translit.isNotEmpty()) {
            col.addView(Switch(this).apply {
                text = L.shareTranslit; textSize = 16f
                setTextColor(Ui.TEXT)
                minimumHeight = Ui.dp(this@SharePreviewActivity, 52)
                isChecked = showTranslit
                setOnCheckedChangeListener { _, v ->
                    showTranslit = v; refreshPreview()
                }
            })
        }

        col.addView(Ui.primaryButton(this, L.shareNow) {
            val bmp = ShareCard.render(this, snap, selected.sorted(),
                themeName, showTranslit)
            ShareCard.shareBitmap(this, bmp, snap,
                selected.sorted().map { snap.lines[it] })
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(col)
        })
        refreshChips(); refreshRows(); refreshPreview()
        // Start scrolled to the currently singing line in the list.
        val current = snap.defaultSelected.firstOrNull()
        if (current != null && current > 2) {
            lineRows.getOrNull(current)?.second?.post {
                val scroll = col.parent as? ScrollView
                scroll?.smoothScrollTo(0, preview.height / 2)
            }
        }
    }

    private fun refreshChips() {
        for ((theme, chip) in themeChips) {
            val active = theme == themeName
            chip.background = Ui.rounded(this,
                if (active) Ui.ACCENT else Ui.CARD2, 14)
            chip.setTextColor(if (active) Color.WHITE else Ui.TEXT)
        }
    }

    private fun refreshRows() {
        for ((index, row) in lineRows) {
            val active = index in selected
            row.background = Ui.rounded(this,
                if (active) Ui.ACCENT else Ui.CARD2, 12)
            row.setTextColor(if (active) Color.WHITE else Ui.SECONDARY)
        }
    }

    private fun refreshPreview() {
        val bmp = ShareCard.render(this, snap, selected.sorted(),
            themeName, showTranslit)
        val old = previewBmp
        previewBmp = bmp
        preview.setImageBitmap(bmp)
        old?.recycle()
    }

    override fun onDestroy() {
        previewBmp?.recycle()
        previewBmp = null
        super.onDestroy()
    }
}
