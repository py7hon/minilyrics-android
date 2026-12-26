package com.iqbalrifai.minilyrics

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * UI strings follow the system language: Indonesian for id/in locales,
 * English otherwise. Plain labels only, no marketing copy.
 */
object L {
    private val id: Boolean
        get() = Locale.getDefault().language.lowercase() in setOf("id", "in")
    val isIndonesian: Boolean get() = id
    private fun s(idText: String, enText: String) = if (id) idText else enText

    val appName get() = "Minilyrics"
    val tagline get() = s("Lirik tersinkron di atas aplikasi lain dan di layar kunci.",
        "Synced lyrics over other apps and on the lock screen.")
    val permissions get() = s("Izin", "Permissions")
    val overlayPerm get() = s("Tampil di atas aplikasi lain", "Display over other apps")
    val notifAccess get() = s("Akses notifikasi (deteksi lagu)", "Notification access (song detection)")
    val granted get() = s("Diizinkan", "Allowed")
    val notGranted get() = s("Belum diizinkan", "Not allowed")
    val overlay get() = "Overlay"
    val startOverlay get() = s("Mulai overlay", "Start overlay")
    val lockOverlay get() = s("Kunci (klik-tembus)", "Lock (click-through)")
    val unlockOverlay get() = s("Buka kunci", "Unlock")
    val stopOverlay get() = s("Tutup overlay", "Close overlay")
    val overlayActive get() = s("Overlay aktif. Geser dari area lirik.", "Overlay on. Drag by the lyrics.")
    val hideOverlayInOwnApp get() = s(
        "Sembunyikan overlay di aplikasi Minilyrics",
        "Hide overlay in Minilyrics app")
    val giveOverlayFirst get() = s("Berikan izin overlay dulu.", "Allow overlay permission first.")
    val lyrics get() = s("Lirik", "Lyrics")
    val effect get() = s("Efek karaoke", "Karaoke effect")
    /** Human-readable effect name in the system language. */
    fun effectLabel(effect: String): String = when (effect) {
        "star_bounce" -> s("Bintang Memantul", "Bouncing Star")
        "zoom" -> "Zoom"
        "pulse" -> s("Denyut", "Pulse")
        "wave" -> s("Gelombang", "Wave")
        "bounce" -> s("Memantul", "Bounce")
        "slide" -> s("Geser", "Slide")
        "rise" -> s("Naik", "Rise")
        "tilt" -> s("Miring", "Tilt")
        "stretch" -> s("Melar", "Stretch")
        "shake" -> s("Goyang", "Shake")
        "shimmer" -> s("Kilau", "Shimmer")
        "neon" -> "Neon"
        "float" -> s("Melayang", "Float")
        "pop" -> "Pop"
        "fade" -> "Fade Apple Music"
        "sweep" -> s("Sapuan", "Sweep")
        "glow" -> s("Bersinar", "Glow")
        "none" -> s("Tanpa Efek", "No Effect")
        "rainbow" -> s("Pelangi", "Rainbow")
        "glitch" -> "Glitch"
        "typewriter" -> s("Mesin Ketik", "Typewriter")
        "neon_pulse" -> s("Neon Berdenyut", "Neon Pulse")
        "fire" -> s("Api", "Fire")
        "ice" -> s("Es", "Ice")
        "bounce_word" -> s("Kata Memantul", "Bouncing Word")
        "elastic" -> s("Elastis", "Elastic")
        "spin" -> s("Berputar", "Spin")
        "blur_focus" -> s("Blur Fokus", "Blur Focus")
        "underline_sweep" -> s("Garis Bawah", "Underline")
        "highlight_box" -> s("Kotak Sorot", "Highlight Box")
        "karaoke_jadul" -> s("Karaoke Jadul", "Retro Karaoke")
        "code_syntax" -> s("Ngoding (Syntax)", "Code Syntax")
        else -> effect
    }
    val offset get() = "Offset"
    val offsetHint get() = s("positif = lirik tampil lebih awal",
        "positive = lyrics shown earlier")
    val offsetGlobalScope get() = s(
        "Global (belum ada pemutar terdeteksi, jadi ini fallback semua pemutar)",
        "Global (no player detected yet, so this is every player's fallback)")
    fun offsetPlayerScope(pkg: String, globalMs: Long) = s(
        "Pemutar: $pkg (fallback global $globalMs ms)",
        "Player: $pkg (global fallback $globalMs ms)")
    val offsetUseGlobal get() = s("Pakai global", "Use global")
    val offsetReset get() = s("Reset 0", "Reset 0")
    val fontSize get() = s("Ukuran font", "Font size")
    val translit get() = s("Transliterasi (romaji/romaja/pinyin)", "Transliteration (romaji/romaja/pinyin)")
    val translation get() = s("Terjemahan lirik", "Lyric translation")
    val translationLang get() = s("Bahasa terjemahan", "Translation language")
    val instrumental get() = s("Teks instrumental", "Instrumental text")
    val instrumentalOff get() = s("Mati", "Off")
    val instrumentalNote get() = s("Note (♪)", "Note (♪)")
    val instrumentalDots get() = s("Titik (•••)", "Dots (•••)")
    val customEffects get() = s("Efek custom (KaraFX/ASS)", "Custom effects (KaraFX/ASS)")
    val createCustomEffect get() = s("Buat efek custom", "Create custom effect")
    val editCustomEffect get() = s("Edit efek custom", "Edit custom effect")
    val customEffectName get() = s("Nama efek", "Effect name")
    val customEffectTemplate get() = s("Template ASS", "ASS template")
    val customEffectHelp get() = s(
        "Template diterapkan ke tiap kata aktif. Tag didukung: \\k \\kf \\ko, " +
        "\\fad \\fade, \\t(...), \\fscx \\fscy, \\frz, \\move, \\pos, " +
        "\\1c \\2c \\3c, \\alpha, \\bord, \\shad, \\blur, \\b, \\i, \\fn, \\fs. " +
        "Tag lain diabaikan. Contoh: {\\fad(200,200)\\t(0,300,\\fscx120\\fscy120)\\1c&H00FFFF&}",
        "Template applies to each active word. Supported tags: \\k \\kf \\ko, " +
        "\\fad \\fade, \\t(...), \\fscx \\fscy, \\frz, \\move, \\pos, " +
        "\\1c \\2c \\3c, \\alpha, \\bord, \\shad, \\blur, \\b, \\i, \\fn, \\fs. " +
        "Other tags are ignored. Example: {\\fad(200,200)\\t(0,300,\\fscx120\\fscy120)\\1c&H00FFFF&}")
    val importTemplate get() = s("Import .ass/.txt", "Import .ass/.txt")
    val exportTemplate get() = s("Export / bagikan", "Export / share")
    val delete get() = s("Hapus", "Delete")
    val save get() = s("Simpan", "Save")
    val customEffectSaved get() = s("Efek custom tersimpan", "Custom effect saved")
    val systemLang get() = s("Sistem", "System")
    val appearance get() = s("Tampilan", "Appearance")
    val theme get() = s("Tema", "Theme")
    val showCard get() = s("Kartu latar", "Background card")
    val opacity get() = s("Opasitas overlay", "Overlay opacity")
    val customColors get() = s("Warna custom", "Custom colours")
    val customNote get() = s("Memilih warna mengaktifkan tema Custom.", "Picking a colour switches to the Custom theme.")
    val colorActive get() = s("Aktif", "Active")
    val colorKaraoke get() = "Karaoke"
    val colorSide get() = s("Samping", "Side")
    val colorSub get() = s("Sub (transliterasi/terjemahan)", "Sub (transliteration/translation)")
    val colorCard get() = s("Kartu latar", "Background card")
    val vocalColors get() = s("Warna vokal", "Vocal colours")
    val colorSolo get() = s("Solo / penyanyi 1", "Solo / singer 1")
    val colorDuet get() = s("Duet penyanyi 2", "Duet singer 2")
    val colorGroup get() = s("Grup", "Group")
    val font get() = "Font"
    val selectedFont get() = s("Terpilih", "Selected")
    val googleFonts get() = "Google Fonts"
    val googleFontsSub get() = s("Katalog live dengan preview. Ketuk font untuk memakai di overlay dan AOD.",
        "Live catalogue with previews. Tap a font to use it in the overlay and AOD.")
    val systemFont get() = s("Font sistem", "System font")
    val importFont get() = s("Import font (.ttf/.otf)", "Import font (.ttf/.otf)")
    val preview get() = s("Pratinjau", "Preview")
    val aod get() = s("Layar kunci / AOD", "Lock screen / AOD")
    val carMode get() = s("Mode mobil", "Car mode")
    val carFullscreen get() = s("Layar penuh mobil", "Car fullscreen")
    val openFullscreen get() = s("Buka lirik layar penuh", "Open fullscreen lyrics")
    val carNote get() = s(
        "Mobil tidak punya AOD: lirik layar penuh dibuka manual dan overlay tetap bisa dipakai. Pemicu AOD otomatis/layar kunci dimatikan di mode mobil.",
        "Cars have no AOD: fullscreen lyrics open manually and the overlay still works. Automatic AOD/lock-screen triggers are off in car mode.")
    val testAod get() = s("Tes AOD sekarang", "Test AOD now")
    val aodAuto get() = s("Otomatis saat layar mati", "Automatic when screen turns off")
    val aodWake get() = s("Tampil saat bangun ke layar kunci", "Show when waking to lock screen")
    val aodMode get() = s("Mode lirik AOD", "AOD lyric mode")
    val aodFull get() = s("Full", "Full")
    val aodCompact get() = s("Ringkas", "Compact")
    val aodFullNote get() = s("Semua baris, scroll otomatis. Ketuk baris untuk lompat.",
        "All lines, auto-scroll. Tap a line to jump.")
    val aodCompactNote get() = s("Baris sebelum, aktif, dan sesudah.", "Previous, active, and next line.")
    val aodCover get() = s("Cover album", "Album cover")
    val aodSongInfo get() = s("Info lagu (judul/artis/album)", "Song info (title/artist/album)")
    val aodBlur get() = s("Latar blur dari cover", "Blurred cover background")
    val aodBrightness get() = s("Kecerahan AOD", "AOD brightness")
    val aodNote get() = s(
        "AOD asli dikontrol sistem dan hanya menampilkan jam serta ikon notifikasi. " +
        "Mode ini menampilkan lirik di atas layar kunci saat layar mati.",
        "The system AOD only shows the clock and notification icons. " +
        "This mode shows lyrics over the lock screen when the screen turns off.")
    val accessibilityNote get() = s(
        "Tombol aksesibilitas melayang adalah overlay sistem. Matikan di " +
        "Pengaturan > Aksesibilitas > Tombol aksesibilitas.",
        "The floating accessibility button is a system overlay. Turn it off in " +
        "Settings > Accessibility > Accessibility button.")
    val notifSettings get() = s("Pengaturan notifikasi", "Notification settings")
    val channelSettings get() = s("Channel notifikasi lirik", "Lyric notification channel")
    val lockSettings get() = s("Pengaturan layar kunci", "Lock screen settings")
    val saverSettings get() = s("Pengaturan screen saver", "Screen saver settings")
    val fsiSettings get() = s("Notifikasi layar penuh (Android 14+)", "Full-screen notifications (Android 14+)")
    val options get() = s("Opsi lanjutan", "Advanced options")
    val providerOrder get() = s("Urutan provider (pisah koma)", "Provider order (comma-separated)")
    val saved get() = s("Tersimpan", "Saved")
    val noValidProvider get() = s("Tidak ada provider valid.", "No valid provider.")
    val diagnostics get() = s("Diagnostik AOD dan log", "AOD diagnostics and log")
    val enableLog get() = s("Aktifkan log", "Enable log")
    val clearLog get() = s("Hapus log", "Clear log")
    val copyLog get() = s("Salin log", "Copy log")
    fun copyLogCategory(category: String) = if (category == "All")
        s("Salin log (semua)", "Copy log (all)")
        else s("Salin log terfilter ($category)",
            "Copy filtered log ($category)")
    fun logCategory(category: String) = when (category) {
        "All" -> s("Semua", "All")
        "System" -> s("Sistem", "System")
        else -> category
    }
    val providerFetching get() = s("Mengambil…", "Fetching…")
    val providerNotFound get() = s("Tidak ditemukan", "Not found")
    val providerError get() = s("Error", "Error")
    val rhythmTitle get() = s("Game ritme", "Rhythm game")
    val rhythmHint get() = s(
        "Ketuk jalur saat not menyentuh garis.",
        "Tap the lane when a note hits the line.")
    val rhythmScore get() = s("Skor", "Score")
    val rhythmCombo get() = s("Kombo", "Combo")
    val rhythmMiss get() = s("Meleset", "Miss")
    val rhythmDemo get() = s("Pola demo", "Demo pattern")
    val rhythmRestart get() = s("Ketuk untuk main lagi", "Tap to play again")
    fun rhythmUnlockHint(remaining: Int) = s(
        "$remaining ketukan lagi…", "$remaining more taps…")
    val logCopied get() = s("Log disalin", "Log copied")
    val logDisabled get() = s("Log nonaktif. Aktifkan 'Aktifkan log' untuk mencatat diagnostik.",
        "Log is disabled. Turn on \"Enable log\" to record diagnostics.")
    val manualTest get() = s("Tes manual", "Manual test")
    val manualNote get() = s("Tanpa akses notifikasi: cari lagu, lirik jalan dengan timer internal.",
        "Without notification access: search a song, lyrics run on an internal timer.")
    val songTitle get() = s("Judul lagu", "Song title")
    val artist get() = s("Artis", "Artist")
    val playManual get() = s("Putar manual di overlay", "Play manually in overlay")
    val about get() = s("Tentang", "About")
    val version get() = s("Versi", "Version")
    val aboutDesc get() = s(
        "Minilyrics menampilkan lirik tersinkron untuk lagu yang sedang diputar, " +
        "sebagai overlay melayang dan di layar kunci. Lirik diambil dari provider " +
        "publik berdasarkan judul, artis, dan durasi lagu.",
        "Minilyrics shows synced lyrics for the song currently playing, as a " +
        "floating overlay and on the lock screen. Lyrics come from public " +
        "providers based on the song title, artist, and duration.")
    val openSource get() = s("Kredit open source", "Open source credits")
    val searchFont get() = s("Cari font", "Search fonts")
    val all get() = s("Semua", "All")
    val popular get() = s("Populer", "Popular")
    val sortPopular get() = s("Urut: Populer", "Sort: Popular")
    val sortName get() = s("Urut: Nama A–Z", "Sort: Name A–Z")
    val refresh get() = s("Muat ulang", "Refresh")
    val loadingCatalog get() = s("Memuat katalog Google Fonts…", "Loading Google Fonts catalogue…")
    val downloading get() = s("Mengunduh…", "Downloading…")
    val downloaded get() = s("Terunduh", "Downloaded")
    val tapFontUse get() = s("Ketuk font untuk memakai di overlay dan AOD.",
        "Tap a font to use it in the overlay and AOD.")
    val use get() = s("Pakai", "Use")
    val cancel get() = s("Batal", "Cancel")
    val red get() = s("Merah", "Red")
    val green get() = s("Hijau", "Green")
    val blue get() = s("Biru", "Blue")
    val invalidFont get() = s("Font tidak valid.", "Invalid font.")
    val fontInstalled get() = s("terpasang", "installed")
    val debug get() = s("Debug", "Debug")
    val debugNote get() = s("Tes manual, tes AOD, urutan provider, dan log diagnostik.",
        "Manual test, AOD test, provider order, and diagnostic log.")
    val privacy get() = s("Privasi", "Privacy")
    val privacyNote get() = s(
        "Judul, artis, album, dan durasi lagu dikirim ke provider lirik untuk " +
        "mencari lirik. Tidak ada akun. Lirik dan font di-cache di perangkat.",
        "Song title, artist, album, and duration are sent to lyric providers " +
        "to find lyrics. No account. Lyrics and fonts are cached on device.")
    val buildLabel get() = "Build"
    val updateTitle get() = s("Pembaruan", "Update")
    val checkUpdate get() = s("Periksa pembaruan", "Check for updates")
    val checkingUpdate get() = s("Memeriksa pembaruan…", "Checking for updates…")
    val upToDate get() = s("Kamu sudah memakai versi terbaru.",
        "You're on the latest version.")
    fun updateAvailable(version: String, size: String) = s(
        "Versi baru $version tersedia ($size). Pembaruan ini langsung dari GitHub dan melewati pemeriksaan toko aplikasi (IzzyOnDroid/F-Droid). Unduh dan pasang?",
        "New version $version is available ($size). This update comes straight from GitHub and skips the app-store checks (IzzyOnDroid/F-Droid). Download and install?")
    val updateDownloadInstall get() = s("Unduh & pasang", "Download & install")
    val updateLater get() = s("Nanti", "Later")
    val downloadingUpdate get() = s("Mengunduh pembaruan…", "Downloading update…")
    val updateDownloadFailed get() = s("Gagal mengunduh / memasang pembaruan.",
        "Failed to download / install the update.")
    val updateCheckFailed get() = s(
        "Tidak bisa memeriksa pembaruan. Cek koneksi internet.",
        "Couldn't check for updates. Check your internet connection.")
    val updateNeedInstallPerm get() = s(
        "Izinkan 'Instal aplikasi yang tidak dikenal' untuk Minilyrics, lalu coba lagi.",
        "Allow 'Install unknown apps' for Minilyrics, then try again.")
    val updateInstalling get() = s("Membuka pemasang sistem…",
        "Opening the system installer…")
    val autoUpdateCheck get() = s("Periksa pembaruan otomatis",
        "Check for updates automatically")
    val updateReady get() = s(
        "Pembaruan diambil dari GitHub Releases (py7hon/minilyrics-android) dan melewati pemeriksaan toko aplikasi. Pemeriksaan otomatis mati secara default — nyalakan hanya kalau kamu mau.",
        "Updates come from GitHub Releases (py7hon/minilyrics-android) and skip the app-store checks. Automatic checks are off by default — turn them on only if you want them.")
    val selected get() = s("Terpilih", "Selected")
    val settings get() = s("Pengaturan", "Settings")

