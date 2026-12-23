package com.iqbalrifai.minilyrics

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Settings navigation: home list of grouped rows, each section opens its
 * own page. Test tools (manual test, AOD test, provider order, diagnostics
 * log) live on the Debug page under Advanced options.
 */
class MainActivity : Activity() {
    private enum class Page { HOME, PERMISSIONS, OVERLAY, LYRICS, APPEARANCE,
        FONT, AOD, ADVANCED, DEBUG, ABOUT, CUSTOM_EFFECT, RHYTHM }

    private lateinit var prefs: Prefs
    private var page = Page.HOME
    private var statusTv: TextView? = null
    private var diagTv: TextView? = null
    private var previewTv: TextView? = null
    private var fontCurrentTv: TextView? = null
    private var updateStatusTv: TextView? = null
    private var updateCheckRunning = false
    private var logCategory = "All"
    private var copyLogBtn: Button? = null
    private val logChipBtns = mutableMapOf<String, Button>()
    private var aboutTapCount = 0
    private val providerStatusViews =
        mutableMapOf<String, Pair<TextView, ProgressBar>>()
    private var providerRefreshHandler: android.os.Handler? = null
    private var providerRefreshTick: Runnable? = null
    private val effectPreviews = mutableListOf<LyricsView>()
    private val effectRows =
        mutableListOf<Triple<String, LinearLayout, TextView>>()
    private var previewPosted = false
    private var previewStartElapsed = 0L
    private val previewRect = android.graphics.Rect()
    // One vsync loop animates only the effect previews currently visible
    // in the scroll view; stopped when leaving the page or pausing.
    private val previewCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            previewPosted = false
            if (page != Page.LYRICS) return
            val pos = (SystemClock.elapsedRealtime() - previewStartElapsed) % 2800L
            for (pv in effectPreviews) {
                if (pv.isShown && pv.getGlobalVisibleRect(previewRect)) {
                    pv.positionMs = pos
                    pv.invalidate()
                }
            }
            postEffectPreviewFrame()
        }
    }
    private fun postEffectPreviewFrame() {
        if (!previewPosted) {
            previewPosted = true
            Choreographer.getInstance().postFrameCallback(previewCallback)
        }
    }
    private fun startEffectPreviews() {
        if (effectPreviews.isEmpty()) return
        previewStartElapsed = SystemClock.elapsedRealtime()
        postEffectPreviewFrame()
    }
    private fun stopEffectPreviews() {
        if (previewPosted) {
            Choreographer.getInstance().removeFrameCallback(previewCallback)
            previewPosted = false
        }
    }
    private var editorExisting: CustomEffect? = null
    private var editorHandler: android.os.Handler? = null
    private var editorTick: Runnable? = null
    private var manualTitle = "Blinding Lights"
    private var manualArtist = "The Weeknd"

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }
        showPage(Page.HOME)
        maybeAutoCheckForUpdate()
    }

    /** Silent daily check for a newer GitHub Release (About toggle). */
    private fun maybeAutoCheckForUpdate() {
        if (!prefs.autoUpdateCheck) return
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheckMs < 24L * 60 * 60 * 1000) return
        prefs.lastUpdateCheckMs = now
        checkForUpdate(silent = true)
    }

    /** Check GitHub Releases; [silent] only shows something when an update exists. */
    private fun checkForUpdate(silent: Boolean) {
        if (updateCheckRunning) return
        updateCheckRunning = true
        if (!silent) updateStatusTv?.text = L.checkingUpdate
        Thread {
            val result = Updater.checkForUpdate(this)
            runOnUiThread {
                updateCheckRunning = false
                when (result) {
                    is Updater.CheckResult.Available -> showUpdateDialog(result.release)
                    Updater.CheckResult.UpToDate -> if (!silent) {
                        updateStatusTv?.text = L.upToDate
                        Toast.makeText(this, L.upToDate, Toast.LENGTH_SHORT).show()
                    }
                    Updater.CheckResult.Failed -> if (!silent) {
                        updateStatusTv?.text = L.updateCheckFailed
                        Toast.makeText(this, L.updateCheckFailed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    private fun showUpdateDialog(release: Updater.Release) {
        AlertDialog.Builder(this)
            .setTitle(L.updateTitle)
            .setMessage(L.updateAvailable(release.version, formatMb(release.apkSizeBytes)))
            .setPositiveButton(L.updateDownloadInstall) { _, _ -> downloadAndInstall(release) }
            .setNegativeButton(L.updateLater, null)
            .show()
    }

    private fun downloadAndInstall(release: Updater.Release) {
        updateStatusTv?.text = L.downloadingUpdate
        Thread {
            val apk = Updater.downloadApk(this, release.apkUrl) { done, total ->
                runOnUiThread {
                    updateStatusTv?.text = if (total > 0)
                        "${L.downloadingUpdate} ${(done * 100 / total)}%"
                    else L.downloadingUpdate
                }
            }
            runOnUiThread {
                if (apk == null) {
                    updateStatusTv?.text = L.updateDownloadFailed
                    Toast.makeText(this, L.updateDownloadFailed, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                when (Updater.installApk(this, apk)) {
                    Updater.InstallStart.OK -> {
                        updateStatusTv?.text = L.updateInstalling
                        Toast.makeText(this, L.updateInstalling, Toast.LENGTH_LONG).show()
                    }
                    Updater.InstallStart.NEEDS_PERMISSION -> {
                        updateStatusTv?.text = L.updateNeedInstallPerm
                        Toast.makeText(this, L.updateNeedInstallPerm, Toast.LENGTH_LONG).show()
                        Updater.openInstallSettings(this)
                    }
                    Updater.InstallStart.FAILED -> {
                        updateStatusTv?.text = L.updateDownloadFailed
                        Toast.makeText(this, L.updateDownloadFailed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    private fun formatMb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)

    override fun onConfigurationChanged(
        newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Re-evaluate phone/tablet/TV breakpoints on rotation/resize.
        // The editor keeps its state instead of rebuilding mid-edit.
        if (page != Page.CUSTOM_EFFECT) showPage(page)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (page) {
            Page.HOME -> super.onBackPressed()
            Page.DEBUG -> showPage(Page.ADVANCED)
            Page.CUSTOM_EFFECT -> showPage(Page.APPEARANCE)
            Page.RHYTHM -> showPage(Page.ABOUT)
            else -> showPage(Page.HOME)
        }
    }

    private fun showPage(p: Page) {
        stopEffectPreviews()
        providerRefreshTick?.let { providerRefreshHandler?.removeCallbacks(it) }
        providerRefreshHandler = null; providerRefreshTick = null
        providerStatusViews.clear()
        editorTick?.let { editorHandler?.removeCallbacks(it) }
        editorHandler = null; editorTick = null
        if (p != Page.CUSTOM_EFFECT) pendingTemplateEt = null
        page = p
        statusTv = null; diagTv = null; previewTv = null; updateStatusTv = null
        fontCurrentTv = null
        effectPreviews.clear(); effectRows.clear()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(36))
            setBackgroundColor(Ui.BG)
        }
        if (p == Page.CUSTOM_EFFECT) {
            setContentView(buildCustomEffectEditor())
            return
        }
        if (p == Page.RHYTHM) {
            setContentView(RhythmGameView(this))
            return
        }
        when (p) {
            Page.HOME -> buildHome(col)
            Page.PERMISSIONS -> { pageHeader(col, L.permissions); buildPermissions(col) }
            Page.OVERLAY -> { pageHeader(col, L.overlay); buildOverlay(col) }
            Page.LYRICS -> { pageHeader(col, L.lyrics); buildLyrics(col) }
            Page.APPEARANCE -> { pageHeader(col, L.appearance); buildAppearance(col) }
            Page.FONT -> { pageHeader(col, L.font); buildFont(col) }
            Page.AOD -> { pageHeader(col, if (Responsive.isCar(this)) L.carFullscreen else L.aod); buildAod(col) }
            Page.ADVANCED -> { pageHeader(col, L.options); buildAdvanced(col) }
            Page.DEBUG -> { pageHeader(col, L.debug); buildDebug(col) }
            Page.ABOUT -> { pageHeader(col, L.about); buildAbout(col) }
            Page.CUSTOM_EFFECT, Page.RHYTHM -> Unit
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            // Tablet/TV: centered max-width column instead of stretched
            // full-width cards. Phone keeps the single full-width column.
            val maxW = Responsive.contentMaxWidthDp(this@MainActivity)
            if (maxW == Int.MAX_VALUE) addView(col) else {
                col.layoutParams = LinearLayout.LayoutParams(
                    dp(minOf(maxW, Responsive.widthDp(this@MainActivity))),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(col)
                })
            }
        })
        if (p == Page.DEBUG) refreshDiagnostics()
        if (p == Page.HOME) refreshStatus()
        if (p == Page.LYRICS) startEffectPreviews()
    }

    private fun pageHeader(col: LinearLayout, title: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(Ui.ACCENT_TEXT)
            setPadding(0, 0, dp(14), 0)
            isClickable = true; isFocusable = true
            setOnClickListener { onBackPressed() }
        })
        row.addView(TextView(this).apply {
            text = title; textSize = 28f; setTextColor(Ui.TEXT)
            typeface = android.graphics.Typeface.create(
                "sans-serif", android.graphics.Typeface.BOLD)
        })
        col.addView(row)
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 16f; setTextColor(Ui.TEXT)
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun switchRow(text: String, checked: Boolean,
                          onChange: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            this.text = text; isChecked = checked; textSize = 16f
            setTextColor(Ui.TEXT); minimumHeight = dp(52)
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    private fun spinner(items: List<String>, selected: Int,
                        onPick: (Int) -> Unit): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity,
            android.R.layout.simple_spinner_dropdown_item, items)
        background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        setSelection(selected.coerceAtLeast(0))
        onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?,
                                        pos: Int, id: Long) {
                (v as? TextView)?.setTextColor(Ui.TEXT)
                onPick(pos)
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
    }

    private fun buildHome(col: LinearLayout) {
        val title = TextView(this).apply {
            text = L.appName
            textSize = if (Responsive.isWide(this@MainActivity)) 44f else 34f
            setTextColor(Ui.TEXT)
            typeface = android.graphics.Typeface.create(
                "sans-serif", android.graphics.Typeface.BOLD)
        }
        val tagline = Ui.note(this, L.tagline)
        statusTv = TextView(this).apply {
            textSize = 14f; setTextColor(Ui.ACCENT_TEXT)
            setPadding(dp(4), dp(8), dp(4), dp(12))
        }
        val card = Ui.card(this)
        fun nav(label: String, value: String?, target: Page, divider: Boolean = true) {
            card.addView(Ui.row(this, label, value) { showPage(target) })
            if (divider) card.addView(Ui.divider(this))
        }
        nav(L.permissions, null, Page.PERMISSIONS)
        nav(L.overlay, null, Page.OVERLAY)
        nav(L.lyrics, CustomEffects.label(prefs, prefs.effect), Page.LYRICS)
        nav(L.appearance, L.themeLabel(prefs.themeName), Page.APPEARANCE)
        nav(L.font, prefs.fontFamily, Page.FONT)
        nav(if (Responsive.isCar(this)) L.carFullscreen else L.aod, if (prefs.aodLyricsMode == "full") L.aodFull else L.aodCompact, Page.AOD)
        nav(L.options, null, Page.ADVANCED)
        nav(L.about, Updater.currentVersionName(this), Page.ABOUT, divider = false)
        val shareBtn = Ui.primaryButton(this, L.shareCard) {
            ShareCard.openPreview(this)
        }
        if (Responsive.isWide(this)) {
            // Two-pane home on tablet/TV: title/status left, nav right.
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = dp(24) }
                addView(title); addView(tagline); addView(statusTv)
                addView(shareBtn)
            }
            card.layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left); addView(card)
            })
        } else {
            col.addView(title); col.addView(tagline)
            col.addView(statusTv); col.addView(card)
            col.addView(shareBtn)
        }
    }

    private fun buildPermissions(col: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.row(this, L.overlayPerm, null) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.notifAccess, null) {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        })
        col.addView(card)
        statusTv = TextView(this).apply {
            textSize = 14f; setTextColor(Ui.SECONDARY)
            setPadding(dp(4), dp(12), dp(4), dp(4))
        }
        col.addView(statusTv); refreshStatus()
    }

    private fun buildOverlay(col: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.primaryButton(this, L.startOverlay) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, L.giveOverlayFirst, Toast.LENGTH_SHORT).show()
            } else {
                startForegroundService(Intent(this, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_START))
                Toast.makeText(this, L.overlayActive, Toast.LENGTH_SHORT).show()
            }
        })
        card.addView(Ui.row(this, L.lockOverlay, null) {
            startService(Intent(this, OverlayService::class.java)
                .setAction(OverlayService.ACTION_LOCK))
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.unlockOverlay, null) {
            startService(Intent(this, OverlayService::class.java)
                .setAction(OverlayService.ACTION_UNLOCK))
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.stopOverlay, null) {
            startService(Intent(this, OverlayService::class.java)
                .setAction(OverlayService.ACTION_STOP))
        })
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.hideOverlayInOwnApp,
            prefs.hideOverlayInOwnApp) { hide ->
            prefs.hideOverlayInOwnApp = hide
            if (OverlayService.running) startService(
                Intent(this, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_VISIBILITY_CHANGED))
        })
        col.addView(card)
    }

    /** Sample line for effect previews, in the system language. */
    private fun effectPreviewSample(): List<Line> {
        val words = L.effectPreviewText.split(" ")
        val step = 2400L / words.size
        return listOf(Line(0, 2400, words.mapIndexed { i, w ->
            Word(if (i < words.lastIndex) "$w " else w,
                i * step, (i + 1) * step)
        }))
    }

    private fun buildLyrics(col: LinearLayout) {
        val card = Ui.card(this)
        card.addView(label(L.effect))
        // Each effect row previews itself live on a sample line, looping.
        val sample = effectPreviewSample()
        val effectItems = Config.EFFECTS.map {
            Triple(it, L.effectLabel(it), "")
        } + CustomEffects.load(prefs).map {
            Triple(it.effectId, it.name, it.template)
        }
        for ((effect, effectName, effectTemplate) in effectItems) {
            val check = TextView(this).apply {
                text = "✓"; textSize = 18f; setTextColor(Ui.ACCENT_TEXT)
                visibility = if (effect == prefs.effect) View.VISIBLE else View.GONE
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = effectName; textSize = 16f
                    setTextColor(Ui.TEXT)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(check)
            }
            val preview = LyricsView(this).apply {
                this.effect = effect
                customTemplate = effectTemplate
                instrumentalStyle = "off"
                fontActiveSp = 22
                theme = Themes.preset(prefs.themeName, prefs)
                setFont(FontUtil.typeface(prefs), FontUtil.bold(prefs))
                lines = sample
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
            }
            effectPreviews.add(preview)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(4))
                isClickable = true; isFocusable = true
                if (effect == prefs.effect)
                    background = Ui.rounded(this@MainActivity, Ui.CARD2, 14)
                addView(header); addView(preview)
                setOnClickListener {
                    prefs.effect = effect
                    for ((e, r, c) in effectRows) {
                        r.background = if (e == effect)
                            Ui.rounded(this@MainActivity, Ui.CARD2, 14) else null
                        c.visibility = if (e == effect) View.VISIBLE else View.GONE
                    }
                }
            }
            effectRows.add(Triple(effect, row, check))
            card.addView(row)
            card.addView(Ui.divider(this))
        }
        card.addView(Ui.divider(this))
        card.addView(label(L.provider))
        card.addView(Ui.note(this, L.providerNote))
        val providerStatusTv = Ui.note(this, "")
        card.addView(providerStatusTv)
        fun refreshProviderStatus() {
            providerStatusTv.text = when {
                OverlayService.nowTitle.isBlank() -> L.noSongPlaying
                OverlayService.providerName.isNotBlank() ->
                    L.providerStatus(
                        "${OverlayService.nowTitle} — ${OverlayService.nowArtist}",
                        OverlayService.providerName)
                else -> "${OverlayService.nowTitle} — ${L.searchingLyrics}"
            }
        }
        refreshProviderStatus()
        val trackKey = OverlayService.nowArtist.lowercase() + "|" +
            OverlayService.nowTitle.lowercase()
        val chosen = if (OverlayService.nowTitle.isBlank()) ""
            else prefs.providerChoice(trackKey)
        fun refreshProviderRows() {
            for ((code, views) in providerStatusViews) {
                val (tv, spinner) = views
                val stat = if (code.isBlank()) {
                    // Auto: loading while any provider is fetching,
                    // otherwise the winning provider's result.
                    val loading = Providers.DEFAULT_ORDER.any {
                        ProviderStats.get(it)?.status ==
                            ProviderStats.Status.LOADING }
                    if (loading) ProviderStats.Stat(
                        ProviderStats.Status.LOADING)
                    else OverlayService.providerName.takeIf { it.isNotBlank() }
                        ?.let { ProviderStats.get(it) }
                } else ProviderStats.get(code)
                spinner.visibility = if (stat?.status ==
                    ProviderStats.Status.LOADING) View.VISIBLE else View.GONE
                when (stat?.status) {
                    null -> { tv.text = ""; }
                    ProviderStats.Status.LOADING -> {
                        tv.text = L.providerFetching
                        tv.setTextColor(Ui.SECONDARY)
                    }
                    ProviderStats.Status.SUCCESS -> {
                        tv.text = "● ${stat.durationMs ?: 0} ms"
                        tv.setTextColor(0xFF30D158.toInt())
                    }
                    ProviderStats.Status.NOT_FOUND -> {
                        tv.text = "● ${L.providerNotFound} · " +
                            "${stat.durationMs ?: 0} ms"
                        tv.setTextColor(Ui.SECONDARY)
                    }
                    ProviderStats.Status.ERROR -> {
                        val shortError = stat.error
                            .substringBefore("\n").take(80)
                        tv.text = "● ${L.providerError}: $shortError · " +
                            "${stat.durationMs ?: 0} ms"
                        tv.setTextColor(0xFFFF453A.toInt())
                    }
                }
            }
            refreshProviderStatus()
        }
        fun providerRow(name: String, code: String) {
            val check = if (code == chosen) "✓ " else ""
            val statusTv = TextView(this).apply {
                textSize = 13f; setTextColor(Ui.SECONDARY)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val spinner = ProgressBar(this).apply {
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                    .apply { leftMargin = dp(8) }
            }
            providerStatusViews[code] = statusTv to spinner
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                isClickable = true; isFocusable = true
                Responsive.focusHighlight(this)
                // Name on its own line, status/error underneath it:
                // a long error can never overlap or squeeze out the
                // provider name.
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(this@MainActivity).apply {
                        text = check + name; textSize = 16f
                        setTextColor(Ui.TEXT)
                    })
                    addView(statusTv)
                })
                addView(spinner)
                addView(TextView(this@MainActivity).apply {
                    text = "  ›"; textSize = 18f
                    setTextColor(Ui.SECONDARY)
                })
                setOnClickListener {
                    if (OverlayService.nowTitle.isBlank()) {
                        Toast.makeText(this@MainActivity, L.noSongPlaying,
                            Toast.LENGTH_SHORT).show()
                    } else {
                        try {
                            startForegroundService(
                                Intent(this@MainActivity,
                                    OverlayService::class.java)
                                    .setAction(OverlayService.ACTION_PROVIDER)
                                    .putExtra("provider", code))
                        } catch (e: Exception) { /* overlay permission */ }
                        providerStatusTv.text =
                            "${OverlayService.nowTitle} — ${L.searchingLyrics}"
                        refreshProviderRows()
                    }
                }
            }
            card.addView(row)
            card.addView(Ui.divider(this))
        }
        providerRow(L.providerAuto, "")
        for (name in Providers.DEFAULT_ORDER) providerRow(name, name)
        refreshProviderRows()
        val refreshHandler = android.os.Handler(
            android.os.Looper.getMainLooper())
        val refreshTick = object : Runnable {
            override fun run() {
                if (page != Page.LYRICS) return
                refreshProviderRows()
                refreshHandler.postDelayed(this, 500L)
            }
        }
        providerRefreshHandler = refreshHandler
        providerRefreshTick = refreshTick
        refreshHandler.postDelayed(refreshTick, 500L)
        card.addView(label(L.instrumental))
        val instrumentalCodes = listOf("off", "note", "dots")
        card.addView(spinner(
            listOf(L.instrumentalOff, L.instrumentalNote, L.instrumentalDots),
            instrumentalCodes.indexOf(prefs.instrumentalStyle)) {
            prefs.instrumentalStyle = instrumentalCodes[it]
        })
        // Offset calibration: slider -2000..+2000 ms, nudge +/-50 ms,
        // reset to 0. Edits go to the current player's slot when a
        // player is known, otherwise to the global fallback.
        val offsetPkg = OverlayService.nowPackage
        fun offsetValue() = prefs.effectiveOffsetMs(offsetPkg)
        val offsetTv = label("")
        val offsetScopeTv = label(
            if (offsetPkg.isBlank()) L.offsetGlobalScope
            else L.offsetPlayerScope(offsetPkg, prefs.offsetMs))
        offsetScopeTv.textSize = 13f; offsetScopeTv.setTextColor(Ui.SECONDARY)
        val offsetHintTv = label(L.offsetHint)
        offsetHintTv.textSize = 13f; offsetHintTv.setTextColor(Ui.SECONDARY)
        val offsetSlider = SeekBar(this).apply {
            max = (OffsetCalibration.MAX_MS - OffsetCalibration.MIN_MS).toInt()
            progress = OffsetCalibration.sliderProgress(offsetValue())
        }
        fun refreshOffsetUi() {
            offsetTv.text = "${L.offset}: ${offsetValue()} ms"
            val p = OffsetCalibration.sliderProgress(offsetValue())
            if (offsetSlider.progress != p) offsetSlider.progress = p
        }
        fun setOffset(v: Long) {
            prefs.setEffectiveOffsetMs(offsetPkg, v); refreshOffsetUi()
        }
        offsetSlider.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                    if (u) setOffset(OffsetCalibration.offsetForSlider(pr))
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        card.addView(offsetTv)
        card.addView(offsetScopeTv)
        card.addView(offsetHintTv)
        card.addView(offsetSlider)
        val offsetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun offsetButton(text: String, weight: Float, last: Boolean,
                         onClick: () -> Unit) {
            offsetRow.addView(Button(this).apply {
                this.text = text; isAllCaps = false; setTextColor(Ui.TEXT)
                background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(48), weight)
                    .apply { if (!last) rightMargin = dp(8) }
                setOnClickListener { onClick() }
            })
        }
        offsetButton("−50 ms", 1f, false) {
            setOffset(OffsetCalibration.nudge(offsetValue(),
                -OffsetCalibration.NUDGE_MS))
        }
        offsetButton(L.offsetReset, 1f, false) { setOffset(0) }
        if (offsetPkg.isNotBlank()) offsetButton(L.offsetUseGlobal, 1.2f, false) {
            prefs.setPlayerOffsetMs(offsetPkg, null); refreshOffsetUi()
        }
        offsetButton("+50 ms", 1f, true) {
            setOffset(OffsetCalibration.nudge(offsetValue(),
                OffsetCalibration.NUDGE_MS))
        }
        card.addView(offsetRow)
        refreshOffsetUi()
        val fontSizeTv = label("${L.fontSize}: ${prefs.fontActive}")
        card.addView(fontSizeTv)
        card.addView(SeekBar(this).apply {
            max = 32; progress = (prefs.fontActive - 16).coerceIn(0, 32)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                    prefs.fontActive = 16 + pr
                    fontSizeTv.text = "${L.fontSize}: ${prefs.fontActive}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.translit, prefs.showTranslit) { prefs.showTranslit = it })
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.translation, prefs.showTranslation) {
            prefs.showTranslation = it
        })
        card.addView(label(L.translationLang))
        val langCodes = listOf("system", "id", "en", "ja", "ko", "zh", "es", "fr", "de", "ar")
        val langLabels = listOf(L.systemLang, "Indonesia", "English", "日本語", "한국어",
            "中文", "Español", "Français", "Deutsch", "العربية")
        card.addView(spinner(langLabels,
            langCodes.indexOf(prefs.translateLang)) { prefs.translateLang = langCodes[it] })
        col.addView(card)
    }

    private fun buildAppearance(col: LinearLayout) {
        val card = Ui.card(this)
        previewTv = TextView(this).apply {
            text = "続きはしないことを知った\ntsudzuki wa shinai koto o shitta"
            textSize = 19f; gravity = Gravity.CENTER
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 16)
        }
        card.addView(previewTv)
        // Legend dots for solo/duet/group, refreshed with the theme.
        val vocalDots = mutableListOf<Pair<View, () -> Int>>()
        fun refreshPreview() {
            val th = Themes.preset(prefs.themeName, prefs)
            previewTv?.setTextColor(th.karaoke)
            for ((dot, get) in vocalDots)
                dot.background = Ui.rounded(this, get(), 8)
            previewTv?.typeface = FontUtil.bold(prefs)
            previewTv?.background = Ui.rounded(this,
                if (prefs.showCard) th.card else Ui.CARD2, 16)
        }
        card.addView(label(L.theme))
        var themeSpinnerRef: Spinner? = null
        themeSpinnerRef = spinner(Themes.NAMES.map { L.themeLabel(it) },
            Themes.NAMES.indexOf(prefs.themeName)) {
            prefs.themeName = Themes.NAMES[it]; refreshPreview()
        }
        card.addView(themeSpinnerRef)
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.showCard, prefs.showCard) {
            prefs.showCard = it; refreshPreview()
        })
        card.addView(label(L.opacity))
        card.addView(SeekBar(this).apply {
            max = 70; progress = ((prefs.opacity - 0.3f) * 100).toInt().coerceIn(0, 70)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                    prefs.opacity = 0.3f + pr / 100f
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        card.addView(Ui.note(this, "${L.customColors}. ${L.customNote}"))
        fun colorRow(name: String, get: () -> Int, set: (Int) -> Unit): LinearLayout {
            val r = Ui.row(this, name, null) {
                showColorPicker(name, get()) { c ->
                    set(c); prefs.themeName = "Custom"
                    themeSpinnerRef?.setSelection(Themes.NAMES.indexOf("Custom"))
                    refreshPreview()
                }
            }
            r.addView(View(this).apply {
                background = Ui.rounded(this@MainActivity, get(), 8)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    .apply { leftMargin = dp(8) }
            }, 1)
            return r
        }
        card.addView(colorRow(L.colorActive, { prefs.customActive }, { prefs.customActive = it }))
        card.addView(Ui.divider(this))
        card.addView(colorRow(L.colorKaraoke, { prefs.customKaraoke }, { prefs.customKaraoke = it }))
        card.addView(Ui.divider(this))
        card.addView(colorRow(L.colorSide, { prefs.customSide }, { prefs.customSide = it }))
        card.addView(Ui.divider(this))
        card.addView(colorRow(L.colorSub, { prefs.customSub }, { prefs.customSub = it }))
        card.addView(Ui.divider(this))
        card.addView(colorRow(L.colorCard, { prefs.customCard }, { prefs.customCard = it }))
        card.addView(Ui.divider(this))
        card.addView(label(L.vocalColors))
        fun vocalRow(name: String, get: () -> Int, set: (Int) -> Unit) {
            val r = colorRow(name, get, set)
            vocalDots.add(r.getChildAt(1) to get)
            card.addView(r)
        }
        vocalRow(L.colorSolo,
            { Themes.preset(prefs.themeName, prefs).voice1 },
            { prefs.customVoice1 = it })
        card.addView(Ui.divider(this))
        vocalRow(L.colorDuet,
            { Themes.preset(prefs.themeName, prefs).voice2 },
            { prefs.customVoice2 = it })
        card.addView(Ui.divider(this))
        vocalRow(L.colorGroup,
            { Themes.preset(prefs.themeName, prefs).group },
            { prefs.customGroup = it })
        card.addView(Ui.divider(this))
        card.addView(label(L.customEffects))
        val savedCustoms = CustomEffects.load(prefs)
        for (custom in savedCustoms) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                addView(TextView(this@MainActivity).apply {
                    text = custom.name; textSize = 16f; setTextColor(Ui.TEXT)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    setOnClickListener { showCustomEffectEditor(custom) }
                })
                addView(TextView(this@MainActivity).apply {
                    text = L.delete; textSize = 14f
                    setTextColor(Ui.ACCENT_TEXT)
                    setPadding(dp(12), dp(8), dp(4), dp(8))
                    isClickable = true
                    setOnClickListener {
                        CustomEffects.save(prefs, CustomEffects.load(prefs)
                            .filter { it.id != custom.id })
                        if (prefs.effect == custom.effectId)
                            prefs.effect = "star_bounce"
                        showPage(Page.APPEARANCE)
                    }
                })
            }
            card.addView(row)
            card.addView(Ui.divider(this))
        }
        card.addView(Ui.row(this, L.createCustomEffect, null) {
            showCustomEffectEditor(null)
        })
        // Example templates only until saved: once a copy exists in the
        // saved list above, showing the template row again reads as a
        // duplicate (in the other language, on older installs). Saving
        // from an example keeps its stable id, so it seeds only once.
        val savedTemplates = savedCustoms
            .map { CustomEffects.templateKey(it.template) }.toSet()
        for (example in CustomEffects.EXAMPLES) {
            if (CustomEffects.templateKey(example.template) in savedTemplates)
                continue
            card.addView(Ui.row(this, example.name, null) {
                showCustomEffectEditor(example)
            })
        }
        col.addView(card)
        refreshPreview()
    }

    private fun buildFont(col: LinearLayout) {
        val card = Ui.card(this)
        fontCurrentTv = TextView(this).apply {
            text = "${L.selectedFont}: ${prefs.fontFamily}"
            textSize = 15f; setTextColor(Ui.SECONDARY)
            setPadding(0, dp(10), 0, dp(4))
        }
        card.addView(fontCurrentTv)
        previewTv = TextView(this).apply {
            text = "The quick brown fox jumps over the lazy dog"
            textSize = 19f; setTextColor(Ui.TEXT)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 16)
            typeface = FontUtil.bold(prefs)
        }
        card.addView(previewTv)
        card.addView(Ui.row(this, L.googleFonts, null) {
            startActivity(Intent(this, FontBrowserActivity::class.java))
        })
        card.addView(Ui.note(this, L.googleFontsSub))
        card.addView(Ui.divider(this))
        for (name in listOf("Sans", "Sans Light", "Serif", "Monospace", "Cursive")) {
            card.addView(Ui.row(this, "${L.systemFont}: $name", null) {
                try {
                    prefs.fontFamily = name
                    prefs.googleFontPath = ""; prefs.googleFontBoldPath = ""
                    prefs.customFontPath = ""
                    fontCurrentTv?.text = "${L.selectedFont}: ${prefs.fontFamily}"
                    previewTv?.typeface = FontUtil.bold(prefs)
                    try {
                        startService(Intent(this, OverlayService::class.java)
                            .setAction(OverlayService.ACTION_FONT_CHANGED))
                    } catch (t: Throwable) { /* overlay not running */ }
                    Toast.makeText(this, "$name ${L.fontInstalled}", Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    AodLog.log(this, L.logSystemFontError(name, "${t.javaClass.simpleName} ${t.message}"))
                    Toast.makeText(this, "${L.invalidFont} ${t.javaClass.simpleName}",
                        Toast.LENGTH_LONG).show()
                }
            })
            card.addView(Ui.divider(this))
        }
        card.addView(Ui.row(this, L.importFont, null) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }
            try { startActivityForResult(i, 42) }
            catch (e: Exception) { Toast.makeText(this, L.invalidFont, Toast.LENGTH_SHORT).show() }
        })
        col.addView(card)
    }

    private fun buildAod(col: LinearLayout) {
        val card = Ui.card(this)
        val car = Responsive.isCar(this)
        card.addView(switchRow(L.carMode, prefs.carMode) {
            prefs.carMode = it; showPage(Page.AOD)
        })
        card.addView(Ui.divider(this))
        if (car) {
            // No AOD on a car display: manual fullscreen + overlay only.
            card.addView(Ui.primaryButton(this, L.openFullscreen) {
                startActivity(Intent(this, AodActivity::class.java))
            })
            card.addView(Ui.note(this, L.carNote))
        } else {
            card.addView(switchRow(L.aodAuto, prefs.aodAuto) { prefs.aodAuto = it })
            card.addView(Ui.divider(this))
            card.addView(switchRow(L.aodWake, prefs.aodShowOnWake) { prefs.aodShowOnWake = it })
        }
        card.addView(label(L.aodMode))
        val aodModeTv = Ui.note(this, "")
        fun refreshAodMode() {
            aodModeTv.text = if (prefs.aodLyricsMode == "full") L.aodFullNote else L.aodCompactNote
        }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeRow.addView(Button(this).apply {
            text = L.aodFull; isAllCaps = false; setTextColor(Ui.TEXT)
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) }
            setOnClickListener { prefs.aodLyricsMode = "full"; refreshAodMode() }
        })
        modeRow.addView(Button(this).apply {
            text = L.aodCompact; isAllCaps = false; setTextColor(Ui.TEXT)
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { prefs.aodLyricsMode = "ringkas"; refreshAodMode() }
        })
        card.addView(modeRow)
        card.addView(aodModeTv); refreshAodMode()
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.aodCover, prefs.aodShowCover) { prefs.aodShowCover = it })
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.aodSongInfo, prefs.aodShowSongInfo) { prefs.aodShowSongInfo = it })
        card.addView(Ui.divider(this))
        card.addView(switchRow(L.aodBlur, prefs.aodBlurCover) { prefs.aodBlurCover = it })
        if (!car) {
        card.addView(label(L.aodBrightness))
        card.addView(SeekBar(this).apply {
            max = 95; progress = ((prefs.aodBrightness - 0.05f) * 100).toInt().coerceIn(0, 95)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                    prefs.aodBrightness = 0.05f + pr / 100f
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        card.addView(Ui.note(this, L.aodNote))
        card.addView(Ui.note(this, L.accessibilityNote))
        card.addView(Ui.row(this, L.notifSettings, null) {
            try {
                startActivity(Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                    .putExtra("android.provider.extra.APP_PACKAGE", packageName))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")))
            }
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.channelSettings, null) {
            try {
                startActivity(Intent("android.settings.CHANNEL_NOTIFICATION_SETTINGS")
                    .putExtra("android.provider.extra.APP_PACKAGE", packageName)
                    .putExtra("android.provider.extra.CHANNEL_ID", "lyrics_aod_v3"))
            } catch (e: Exception) { Toast.makeText(this, L.channelSettings, Toast.LENGTH_LONG).show() }
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.lockSettings, null) {
            try { startActivity(Intent("android.settings.LOCK_SCREEN_SETTINGS")) }
            catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                catch (e2: Exception) { Toast.makeText(this, L.lockSettings, Toast.LENGTH_LONG).show() }
            }
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.saverSettings, null) {
            try { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }
            catch (e: Exception) { Toast.makeText(this, L.saverSettings, Toast.LENGTH_LONG).show() }
        })
        card.addView(Ui.divider(this))
        card.addView(Ui.row(this, L.fsiSettings, null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivity(Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                        Uri.parse("package:$packageName")))
                } else Toast.makeText(this, "Android <14", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { Toast.makeText(this, L.fsiSettings, Toast.LENGTH_LONG).show() }
        })
        }
        col.addView(card)
    }

    private fun buildAdvanced(col: LinearLayout) {
        val card = Ui.card(this)
        card.addView(Ui.row(this, L.debug, null) { showPage(Page.DEBUG) })
        col.addView(card)
        col.addView(Ui.note(this, L.debugNote))
    }

    private fun buildDebug(col: LinearLayout) {
        // Manual test
        col.addView(Ui.sectionTitle(this, L.manualTest))
        val manualCard = Ui.card(this)
        manualCard.addView(Ui.note(this, L.manualNote))
        val titleEt = EditText(this).apply {
            hint = L.songTitle; setText(manualTitle)
            setTextColor(Ui.TEXT); setHintTextColor(Ui.SECONDARY)
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val artistEt = EditText(this).apply {
            hint = L.artist; setText(manualArtist)
            setTextColor(Ui.TEXT); setHintTextColor(Ui.SECONDARY)
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        }
        manualCard.addView(titleEt); manualCard.addView(artistEt)
        manualCard.addView(Ui.secondaryButton(this, L.playManual) {
            manualTitle = titleEt.text.toString().trim()
            manualArtist = artistEt.text.toString().trim()
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, L.giveOverlayFirst, Toast.LENGTH_SHORT).show()
            } else {
                startForegroundService(Intent(this, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_MANUAL)
                    .putExtra("title", manualTitle)
                    .putExtra("artist", manualArtist))
            }
        })
        col.addView(manualCard)

        // AOD test
        col.addView(Ui.sectionTitle(this, L.aod))
        val aodTestCard = Ui.card(this)
        aodTestCard.addView(Ui.primaryButton(this, L.testAod) {
            try { startActivity(Intent(this, AodActivity::class.java)) }
            catch (e: Exception) {
                Toast.makeText(this, e.message ?: "AOD", Toast.LENGTH_LONG).show()
            }
        })
        col.addView(aodTestCard)

        // Provider order
        col.addView(Ui.sectionTitle(this, L.providerOrder))
        val providerCard = Ui.card(this)
        val orderEt = EditText(this).apply {
            setText(prefs.providerOrder); setTextColor(Ui.TEXT); textSize = 13f
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        providerCard.addView(orderEt)
        providerCard.addView(Ui.secondaryButton(this, L.save) {
            val valid = orderEt.text.toString().split(",").map { it.trim() }
                .filter { it in Providers.DEFAULT_ORDER }
            if (valid.isEmpty()) Toast.makeText(this, L.noValidProvider, Toast.LENGTH_SHORT).show()
            else {
                prefs.providerOrder = valid.joinToString(",")
                orderEt.setText(prefs.providerOrder)
                Toast.makeText(this, L.saved, Toast.LENGTH_SHORT).show()
            }
        })
        col.addView(providerCard)

        // Diagnostics + log + frame perf
        col.addView(Ui.sectionTitle(this, L.diagnostics))
        val diagCard = Ui.card(this)
        diagCard.addView(switchRow(L.enableLog, prefs.logEnabled) {
            prefs.logEnabled = it; refreshDiagnostics()
        })
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        logChipBtns.clear()
        for (cat in AodLog.CATEGORIES) {
            val chip = Button(this).apply {
                text = L.logCategory(cat); textSize = 13f
                isAllCaps = false
                setTextColor(if (cat == logCategory) Color.WHITE else Ui.TEXT)
                background = Ui.rounded(this@MainActivity,
                    if (cat == logCategory) Ui.ACCENT else Ui.CARD2, 16)
                minimumHeight = dp(40)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40))
                    .apply { rightMargin = dp(8) }
                Responsive.focusHighlight(this)
                setOnClickListener {
                    logCategory = cat
                    for ((c, b) in logChipBtns) {
                        b.background = Ui.rounded(this@MainActivity,
                            if (c == cat) Ui.ACCENT else Ui.CARD2, 16)
                        b.setTextColor(
                            if (c == cat) Color.WHITE else Ui.TEXT)
                    }
                    copyLogBtn?.text = L.copyLogCategory(cat)
                    refreshDiagnostics()
                }
            }
            logChipBtns[cat] = chip
            chipRow.addView(chip)
        }
        diagCard.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })
        copyLogBtn = Ui.secondaryButton(this,
            L.copyLogCategory(logCategory)) {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(
                "Minilyrics log", AodLog.read(this, logCategory)))
            Toast.makeText(this, L.logCopied, Toast.LENGTH_SHORT).show()
        }
        diagCard.addView(copyLogBtn)
        diagCard.addView(Ui.secondaryButton(this, L.clearLog) {
            AodLog.clear(this); refreshDiagnostics()
        })
        diagTv = TextView(this).apply {
            textSize = 13f; setTextColor(Ui.SECONDARY); setLineSpacing(0f, 1.3f)
            setPadding(0, dp(6), 0, dp(10))
        }
        diagCard.addView(diagTv)
        col.addView(diagCard)
    }

    private fun buildAbout(col: LinearLayout) {
        val card = Ui.card(this)
        val icon = ImageView(this).apply {
            try { setImageDrawable(packageManager.getApplicationIcon(packageName)) }
            catch (e: Exception) { /* icon optional */ }
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(16); bottomMargin = dp(8)
            }
        }
        card.addView(icon)
        card.addView(TextView(this).apply {
            text = L.appName; textSize = 26f; setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create(
                "sans-serif", android.graphics.Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            val (vName, vCode) = Updater.currentVersion(this@MainActivity)
            text = "${L.version} $vName (${L.buildLabel} $vCode)"
            textSize = 14f; setTextColor(Ui.SECONDARY); gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        })
        card.addView(Ui.note(this, L.aboutDesc))
        card.addView(Ui.divider(this))
        card.addView(TextView(this).apply {
            text = "© py7hon (Muhammad Iqbal Rifai)"
            textSize = 15f; setTextColor(Ui.TEXT)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            setOnClickListener {
                aboutTapCount++
                when {
                    aboutTapCount >= 7 -> {
                        aboutTapCount = 0
                        showPage(Page.RHYTHM)
                    }
                    aboutTapCount >= 4 -> Toast.makeText(this@MainActivity,
                        L.rhythmUnlockHint(7 - aboutTapCount),
                        Toast.LENGTH_SHORT).show()
                }
            }
        })
        col.addView(card)

        col.addView(Ui.sectionTitle(this, L.updateTitle))
        val updateCard = Ui.card(this)
        updateStatusTv = TextView(this).apply {
            text = L.updateReady
            textSize = 15f; setTextColor(Ui.SECONDARY)
            setPadding(0, dp(4), 0, dp(8))
        }
        updateCard.addView(updateStatusTv)
        updateCard.addView(Ui.primaryButton(this, L.checkUpdate) {
            checkForUpdate(silent = false)
        })
        updateCard.addView(switchRow(L.autoUpdateCheck, prefs.autoUpdateCheck) {
            prefs.autoUpdateCheck = it
        })
        col.addView(updateCard)

        col.addView(Ui.sectionTitle(this, L.privacy))
        val privacyCard = Ui.card(this)
        privacyCard.addView(Ui.note(this, L.privacyNote))
        col.addView(privacyCard)

        col.addView(Ui.sectionTitle(this, L.openSource))
        val creditCard = Ui.card(this)
        fun credit(name: String, detail: String, url: String) {
            creditCard.addView(Ui.row(this, name, null) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (e: Exception) { Toast.makeText(this, url, Toast.LENGTH_LONG).show() }
            })
            creditCard.addView(Ui.note(this, detail))
            creditCard.addView(Ui.divider(this))
        }
        credit("MiniLyrics V2 — py7hon",
            L.creditMiniLyrics,
            "https://github.com/py7hon/minilyricsv2")
        credit("MorpheApp/morphe-patches",
            L.creditMorphe,
            "https://github.com/MorpheApp/morphe-patches")
        credit("LRCLIB", L.creditLrclib, "https://lrclib.net")
        credit("Apple / Paxsenix, LyricsPlus, LrcRed, bLyrics, Unison, AMLL, NetEase, RMM",
            L.creditProviders,
            "https://github.com/MorpheApp/morphe-patches/tree/main/patches/src/main/kotlin/app/morphe/patches/music/layout/lyrics")
        credit("Minilyrics — MIT License",
            L.creditLicense,
            "https://opensource.org/license/mit")
        credit("Google Fonts",
            L.creditGoogleFonts,
            "https://fonts.google.com")
        col.addView(creditCard)
    }

    private var pendingTemplateEt: EditText? = null

    private fun showCustomEffectEditor(existing: CustomEffect?) {
        editorExisting = existing
        showPage(Page.CUSTOM_EFFECT)
    }

    /** Dedicated full-screen page for creating/editing a custom effect. */
    private fun buildCustomEffectEditor(): View {
        val existing = editorExisting
        fun cardBox(topMargin: Int = 12) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(this@MainActivity, Ui.CARD, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { this.topMargin = dp(topMargin) }
        }
        fun sectionLabel(text: String) = TextView(this).apply {
            this.text = text.uppercase(java.util.Locale.getDefault())
            textSize = 12f; setTextColor(Ui.SECONDARY)
            letterSpacing = 0.07f
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(36))
            setBackgroundColor(Ui.BG)
        }
        val nameEt = EditText(this).apply {
            hint = L.customEffectName
            setHintTextColor(Ui.SECONDARY)
            setText(existing?.name ?: "")
            textSize = 17f; setTextColor(Ui.TEXT); isSingleLine = true
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minimumHeight = dp(52)
        }
        val initialTemplate = existing?.template
            ?: KeyframeEffectState.defaults().toTemplate()
        val templateEt = EditText(this).apply {
            hint = L.customEffectTemplate
            setText(initialTemplate)
            minLines = 12; gravity = Gravity.TOP
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 13f; setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(Ui.TEXT); setHintTextColor(Ui.SECONDARY)
            background = null
            setPadding(dp(6), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        pendingTemplateEt = templateEt
        val statusTv = Ui.note(this, L.customEffectHelp)
        // Realtime preview canvas on the system-language sample line.
        val preview = LyricsView(this).apply {
            effect = "custom:editor"
            instrumentalStyle = "off"
            fontActiveSp = 22
            theme = Themes.preset(prefs.themeName, prefs)
            setFont(FontUtil.typeface(prefs), FontUtil.bold(prefs))
            lines = effectPreviewSample()
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 16)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96))
        }

        var guiState = if (existing == null) KeyframeEffectState.defaults()
            else KeyframeEffectState.fromTemplate(initialTemplate)
        var guiDirty = false
        val initialParse = AssParser.parse(initialTemplate)
        var modeGui = initialParse.warnings.isEmpty() &&
            initialParse.errors.isEmpty()
        var selectedTrack = "scale"
        var selectedKey: EffectKeyframe? =
            guiState.tracks[selectedTrack]?.firstOrNull()
        var playheadMs = 0
        var playing = true
        var loopPlayback = true
        var rebuilding = false

        fun trackLabel(track: String): String = when (track) {
            "opacity" -> L.trackOpacity
            "scale" -> L.trackScale
            "rotation" -> L.trackRotation
            "posX" -> L.trackPosX
            "posY" -> L.trackPosY
            "color" -> L.trackColor
            "outline" -> L.trackOutline
            else -> L.trackBlurShadow
        }

        val timeline = EffectTimelineView(this).apply {
            state = guiState
            labelFor = { track ->
                val icon = when (track) {
                    "opacity" -> "◐"; "scale" -> "⤢"; "rotation" -> "↻"
                    "posX" -> "↔"; "posY" -> "↕"; "color" -> "●"
                    "outline" -> "▢"; else -> "◌"
                }
                "$icon  ${trackLabel(track)}"
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30 + 8 * 40))
        }
        val keyControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val extraControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val timelineCard = cardBox().apply {
            addView(sectionLabel(L.timeline))
            addView(timeline)
            addView(Ui.divider(this@MainActivity))
            addView(keyControls)
        }
        val extraCard = cardBox().apply {
            addView(sectionLabel(L.effectSettings))
            addView(extraControls)
        }
        val guiContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(timelineCard); addView(extraCard)
        }
        // ASS code mode: line-number gutter + highlighted monospace editor.
        val gutterTv = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 13f; setTextColor(Ui.SECONDARY)
            gravity = Gravity.END or Gravity.TOP
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(10), dp(12), dp(8), dp(12))
        }
        val assRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 14)
            minimumHeight = dp(320)
            addView(gutterTv); addView(templateEt)
        }
        val assContainer = cardBox().apply {
            addView(sectionLabel(L.editorModeAss))
            addView(assRow); addView(statusTv)
        }

        fun validate() {
            val result = AssParser.parse(templateEt.text.toString())
            val problems = result.errors + result.warnings
            statusTv.text = if (problems.isEmpty()) L.customEffectHelp
                else problems.joinToString("\n")
            preview.customTemplate = templateEt.text.toString()
            preview.invalidate()
            highlightAss(templateEt)
            val lineCount = templateEt.text.toString().count { it == '\n' } + 1
            gutterTv.text = (1..lineCount).joinToString("\n")
        }
        fun syncFromGui() {
            guiDirty = true
            templateEt.setText(guiState.toTemplate())
            timeline.state = guiState
            timeline.invalidate()
        }
        fun interpolatedValue(track: String, atMs: Int): Float {
            val keys = guiState.tracks[track].orEmpty()
                .sortedBy { it.timeMs }
            if (keys.isEmpty()) return KeyframeEffectState.defaultValue(track)
            if (atMs <= keys.first().timeMs) return keys.first().value
            if (atMs >= keys.last().timeMs) return keys.last().value
            for (i in 0 until keys.lastIndex) {
                val a = keys[i]; val b = keys[i + 1]
                if (atMs in a.timeMs..b.timeMs) {
                    val p = (atMs - a.timeMs).toFloat() /
                        maxOf(1, b.timeMs - a.timeMs)
                    return a.value + (b.value - a.value) * p
                }
            }
            return keys.last().value
        }
        fun refreshKeyControls() {
            rebuilding = true
            keyControls.removeAllViews()
            val key = selectedKey
            keyControls.addView(TextView(this).apply {
                text = if (key == null) trackLabel(selectedTrack)
                    else L.keyframeInfo(trackLabel(selectedTrack), key.timeMs)
                textSize = 17f; setTextColor(Ui.TEXT)
                typeface = android.graphics.Typeface.create(
                    "sans-serif", android.graphics.Typeface.BOLD)
                setPadding(dp(2), dp(6), dp(2), dp(8))
            })
            if (key != null && selectedTrack == "color") {
                keyControls.addView(Ui.secondaryButton(this,
                    "${L.trackColor}: #${"%06X".format(key.color and 0xFFFFFF)}") {
                    showColorPicker(L.trackColor, key.color) { c ->
                        key.color = c; syncFromGui(); refreshKeyControls()
                    }
                })
            } else if (key != null) {
                val (minV, maxV) = KeyframeEffectState.range(selectedTrack)
                val valueTv = TextView(this).apply {
                    text = "${key.value.toInt()}"
                    textSize = 15f; setTextColor(Ui.TEXT)
                    typeface = android.graphics.Typeface.MONOSPACE
                    gravity = Gravity.CENTER
                    background = Ui.rounded(this@MainActivity, Ui.CARD2, 10)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(64),
                        ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val valueRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                }
                valueRow.addView(SeekBar(this).apply {
                    max = (maxV - minV).toInt()
                    progress = (key.value - minV).toInt().coerceIn(0, max)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { rightMargin = dp(12) }
                    setOnSeekBarChangeListener(
                        object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(
                                sb: SeekBar?, pr: Int, u: Boolean) {
                                if (!u) return
                                key.value = minV + pr
                                valueTv.text = "${key.value.toInt()}"
                                syncFromGui()
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) {}
                        })
                })
                valueRow.addView(valueTv)
                keyControls.addView(valueRow)
            }
            if (key != null) {
                val easings = listOf("linear", "easeIn", "easeOut", "easeInOut")
                val easingLabels = listOf(L.guiEaseLinear, L.guiEaseIn,
                    L.guiEaseOut, L.guiEaseInOut)
                keyControls.addView(sectionLabel(L.guiEasing))
                val chipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for ((i, easing) in easings.withIndex()) {
                    chipRow.addView(Button(this).apply {
                        text = easingLabels[i]; isAllCaps = false
                        textSize = 12f; setTextColor(Ui.TEXT)
                        setPadding(dp(2), 0, dp(2), 0)
                        background = Ui.rounded(this@MainActivity,
                            if (key.easing == easing) Ui.ACCENT else Ui.CARD2, 12)
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                            .apply { if (i > 0) leftMargin = dp(6) }
                        setOnClickListener {
                            key.easing = easing
                            syncFromGui(); refreshKeyControls()
                        }
                    })
                }
                keyControls.addView(chipRow)
            }
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            btnRow.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
            btnRow.addView(Button(this).apply {
                text = L.addKeyframe; isAllCaps = false
                setTextColor(Ui.TEXT); textSize = 15f
                background = Ui.rounded(this@MainActivity, Ui.ACCENT, 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { rightMargin = dp(8) }
                setOnClickListener {
                    val list = guiState.tracks[selectedTrack]!!
                    val existingKey = list.firstOrNull {
                        it.timeMs == playheadMs }
                    selectedKey = existingKey ?: EffectKeyframe(
                        playheadMs,
                        interpolatedValue(selectedTrack, playheadMs),
                        selectedKey?.color ?: 0xFFFFD700.toInt())
                        .also { list.add(it); list.sortBy { k -> k.timeMs } }
                    timeline.selectedTrack = selectedTrack
                    timeline.selectedKey = selectedKey
                    syncFromGui(); refreshKeyControls()
                }
            })
            btnRow.addView(Button(this).apply {
                text = L.deleteKeyframe; isAllCaps = false
                setTextColor(Ui.ACCENT_TEXT); textSize = 15f
                background = Ui.rounded(this@MainActivity, Ui.CARD2, 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                setOnClickListener {
                    val k = selectedKey ?: return@setOnClickListener
                    guiState.tracks[selectedTrack]?.remove(k)
                    selectedKey = guiState.tracks[selectedTrack]
                        ?.firstOrNull()
                    timeline.selectedKey = selectedKey
                    syncFromGui(); refreshKeyControls()
                }
            })
            keyControls.addView(btnRow)
            rebuilding = false
        }
        fun refreshExtraControls() {
            rebuilding = true
            extraControls.removeAllViews()
            fun sliderRow(text: String, maxV: Int, value: Int,
                          onChange: (Int) -> Unit) {
                val head = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(10), dp(2), 0)
                }
                head.addView(TextView(this).apply {
                    this.text = text; textSize = 15f; setTextColor(Ui.TEXT)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val tv = TextView(this).apply {
                    this.text = "$value"; textSize = 14f
                    setTextColor(Ui.SECONDARY)
                    typeface = android.graphics.Typeface.MONOSPACE
                }
                head.addView(tv)
                extraControls.addView(head)
                extraControls.addView(SeekBar(this).apply {
                    max = maxV; progress = value.coerceIn(0, maxV)
                    minimumHeight = dp(48)
                    setOnSeekBarChangeListener(
                        object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(
                                sb: SeekBar?, pr: Int, u: Boolean) {
                                if (!u) return
                                tv.text = "$pr"; onChange(pr)
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) {}
                        })
                })
            }
            sliderRow(L.guiFadeIn, 1000, guiState.fadeInMs) {
                guiState.fadeInMs = it; syncFromGui()
            }
            sliderRow(L.guiFadeOut, 1000, guiState.fadeOutMs) {
                guiState.fadeOutMs = it; syncFromGui()
            }
            extraControls.addView(label(L.guiKaraokeStyle))
            val karaokeTags = listOf("", "k", "kf", "ko")
            extraControls.addView(spinner(
                listOf(L.guiKaraokeNone, "\\k", "\\kf", "\\ko"),
                karaokeTags.indexOf(guiState.karaokeTag).coerceAtLeast(0)) {
                if (!rebuilding) {
                    guiState.karaokeTag = karaokeTags[it]; syncFromGui()
                }
            })
            sliderRow(L.guiKaraokeFill, 1000, guiState.karaokeFillMs) {
                guiState.karaokeFillMs = it; syncFromGui()
            }
            extraControls.addView(switchRow(L.guiBold, guiState.bold) {
                if (!rebuilding) { guiState.bold = it; syncFromGui() }
            })
            extraControls.addView(switchRow(L.guiItalic, guiState.italic) {
                if (!rebuilding) { guiState.italic = it; syncFromGui() }
            })
            fun colorToggle(text: String, use: Boolean, color: Int,
                            setUse: (Boolean) -> Unit,
                            setColor: (Int) -> Unit) {
                extraControls.addView(switchRow(text, use) {
                    if (!rebuilding) { setUse(it); syncFromGui() }
                })
                extraControls.addView(Ui.secondaryButton(this,
                    "$text: #${"%06X".format(color and 0xFFFFFF)}") {
                    showColorPicker(text, color) { c ->
                        setColor(c); syncFromGui(); refreshExtraControls()
                    }
                })
            }
            colorToggle(L.guiUnsungColor, guiState.useUnsungColor,
                guiState.unsungColor,
                { guiState.useUnsungColor = it },
                { guiState.unsungColor = it })
            colorToggle(L.guiOutlineColor, guiState.useOutlineColor,
                guiState.outlineColor,
                { guiState.useOutlineColor = it },
                { guiState.outlineColor = it })
            rebuilding = false
        }

        // Transport: play/pause, time readout, loop, timeline zoom.
        // The scrub bar gets its own full-width row so nothing overlaps.
        val timeTv = TextView(this).apply {
            text = "0.00s / 2.00s"; textSize = 13f
            setTextColor(Ui.SECONDARY)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(12), 0, dp(4), 0)
        }
        val scrub = SeekBar(this).apply {
            max = KeyframeEffectState.DURATION_MS
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        fun setPlayhead(ms: Int, fromScrub: Boolean = false) {
            playheadMs = ms.coerceIn(0, KeyframeEffectState.DURATION_MS)
            timeline.playheadMs = playheadMs
            timeline.invalidate()
            if (!fromScrub) scrub.progress = playheadMs
            timeTv.text = String.format(java.util.Locale.US,
                "%.2fs / %.2fs", playheadMs / 1000f,
                KeyframeEffectState.DURATION_MS / 1000f)
            preview.positionMs = playheadMs.toLong()
            preview.invalidate()
        }
        scrub.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                if (u) setPlayhead(pr, fromScrub = true)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        fun transportButton(label: String, desc: String,
                            onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 16f
            setTextColor(Ui.TEXT); contentDescription = desc
            background = Ui.rounded(this@MainActivity, Ui.CARD2, 24)
            minimumWidth = dp(48); minimumHeight = dp(48)
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                .apply { leftMargin = dp(6) }
            setOnClickListener { onClick() }
        }
        val playBtn = transportButton("❚❚", L.pause) {}
        playBtn.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        playBtn.setOnClickListener {
            playing = !playing
            playBtn.text = if (playing) "❚❚" else "▶"
            playBtn.contentDescription = if (playing) L.pause else L.play
        }
        val playRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            addView(playBtn); addView(timeTv)
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(TextView(this@MainActivity).apply {
                text = L.loop; textSize = 14f; setTextColor(Ui.TEXT)
                setPadding(0, 0, dp(6), 0)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = true; contentDescription = L.loop
                minimumHeight = dp(48)
                setOnCheckedChangeListener { _, v -> loopPlayback = v }
            })
            addView(transportButton("−", L.zoomOut) {
                timeline.visibleMs = (timeline.visibleMs * 2)
                    .coerceAtMost(KeyframeEffectState.DURATION_MS)
                timeline.invalidate()
            })
            addView(transportButton("+", L.zoomIn) {
                timeline.visibleMs = (timeline.visibleMs / 2)
                    .coerceAtLeast(500)
                timeline.invalidate()
            })
        }
        timeline.onSelect = { track, key ->
            selectedTrack = track; selectedKey = key
            refreshKeyControls()
        }
        timeline.onKeyframeMoved = { syncFromGui(); refreshKeyControls() }
        timeline.onScrub = { setPlayhead(it) }
        timeline.selectedTrack = selectedTrack
        timeline.selectedKey = selectedKey

        // Mode toggle: GUI (After Effects-style) / ASS code.
        val guiBtn = Button(this).apply {
            text = L.editorModeGui; isAllCaps = false; textSize = 15f
        }
        val assBtn = Button(this).apply {
            text = L.editorModeAss; isAllCaps = false; textSize = 15f
        }
        fun refreshMode() {
            guiContainer.visibility = if (modeGui) View.VISIBLE else View.GONE
            assContainer.visibility = if (modeGui) View.GONE else View.VISIBLE
            guiBtn.background = Ui.rounded(this,
                if (modeGui) Ui.ACCENT else 0x00000000, 12)
            assBtn.background = Ui.rounded(this,
                if (modeGui) 0x00000000 else Ui.ACCENT, 12)
            guiBtn.setTextColor(Ui.TEXT); assBtn.setTextColor(Ui.TEXT)
        }
        guiBtn.setOnClickListener {
            if (!modeGui) {
                // ASS -> GUI: parse supported values into keyframes.
                guiState = KeyframeEffectState.fromTemplate(
                    templateEt.text.toString())
                guiDirty = false
                timeline.state = guiState
                selectedKey = guiState.tracks[selectedTrack]?.firstOrNull()
                timeline.selectedTrack = selectedTrack
                timeline.selectedKey = selectedKey
                refreshKeyControls(); refreshExtraControls()
                timeline.invalidate()
            }
            modeGui = true; refreshMode()
        }
        assBtn.setOnClickListener {
            if (modeGui && guiDirty)
                templateEt.setText(guiState.toTemplate())
            modeGui = false; refreshMode(); validate()
        }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rounded(this@MainActivity, Ui.CARD, 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16) }
            addView(guiBtn, LinearLayout.LayoutParams(0, dp(48), 1f)
                .apply { rightMargin = dp(4) })
            addView(assBtn, LinearLayout.LayoutParams(0, dp(48), 1f))
        }

        templateEt.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = validate()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val nameCard = cardBox(0).apply {
            addView(sectionLabel(L.customEffectName))
            addView(nameEt)
        }
        val previewCard = cardBox().apply {
            addView(sectionLabel(L.preview))
            addView(preview); addView(scrub); addView(playRow)
        }
        layout.addView(nameCard)
        if (Responsive.isWide(this)) {
            // Tablet/TV editor: preview beside timeline/ASS editor.
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = dp(16) }
                addView(previewCard)
            }
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
                addView(modeRow); addView(guiContainer); addView(assContainer)
            }
            layout.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left); addView(right)
            })
        } else {
            layout.addView(previewCard)
            layout.addView(modeRow); layout.addView(guiContainer)
            layout.addView(assContainer)
        }
        val fileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16) }
        }
        fileRow.addView(Button(this).apply {
            text = L.importTemplate; isAllCaps = false; textSize = 14f
            setTextColor(Ui.TEXT)
            background = Ui.rounded(this@MainActivity, Ui.CARD, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                .apply { rightMargin = dp(8) }
            setOnClickListener {
                // Import lands in ASS mode so GUI edits cannot overwrite it.
                modeGui = false; guiDirty = false; refreshMode()
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                }
                try { startActivityForResult(i, 43) } catch (e: Exception) {}
            }
        })
        fileRow.addView(Button(this).apply {
            text = L.exportTemplate; isAllCaps = false; textSize = 14f
            setTextColor(Ui.TEXT)
            background = Ui.rounded(this@MainActivity, Ui.CARD, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            setOnClickListener {
                if (modeGui && guiDirty)
                    templateEt.setText(guiState.toTemplate())
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, nameEt.text.toString())
                    putExtra(Intent.EXTRA_TEXT, templateEt.text.toString())
                }
                try {
                    startActivity(Intent.createChooser(share, L.exportTemplate))
                } catch (e: Exception) {}
            }
        })
        layout.addView(fileRow)
        refreshKeyControls(); refreshExtraControls(); refreshMode(); validate()
        setPlayhead(0)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                if (page != Page.CUSTOM_EFFECT) return
                if (playing) {
                    var next = playheadMs + 33
                    if (next > KeyframeEffectState.DURATION_MS) {
                        if (loopPlayback) next = 0
                        else {
                            next = KeyframeEffectState.DURATION_MS
                            playing = false; playBtn.text = "▶"
                            playBtn.contentDescription = L.play
                        }
                    }
                    setPlayhead(next)
                }
                handler.postDelayed(this, 33L)
            }
        }
        editorHandler = handler; editorTick = tick
        handler.post(tick)

        fun saveEffect() {
            val name = nameEt.text.toString().trim()
                .ifBlank { L.customEffects }
            val template = if (modeGui && guiDirty)
                guiState.toTemplate()
            else templateEt.text.toString().trim()
            val effects = CustomEffects.load(prefs).toMutableList()
            val id = existing?.id?.ifBlank { null }
                ?: "u" + System.currentTimeMillis().toString(36)
            val saved = CustomEffect(id, name, template)
            val idx = effects.indexOfFirst { it.id == id }
            if (idx >= 0) effects[idx] = saved else effects.add(saved)
            CustomEffects.save(prefs, effects)
            prefs.effect = saved.effectId
            Toast.makeText(this, L.customEffectSaved,
                Toast.LENGTH_SHORT).show()
            showPage(Page.APPEARANCE)
        }

        // Fixed header: back, title, Save. Content scrolls below it.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(16), dp(20), dp(12))
            setBackgroundColor(Ui.BG)
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 32f; setTextColor(Ui.ACCENT_TEXT)
            gravity = Gravity.CENTER
            isClickable = true; isFocusable = true
            contentDescription = L.back
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { onBackPressed() }
        })
        header.addView(TextView(this).apply {
            text = if (existing == null || existing.id.isBlank() ||
                CustomEffects.load(prefs).none { it.id == existing.id })
                L.createCustomEffect else L.editCustomEffect
            textSize = 21f; setTextColor(Ui.TEXT); isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = android.graphics.Typeface.create(
                "sans-serif", android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(4); rightMargin = dp(12) }
        })
        header.addView(Button(this).apply {
            text = L.save; isAllCaps = false; textSize = 15f
            setTextColor(Ui.TEXT)
            background = Ui.rounded(this@MainActivity, Ui.ACCENT, 14)
            minimumWidth = dp(76)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
            setOnClickListener { saveEffect() }
        })
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(header)
            addView(View(this@MainActivity).apply {
                setBackgroundColor(0xFF38383A.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1)
            })
            addView(ScrollView(this@MainActivity).apply {
                setBackgroundColor(Ui.BG)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                val maxW = Responsive.contentMaxWidthDp(this@MainActivity)
                if (maxW == Int.MAX_VALUE) addView(layout) else {
                    layout.layoutParams = LinearLayout.LayoutParams(
                        dp(minOf(maxW,
                            Responsive.widthDp(this@MainActivity))),
                        ViewGroup.LayoutParams.WRAP_CONTENT)
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(layout)
                    })
                }
            })
        }
    }

    /**
     * ASS syntax highlighting, live while typing: override tags, numbers,
     * &H colour literals, braces/parentheses, comments, and unknown tags
     * or unclosed braces underlined as errors.
     */
    private fun highlightAss(edit: EditText) {
        val text = edit.text ?: return
        val s = text.toString()
        for (span in text.getSpans(0, s.length, Any::class.java)) {
            if (span is android.text.style.ForegroundColorSpan ||
                span is android.text.style.UnderlineSpan ||
                span is android.text.style.StyleSpan)
                text.removeSpan(span)
        }
        fun color(start: Int, end: Int, c: Int) {
            if (start < end && end <= s.length) text.setSpan(
                android.text.style.ForegroundColorSpan(c), start, end,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val tagColor = 0xFFFF6482.toInt()
        val numberColor = 0xFFFFB86B.toInt()
        val colorLiteral = 0xFF7EE8FA.toInt()
        val braceColor = 0xFFC7C7CC.toInt()
        val commentColor = 0xFF8E8E93.toInt()
        val errorColor = 0xFFFF453A.toInt()
        val known = setOf("alpha", "fade", "fscx", "fscy", "move", "bord",
            "shad", "blur", "fad", "frz", "pos", "kf", "ko", "fn", "fs",
            "be", "fr", "1c", "2c", "3c", "4c", "1a", "2a", "3a", "4a",
            "k", "b", "i", "c", "t")
        var i = 0
        var braceDepth = 0
        while (i < s.length) {
            val ch = s[i]
            when {
                // Comment: ';' or 'Comment:' to end of line.
                ch == ';' || s.startsWith("Comment:", i) -> {
                    var end = s.indexOf('\n', i)
                    if (end < 0) end = s.length
                    color(i, end, commentColor)
                    text.setSpan(android.text.style.StyleSpan(
                        android.graphics.Typeface.ITALIC), i, end,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end
                }
                ch == '{' || ch == '}' -> {
                    braceDepth += if (ch == '{') 1 else -1
                    color(i, i + 1,
                        if (braceDepth < 0) errorColor else braceColor)
                    if (braceDepth < 0) braceDepth = 0
                    i++
                }
                ch == '(' || ch == ')' -> { color(i, i + 1, 0xFFBF5AF2.toInt()); i++ }
                ch == '\\' -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isLetter() || s[j].isDigit())) j++
                    val tag = s.substring(i + 1, j).lowercase()
                    val isKnown = known.any { tag == it ||
                        (tag.startsWith(it) && tag.length > it.length &&
                            !tag[it.length].isLetter()) }
                    color(i, j, if (isKnown) tagColor else errorColor)
                    if (!isKnown && tag.isNotEmpty()) text.setSpan(
                        android.text.style.UnderlineSpan(), i, j,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j
                }
                ch == '&' && i + 1 < s.length &&
                    (s[i + 1] == 'H' || s[i + 1] == 'h') -> {
                    var j = i + 2
                    while (j < s.length &&
                        (s[j].isDigit() || s[j] in 'a'..'f' || s[j] in 'A'..'F')) j++
                    if (j < s.length && s[j] == '&') j++
                    color(i, j, colorLiteral); i = j
                }
                ch.isDigit() || (ch == '-' && i + 1 < s.length &&
                    s[i + 1].isDigit()) -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isDigit() || s[j] == '.')) j++
                    color(i, j, numberColor); i = j
                }
                else -> i++
            }
        }
        if (braceDepth > 0) {
            val open = s.lastIndexOf('{')
            if (open >= 0) {
                color(open, open + 1, errorColor)
                text.setSpan(android.text.style.UnderlineSpan(), open,
                    open + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun showColorPicker(title: String, initial: Int, onPick: (Int) -> Unit) {
        var r = Color.red(initial); var g = Color.green(initial); var b = Color.blue(initial)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        val preview = TextView(this).apply {
            text = "Aa"; textSize = 28f; gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
        }
        val hexEt = EditText(this).apply {
            setText(String.format("#%06X", initial and 0xFFFFFF))
        }
        fun upd() {
            val c = Color.rgb(r, g, b)
            preview.setTextColor(c)
            if (!hexEt.hasFocus()) hexEt.setText(String.format("#%06X", c and 0xFFFFFF))
        }
        fun slider(name: String, value: Int, onChange: (Int) -> Unit) {
            layout.addView(TextView(this).apply { text = name })
            layout.addView(SeekBar(this).apply {
                max = 255; progress = value
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, pr: Int, u: Boolean) {
                        onChange(pr); upd()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
        layout.addView(preview)
        slider(L.red, r) { r = it }; slider(L.green, g) { g = it }; slider(L.blue, b) { b = it }
        layout.addView(hexEt); upd()
        AlertDialog.Builder(this).setTitle(title).setView(layout)
            .setPositiveButton(L.use) { _, _ ->
                val hex = hexEt.text.toString().trim()
                val parsed = try {
                    Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
                } catch (e: Exception) { null }
                onPick(parsed ?: Color.rgb(r, g, b))
            }
            .setNegativeButton(L.cancel, null).show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 43 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val text = contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                } ?: return
                // .ass file: take override blocks from Dialogue lines;
                // plain .txt template is used as-is.
                // Manual {...} block scan: escaped-brace regex is
                // rejected by Android's ICU regex engine.
                val found = mutableListOf<String>()
                var scan = 0
                while (scan < text.length && found.size < 4) {
                    val open = text.indexOf('{', scan)
                    if (open < 0) break
                    val close = text.indexOf('}', open)
                    if (close < 0) break
                    val block = text.substring(open, close + 1)
                    if (block !in found) found.add(block)
                    scan = close + 1
                }
                val blocks = found.joinToString("")
                pendingTemplateEt?.setText(blocks.ifBlank { text.trim() })
            } catch (e: Exception) { /* import best effort */ }
            return
        }
        if (requestCode == 42 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val dest = File(filesDir, "custom_font")
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                } ?: throw Exception(L.invalidFont)
                if (FontUtil.safeTypeface(dest) == null) throw Exception(L.invalidFont)
                prefs.customFontPath = dest.absolutePath
                prefs.googleFontPath = ""; prefs.googleFontBoldPath = ""
                prefs.fontFamily = "Custom (file)"
                try {
                    startService(Intent(this, OverlayService::class.java)
                        .setAction(OverlayService.ACTION_FONT_CHANGED))
                } catch (t: Throwable) { /* overlay not running */ }
                Toast.makeText(this, "Custom ${L.fontInstalled}", Toast.LENGTH_SHORT).show()
                showPage(Page.FONT)
            } catch (e: Exception) {
                Toast.makeText(this, "${L.invalidFont} ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val enabled = Settings.Secure.getString(contentResolver,
            "enabled_notification_listeners") ?: ""
        val notif = enabled.contains(
            ComponentName(this, MediaListener::class.java).flattenToString())
        statusTv?.text =
            "${L.overlayPerm}: ${if (overlay) L.granted else L.notGranted}\n" +
            "${L.notifAccess}: ${if (notif) L.granted else L.notGranted}" +
            if (OverlayService.nowTitle.isNotBlank())
                "\n${OverlayService.nowTitle} — ${OverlayService.nowArtist}" +
                if (OverlayService.providerName.isNotBlank())
                    " (${OverlayService.providerName})" else ""
            else ""
    }

    private fun refreshDiagnostics() {
        try {
            val overlay = Settings.canDrawOverlays(this)
            val enabled = Settings.Secure.getString(contentResolver,
                "enabled_notification_listeners") ?: ""
            val notif = enabled.contains(
                ComponentName(this, MediaListener::class.java).flattenToString())
            val nm = getSystemService(android.app.NotificationManager::class.java)
            val ch = nm.getNotificationChannel("lyrics_aod_v3")
            val saver = Settings.Secure.getString(contentResolver,
                "screensaver_components") ?: ""
            LyricsState.restore(this)
            val last = if (LyricsState.updatedAt > 0)
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                    .format(java.util.Date(LyricsState.updatedAt)) else "-"
            val fsi = if (Build.VERSION.SDK_INT >= 34) nm.canUseFullScreenIntent() else true
            diagTv?.text =
                "${L.overlayPerm}: ${if (overlay) "✓" else "✗"}\n" +
                "${L.notifAccess}: ${if (notif) "✓" else "✗"}\n" +
                "Channel: ${ch?.importance ?: "-"}\n" +
                "Screensaver: ${if (saver.contains(packageName)) "✓" else "✗"}\n" +
                "Full-screen intent: ${if (fsi) "✓" else "✗"}\n" +
                "AOD auto: ${if (prefs.aodAuto) "on" else "off"}\n" +
                "State: $last\n" +
                PerfStats.summary() + "\n\n" +
                if (prefs.logEnabled) AodLog.read(this, logCategory) else L.logDisabled
        } catch (e: Exception) { /* diagnostics best effort */ }
    }

    override fun onResume() {
        super.onResume()
        AmbientVisibility.ownAppResumed()
        refreshStatus()
        if (page == Page.DEBUG) refreshDiagnostics()
        fontCurrentTv?.text = "${L.selectedFont}: ${prefs.fontFamily}"
        previewTv?.typeface = FontUtil.bold(prefs)
        if (page == Page.LYRICS) startEffectPreviews()
    }

    override fun onPause() {
        stopEffectPreviews()
        AmbientVisibility.ownAppPaused()
        super.onPause()
    }
}