    // Effect preview sample line, in the system language.
    val effectPreviewText get() = s("Bernyanyi bersama", "Sing along together")
    // Theme display names; internal preset names stay unchanged for prefs.
    fun themeLabel(name: String): String = when (name) {
        "Putih Bersih" -> s("Putih Bersih", "Clean White")
        "Monokrom" -> s("Monokrom", "Monochrome")
        else -> name
    }
    val waitingSong get() = s("Menunggu lagu…", "Waiting for a song…")
    val playSongForLyrics get() = s("Minilyrics ♪ Putar lagu untuk menampilkan lirik",
        "Minilyrics ♪ Play a song to show lyrics")
    val searchingLyrics get() = s("Mencari lirik…", "Searching for lyrics…")
    fun searchingLyricsFor(title: String) =
        s("Mencari lirik… $title", "Searching for lyrics… $title")
    val lyricsNotFound get() = s("Lirik tidak ditemukan", "Lyrics not found")
    val waitingSongCheckAccess get() = s(
        "Menunggu lagu… (cek izin Akses Notifikasi)",
        "Waiting for a song… (check Notification access)")
    val overlayStopped get() = s("Overlay berhenti", "Overlay stopped")
    val overlayPermMissing get() = s(
        "Izin tampil di atas aplikasi lain belum diberikan",
        "Display-over-other-apps permission not granted yet")
    val lockedToast get() = s(
        "Terkunci (klik-tembus). Buka kunci dari notifikasi/aplikasi.",
        "Locked (click-through). Unlock from the notification or app.")
    val unlockedToast get() = s("Kunci dibuka", "Unlocked")
    val notifEffectAction get() = s("Efek", "Effect")
    val notifLockAction get() = s("Kunci", "Lock")
    val notifUnlockAction get() = s("Buka kunci", "Unlock")
    val notifCloseAction get() = s("Tutup", "Close")
    val notifShareAction get() = s("Bagikan", "Share")
    val shareCard get() = s("Bagikan kartu lirik", "Share lyric card")
    val shareNoLyric get() = s(
        "Belum ada lirik yang jalan buat dibagikan",
        "No lyric is playing yet to share")
    val shareFailed get() = s(
        "Gagal membuat kartu lirik", "Could not create the lyric card")
    val sharePageTitle get() = s("Kartu lirik", "Lyric card")
    val shareThemeLabel get() = s("Tema", "Theme")
    val sharePickLyrics get() = s("Pilih lirik", "Pick lyrics")
    val sharePickNote get() = s(
        "Ketuk baris buat memilih, maksimal 6 baris",
        "Tap lines to select, up to 6 lines")
    val shareNow get() = s("Bagikan", "Share")
    val shareTranslit get() = s("Transliterasi", "Transliteration")
    fun shareThemeName(theme: String): String = when (theme) {
        "album" -> "Album"
        "dark" -> s("Gelap", "Dark")
        "light" -> s("Terang", "Light")
        "purple" -> s("Ungu", "Purple")
        "code" -> s("Ngoding", "Code")
        else -> theme
    }
    val lyricChannelName get() = s("Lirik (layar kunci / AOD)",
        "Lyrics (lock screen / AOD)")
    val lyricChannelDesc get() = s("Baris lirik saat ini di layar kunci / AOD",
        "Current lyric line on the lock screen / AOD")
    val aodChannelName get() = s("Mode AOD lirik (layar penuh)",
        "AOD lyric mode (full screen)")
    val aodChannelDesc get() = s(
        "Membuka lirik layar kunci saat layar mati dan musik diputar",
        "Opens lock-screen lyrics when the screen turns off and music is playing")
    val aodNotifTitle get() = s("Minilyrics ♪ Mode AOD", "Minilyrics ♪ AOD mode")
    val aodNotifText get() = s("Ketuk untuk lirik layar kunci",
        "Tap for lock-screen lyrics")
    val aodHintFull get() = s(
        "Geser untuk scroll • ketuk baris untuk lompat ke bagian itu • ✕ untuk menutup",
        "Scroll • tap a line to jump there • ✕ to close")
    val aodHintCompact get() = s("Ketuk di mana saja untuk menutup",
        "Tap anywhere to close")
    val perfNoData get() = s("AOD frame: belum ada data (buka Mode AOD dulu)",
        "AOD frame: no data yet (open AOD mode first)")
    fun perfSummary(avg: Double, p95: Double, max: Double, frames: Long) = s(
        "AOD frame draw: rata-rata %.2f ms, p95 %.2f ms, maks %.2f ms (%d frame)",
        "AOD frame draw: avg %.2f ms, p95 %.2f ms, max %.2f ms (%d frames)")
        .format(avg, p95, max, frames)
    // Google Fonts page + download status/errors.
    fun selectedFontHint(family: String) = s(
        "Font terpilih: $family — ketuk font di bawah untuk langsung memakai di overlay + AOD",
        "Selected font: $family — tap a font below to use it in the overlay + AOD")
    fun catalogDate(date: String) = s(" • katalog $date", " • catalogue $date")
    val refreshingCatalog get() = s("Memperbarui katalog dari Google Fonts…",
        "Refreshing the Google Fonts catalogue…")
    fun fontsCountCache(count: Int, date: String) = s(
        "$count font (cache)$date — memeriksa pembaruan…",
        "$count fonts (cached)$date — checking for updates…")
    fun fontsCount(shown: Int, total: Int, date: String) = s(
        "$shown dari $total font$date", "$shown of $total fonts$date")
    fun fontsCountLive(shown: Int, total: Int, date: String) = s(
        "$shown dari $total font (live dari Google Fonts)$date",
        "$shown of $total fonts (live from Google Fonts)$date")
    fun fontsCountOffline(shown: Int, total: Int, date: String) = s(
        "$shown dari $total font (offline, pakai cache)$date",
        "$shown of $total fonts (offline, using cache)$date")
    fun catalogFailed(error: String) = s(
        "Gagal memuat katalog ($error) — cek internet lalu ketuk ↻ Muat ulang",
        "Could not load the catalogue ($error) — check your connection, then tap ↻ Refresh")
    val waitFontDownload get() = s("Tunggu unduhan font selesai…",
        "Wait for the font download to finish…")
    fun downloadingFont(family: String) = s("Mengunduh font $family…",
        "Downloading font $family…")
    fun fontInstalledSize(family: String, kb: Long, bold: Boolean) = s(
        "Font $family terpasang ($kb KB${if (bold) " + bold" else ""}) — berlaku di overlay + AOD",
        "Font $family installed ($kb KB${if (bold) " + bold" else ""}) — applies to overlay + AOD")
    fun fontInstalledName(family: String) = s("Font $family terpasang",
        "Font $family installed")
    fun fontDownloadFailed(family: String, detail: String) = s(
        "Gagal unduh font $family: $detail", "Font $family download failed: $detail")
    fun fontDownloadFailedShort(family: String) = s("Gagal unduh font $family",
        "Font $family download failed")
    val fontDownloadInvalid get() = s("unduh/validasi gagal", "download/validation failed")
    fun fontInstallFailed(error: String) = s("Font gagal dipasang: $error",
        "Font could not be installed: $error")
    fun subsetsMeta(category: String, count: Int, names: String) =
        "$category • $count " + s("subset", "subsets") +
            if (names.isNotBlank()) " • $names" else ""
    fun downloadingFontKb(kb: Long) = s("Mengunduh font… $kb KB",
        "Downloading font… $kb KB")
    fun requestingFont(family: String) = s("Meminta font $family dari Google Fonts…",
        "Requesting font $family from Google Fonts…")
    fun cssNotTtf(code: Int) = s("css2 HTTP $code tapi bukan TTF (woff2?)",
        "css2 HTTP $code but not TTF (woff2?)")
    val cssFailed get() = s("css2 gagal", "css2 failed")
    val cssNoTtfUrl get() = s("css2 tidak memberi URL TTF", "css2 gave no TTF URL")
    fun fontInvalidSize(bytes: Long) = s("font ukuran tidak valid ($bytes bytes)",
        "invalid font size ($bytes bytes)")
    fun fontNotValidTtf(bytes: Long) = s("font bukan TTF/OTF valid ($bytes bytes)",
        "not a valid TTF/OTF font ($bytes bytes)")
    val fontDownloadFailedGeneric get() = s("unduh font gagal", "font download failed")
    // Custom effect examples + ASS parser messages.
    val exampleGoldPop get() = s("Contoh Pop Emas", "Example Gold Pop")
    val exampleNeonWipe get() = s("Contoh Sapuan Neon", "Example Neon Wipe")
    val exampleFloat get() = s("Contoh Melayang", "Example Float")
    val assUnclosedBrace get() = s("Kurung kurawal tidak tertutup",
        "Unclosed brace")
    val assNoTags get() = s("Tidak ada tag override {...}", "No override tags {...}")
    fun assUnclosed(tag: String) = s("\\$tag tidak tertutup", "Unclosed \\$tag")
    val assTransformNoTags get() = s("\\t tanpa tag", "\\t without tags")
    fun assInvalidValue(tag: String, params: String) =
        s("\\$tag: nilai tidak valid '$params'", "\\$tag: invalid value '$params'")
    fun assNeedsValues(tag: String, count: Int) =
        s("\\$tag butuh $count nilai", "\\$tag needs $count values")
    fun assInvalidColor(tag: String, params: String) =
        s("\\$tag: warna tidak valid '$params'", "\\$tag: invalid colour '$params'")
    fun assInvalidAlpha(tag: String, params: String) =
        s("\\$tag: alpha tidak valid '$params'", "\\$tag: invalid alpha '$params'")
    fun assIgnored(tag: String) = s("\\$tag diabaikan", "\\$tag ignored")
    // About credits.
    val creditMiniLyrics get() = s(
        "Lisensi MIT. Layout, konfigurasi, dan efek karaoke mengikuti versi Windows aslinya.",
        "MIT License. Layout, config, and karaoke effects follow the Windows original.")
    val creditMorphe get() = s(
        "GPLv3. Inspirasi daftar dan urutan provider; panggilan endpoint diimplementasikan ulang, tanpa menyalin kode.",
        "GPLv3. Provider list and order inspiration; endpoint calls reimplemented, no code copied.")
    val creditLrclib get() = s("Database lirik tersinkron.", "Synced lyrics database.")
    val creditProviders get() = s(
        "Provider lirik. Query mengirim judul lagu, artis, dan durasi.",
        "Lyrics providers. Queries send song title, artist, and duration.")
    val creditLicense get() = s(
        "Copyright (c) 2026 py7hon (Muhammad Iqbal Rifai). Teks lengkap di LICENSE; " +
        "kredit pihak ketiga di NOTICE, keduanya di repositori source.",
        "Copyright (c) 2026 py7hon (Muhammad Iqbal Rifai). Full text in LICENSE; " +
        "third-party credits in NOTICE, both in the source repository.")
    val creditGoogleFonts get() = s(
        "Font dengan lisensi SIL Open Font License atau Apache License 2.0, per keluarga.",
        "Fonts under SIL Open Font License or Apache License 2.0, per family.")
    // Diagnostic log lines (shown on the Debug page).
    val logAodDismissed get() = s("AOD ditutup user (dismissed sesi kunci ini)",
        "AOD closed by user (dismissed for this lock session)")
    val logScreenOffCloseAod get() = s("SCREEN_OFF saat AOD tampil -> tutup",
        "SCREEN_OFF while AOD showing -> close")
    val logCancelAutoOff get() = s("-> batal: Mode AOD otomatis mati",
        "-> cancelled: automatic AOD mode is off")
    val logCancelDismissed get() = s("-> batal: sudah ditutup di sesi kunci ini",
        "-> cancelled: already dismissed this lock session")
    val logCancelNoTrack get() = s("-> batal: tidak ada lagu terdeteksi",
        "-> cancelled: no song detected")
    val logCancelNotPlaying get() = s(
        "-> batal: tidak ada media yang sedang diputar",
        "-> cancelled: no media is playing")
    val logAodPlayerGone get() = s(
        "AOD tutup sendiri: player/session media sudah hilang",
        "AOD closing itself: media player/session is gone")
    val logDebounce get() = s("-> debounce launch", "-> launch debounce")
    fun logDirectLaunch(overlayOk: Boolean) = s(
        "-> startActivity langsung dipanggil (overlay=$overlayOk)",
        "-> direct startActivity called (overlay=$overlayOk)")
    fun logDirectLaunchFailed(error: String) = s(
        "-> startActivity gagal: $error", "-> startActivity failed: $error")
    fun logFsiPosted(canFsi: Boolean) = s("-> notifikasi FSI diposting (fsi=$canFsi)",
        "-> FSI notification posted (fsi=$canFsi)")
    fun logFsiFailed(error: String) = s("-> notifikasi FSI gagal: $error",
        "-> FSI notification failed: $error")
    val logSeekNoSession get() = s("Seek baris gagal: tidak ada MediaSession aktif",
        "Line seek failed: no active MediaSession")
    fun logSeekLine(ms: Long) = s("Seek ke baris ${ms}ms", "Seek to line ${ms}ms")
    fun logSeekError(error: String) = s("Seek baris error: $error",
        "Line seek error: $error")
    val logAodCreate get() = s("AodActivity onCreate (tampil di layar kunci)",
        "AodActivity onCreate (showing on lock screen)")
    val logAodNewIntent get() = s("AodActivity onNewIntent (launch ulang, singleTop)",
        "AodActivity onNewIntent (relaunch, singleTop)")
    val logAodBackIgnored get() = s(
        "AOD: tombol/gestur kembali diabaikan (ambient sistem)",
        "AOD: back button/gesture ignored (system ambient)")
    val logListenerConnected get() = s("MediaListener terhubung (receiver AOD aktif)",
        "MediaListener connected (AOD receiver active)")
    val logListenerDisconnected get() = s("MediaListener terputus",
        "MediaListener disconnected")
    fun logOverlayStarted(auto: Boolean) = s(
        "OverlayService mulai (receiver AOD aktif, auto=$auto)",
        "OverlayService started (AOD receiver active, auto=$auto)")
    fun logFontFailed(family: String, detail: String) = s(
        "Font $family gagal: $detail", "Font $family failed: $detail")
    fun logFontError(family: String, detail: String) = s(
        "Font $family error: $detail", "Font $family error: $detail")
    fun logSystemFontError(name: String, detail: String) = s(
        "Font sistem $name error: $detail", "System font $name error: $detail")
    fun catalogHttp(code: Int) = s("katalog HTTP $code", "catalogue HTTP $code")
    fun catalogTooSmall(bytes: Long) = s(
        "katalog terlalu kecil ($bytes bytes)", "catalogue too small ($bytes bytes)")
    val catalogEmpty get() = s("katalog kosong", "catalogue empty")
    fun catalogError(detail: String) = s("katalog $detail", "catalogue $detail")
    val catalogFailedGeneric get() = s("katalog gagal", "catalogue failed")
    // Custom-effect editor: GUI mode + ASS code mode.
    val timeline get() = s("Timeline", "Timeline")
    val effectSettings get() = s("Pengaturan efek", "Effect settings")
    val zoomIn get() = s("Perbesar timeline", "Zoom timeline in")
    val zoomOut get() = s("Perkecil timeline", "Zoom timeline out")
    val back get() = s("Kembali", "Back")
    val editorModeGui get() = "GUI"
    val editorModeAss get() = s("Kode ASS", "ASS code")
    val guiFadeIn get() = s("Fade masuk", "Fade in")
    val guiFadeOut get() = s("Fade keluar", "Fade out")
    val guiScaleStart get() = s("Skala awal", "Start scale")
    val guiScaleEnd get() = s("Skala akhir", "End scale")
    val guiRotation get() = s("Rotasi", "Rotation")
    val guiMoveX get() = s("Geser X", "Move X")
    val guiMoveY get() = s("Geser Y", "Move Y")
    val guiOpacity get() = s("Opasitas", "Opacity")
    val guiOutlineWidth get() = s("Lebar outline", "Outline width")
    val guiShadow get() = s("Bayangan", "Shadow")
    val guiBlur get() = s("Blur", "Blur")
    val guiBold get() = s("Tebal", "Bold")
    val guiItalic get() = s("Miring", "Italic")
    val guiSungColor get() = s("Warna dinyanyikan", "Sung colour")
    val guiUnsungColor get() = s("Warna belum dinyanyikan", "Unsung colour")
    val guiOutlineColor get() = s("Warna outline", "Outline colour")
    val guiKaraokeStyle get() = s("Gaya karaoke", "Karaoke style")
    val guiKaraokeNone get() = s("Tanpa karaoke", "No karaoke")
    val guiKaraokeFill get() = s("Isi karaoke", "Karaoke fill")
    val guiTransformDuration get() = s("Durasi transformasi", "Transform duration")
    val guiEasing get() = s("Easing", "Easing")
    val guiEaseLinear get() = s("Linear", "Linear")
    val guiEaseOut get() = s("Ease out (cepat lalu pelan)", "Ease out")
    val provider get() = s("Provider lirik", "Lyrics provider")
    val providerAuto get() = s("Otomatis", "Auto")
    val providerNote get() = s(
        "Lirik tidak sesuai? Ketuk provider untuk mengambil ulang lagu ini dari provider itu. Pilihan diingat per lagu.",
        "Wrong lyrics? Tap a provider to refetch this song from that provider. The choice is remembered per song.")
    fun providerStatus(song: String, provider: String) = s(
        "$song — provider: $provider", "$song — provider: $provider")
    val noSongPlaying get() = s("Tidak ada lagu yang diputar",
        "No song playing")
    val guiEaseInOut get() = s("Ease in-out", "Ease in-out")
    val trackOpacity get() = s("Opasitas", "Opacity")
    val trackScale get() = s("Skala", "Scale")
    val trackRotation get() = s("Rotasi", "Rotation")
    val trackPosX get() = s("Posisi X", "Position X")
    val trackPosY get() = s("Posisi Y", "Position Y")
    val trackColor get() = s("Warna", "Color")
    val trackOutline get() = s("Outline", "Outline")
    val trackBlurShadow get() = s("Blur/Bayangan", "Blur/Shadow")
    val addKeyframe get() = s("+ Keyframe", "+ Keyframe")
    val deleteKeyframe get() = s("Hapus keyframe", "Delete keyframe")
    val play get() = s("Putar", "Play")
    val pause get() = s("Jeda", "Pause")
    val loop get() = s("Ulang", "Loop")
    fun keyframeInfo(track: String, ms: Int) = "$track • " +
        String.format(java.util.Locale.US, "%.2fs", ms / 1000f)
    val guiEaseIn get() = s("Ease in (pelan lalu cepat)", "Ease in")
}

/** Shared settings UI pieces. Solid colours only, AA contrast on dark cards. */

/**
 * Width breakpoints for phone / tablet / TV, no extra dependencies.
 * Phone (<600dp smallest width): single column, unchanged.
 * Tablet (sw>=600dp): wider centered content, font grid, larger AOD type.
 * TV (leanback / television UI mode): widest centered content, D-pad
 * focus highlights, large AOD/overlay type.
 */
object Responsive {
    fun widthDp(ctx: Context): Int =
        ctx.resources.configuration.screenWidthDp.takeIf { it > 0 }
            ?: (ctx.resources.displayMetrics.widthPixels /
                ctx.resources.displayMetrics.density).toInt()
    fun smallestWidthDp(ctx: Context): Int =
        ctx.resources.configuration.smallestScreenWidthDp.takeIf { it > 0 }
            ?: minOf(widthDp(ctx),
                (ctx.resources.displayMetrics.heightPixels /
                    ctx.resources.displayMetrics.density).toInt())
    fun isTv(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            ctx.packageManager.hasSystemFeature(
                "android.software.leanback")
    fun isCar(ctx: Context): Boolean =
        ctx.getSharedPreferences("minilyrics", Context.MODE_PRIVATE)
            .getBoolean("car_mode", false) ||
        (ctx.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_CAR ||
            ctx.packageManager.hasSystemFeature(
                "android.hardware.type.automotive")
    fun isTablet(ctx: Context): Boolean =
        !isTv(ctx) && !isCar(ctx) && smallestWidthDp(ctx) >= 600
    fun isWide(ctx: Context): Boolean =
        isTv(ctx) || isCar(ctx) || widthDp(ctx) >= 840
    /** Centered content column cap; phone stays full width. */
    fun contentMaxWidthDp(ctx: Context): Int = when {
        isCar(ctx) -> 1000
        isTv(ctx) -> 1100
        smallestWidthDp(ctx) >= 840 -> 880
        smallestWidthDp(ctx) >= 600 -> 720
        else -> Int.MAX_VALUE
    }
    fun fontColumns(ctx: Context): Int = when {
        widthDp(ctx) >= 1100 -> 3
        widthDp(ctx) >= 600 -> 2
        else -> 1
    }
    /** AOD lyric column cap so lines do not stretch across a TV. */
    fun aodMaxWidthDp(ctx: Context): Int = when {
        isCar(ctx) -> 900
        isTv(ctx) -> 1100
        smallestWidthDp(ctx) >= 600 -> 760
        else -> 0 // no cap on phone
    }
    /** Minimum AOD/overlay lyric size on large screens. */
    fun lyricFontSp(ctx: Context, userSp: Int): Int = when {
        isCar(ctx) -> maxOf(userSp, 44)
        isTv(ctx) -> maxOf(userSp, 40)
        smallestWidthDp(ctx) >= 600 -> maxOf(userSp, 34)
        else -> userSp
    }
    /**
     * Visible D-pad focus: accent outline while focused, original
     * background restored on blur. Touch behaviour is unchanged.
     */
    fun focusHighlight(view: View, radiusDp: Int = 14) {
        val original = view.background
        view.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Ui.dp(v.context, radiusDp).toFloat()
                setColor(Ui.CARD2)
                setStroke(Ui.dp(v.context, 2), Ui.ACCENT_TEXT)
            } else original
        }
    }
}

object Ui {
    const val BG = 0xFF000000.toInt()
    const val CARD = 0xFF1C1C1E.toInt()
    const val CARD2 = 0xFF2C2C2E.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val SECONDARY = 0xFFC7C7CC.toInt() // >7:1 on CARD
    const val ACCENT = 0xFFD7002E.toInt()    // white text on it passes AA
    const val ACCENT_TEXT = 0xFFFF6482.toInt() // >4.5:1 on black/card

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(ctx: Context, color: Int, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setColor(color)
        }

    fun sectionTitle(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase(Locale.getDefault())
        textSize = 13f; setTextColor(SECONDARY)
        letterSpacing = 0.06f
        setPadding(dp(ctx, 4), dp(ctx, 22), dp(ctx, 4), dp(ctx, 8))
    }

    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(ctx, CARD)
        setPadding(dp(ctx, 16), dp(ctx, 6), dp(ctx, 16), dp(ctx, 6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    fun divider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(0xFF38383A.toInt())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(ctx, 6); bottomMargin = dp(ctx, 6)
        }
    }

    fun row(ctx: Context, label: String, value: String? = null,
            onClick: (() -> Unit)? = null): LinearLayout {
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, if (Responsive.isCar(ctx)) 64 else 52)
            if (onClick != null) {
                isClickable = true; isFocusable = true
                Responsive.focusHighlight(this)
                setOnClickListener { onClick() }
            }
        }
        r.addView(TextView(ctx).apply {
            text = label
            textSize = if (Responsive.isCar(ctx)) 19f else 16f
            setTextColor(TEXT)
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (value != null) r.addView(TextView(ctx).apply {
            text = value; textSize = 15f; setTextColor(SECONDARY)
            gravity = Gravity.END
        })
        if (onClick != null) r.addView(TextView(ctx).apply {
            text = "  ›"; textSize = 18f; setTextColor(SECONDARY)
        })
        return r
    }

    fun primaryButton(ctx: Context, text: String, onClick: () -> Unit): Button =
        Button(ctx).apply {
            this.text = text; textSize = 16f; isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(ctx, ACCENT, 14)
            minimumHeight = dp(ctx, if (Responsive.isCar(ctx)) 64 else 52)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ctx, 8); bottomMargin = dp(ctx, 8) }
            Responsive.focusHighlight(this)
            setOnClickListener { onClick() }
        }

    fun secondaryButton(ctx: Context, text: String, onClick: () -> Unit): Button =
        Button(ctx).apply {
            this.text = text; textSize = 15f; isAllCaps = false
            setTextColor(TEXT)
            background = rounded(ctx, CARD2, 14)
            minimumHeight = dp(ctx, if (Responsive.isCar(ctx)) 60 else 48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ctx, 6); bottomMargin = dp(ctx, 6) }
            Responsive.focusHighlight(this)
            setOnClickListener { onClick() }
        }

    fun note(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text; textSize = 13f; setTextColor(SECONDARY)
        setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6))
        setLineSpacing(0f, 1.25f)
    }
}
