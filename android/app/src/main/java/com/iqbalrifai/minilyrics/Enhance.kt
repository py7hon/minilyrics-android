package com.iqbalrifai.minilyrics

import android.content.Context
import android.graphics.Typeface
import org.json.JSONArray
import java.io.File
import java.util.Locale

/** Themes (preset + custom). Colors are ARGB ints. */
data class ThemeColors(val active: Int, val karaoke: Int, val side: Int,
                       val sub: Int, val backing: Int, val card: Int,
                       // Solo/duet/group colours, derived from the theme so
                       // every preset distinguishes them; Custom overrides.
                       val voice1: Int = karaoke,
                       val voice2: Int = backing,
                       val group: Int = sub) {
    fun voiceColor(vocalType: Int): Int = when (vocalType) {
        VocalType.DUET_2 -> voice2
        VocalType.GROUP -> group
        else -> voice1 // solo and duet singer 1
    }
}

object Themes {
    val NAMES = listOf("Catppuccin Mocha", "Putih Bersih", "Neon", "Sunset",
        "Ocean", "Monokrom",
        // v1.4 additions
        "Sakura", "Matcha", "Lavender", "Midnight Blue", "Crimson",
        "Gold Luxury", "Cyberpunk", "Pastel", "Forest", "Rose Quartz",
        "Custom")
    fun preset(name: String, prefs: Prefs): ThemeColors = when (name) {
        "Putih Bersih" -> ThemeColors(0xFFFFFFFF.toInt(), 0xFFFFD54F.toInt(),
            0xFFD0D0D0.toInt(), 0xFFE8E8E8.toInt(), 0xFFFFECB3.toInt(), 0xFF000000.toInt())
        "Neon" -> ThemeColors(0xFF00FFCC.toInt(), 0xFFFF00E5.toInt(),
            0xFF00B8A9.toInt(), 0xFF7CFFCB.toInt(), 0xFFFF7CF5.toInt(), 0xFF0A0A1A.toInt())
        "Sunset" -> ThemeColors(0xFFFFE8D6.toInt(), 0xFFFF7B54.toInt(),
            0xFFF2B8A0.toInt(), 0xFFFFD6BA.toInt(), 0xFFFFB26B.toInt(), 0xFF2D142C.toInt())
        "Ocean" -> ThemeColors(0xFFE0F7FA.toInt(), 0xFF29B6F6.toInt(),
            0xFF90CAF9.toInt(), 0xFFB3E5FC.toInt(), 0xFF80DEEA.toInt(), 0xFF062A3A.toInt())
        "Monokrom" -> ThemeColors(0xFFFFFFFF.toInt(), 0xFFBDBDBD.toInt(),
            0xFF9E9E9E.toInt(), 0xFFCCCCCC.toInt(), 0xFFE0E0E0.toInt(), 0xFF000000.toInt())
        "Sakura" -> ThemeColors(0xFFFFF0F5.toInt(), 0xFFFF6FA5.toInt(),
            0xFFF4A9C0.toInt(), 0xFFFFD1E3.toInt(), 0xFFFF9EC4.toInt(), 0xFF2B1220.toInt())
        "Matcha" -> ThemeColors(0xFFF1F8E9.toInt(), 0xFF9CCC65.toInt(),
            0xFFC5E1A5.toInt(), 0xFFDCEDC8.toInt(), 0xFFAED581.toInt(), 0xFF1B2A12.toInt())
        "Lavender" -> ThemeColors(0xFFF3EFFF.toInt(), 0xFFB388FF.toInt(),
            0xFFCEB8FF.toInt(), 0xFFE3D7FF.toInt(), 0xFFD1B3FF.toInt(), 0xFF1D1430.toInt())
        "Midnight Blue" -> ThemeColors(0xFFE3F2FD.toInt(), 0xFF448AFF.toInt(),
            0xFF82B1FF.toInt(), 0xFFBBDEFB.toInt(), 0xFF69A7FF.toInt(), 0xFF050D24.toInt())
        "Crimson" -> ThemeColors(0xFFFFEBEE.toInt(), 0xFFFF1744.toInt(),
            0xFFEF9A9A.toInt(), 0xFFFFCDD2.toInt(), 0xFFFF6E7A.toInt(), 0xFF2A050B.toInt())
        "Gold Luxury" -> ThemeColors(0xFFFFF8E1.toInt(), 0xFFFFC400.toInt(),
            0xFFFFE082.toInt(), 0xFFFFECB3.toInt(), 0xFFFFD54F.toInt(), 0xFF211806.toInt())
        "Cyberpunk" -> ThemeColors(0xFFFFFF00.toInt(), 0xFFFF007A.toInt(),
            0xFF00E5FF.toInt(), 0xFFB2FF59.toInt(), 0xFF00FFCC.toInt(), 0xFF0D0221.toInt())
        "Pastel" -> ThemeColors(0xFFFFFBF2.toInt(), 0xFFFFAB91.toInt(),
            0xFFB2DFDB.toInt(), 0xFFFFF9C4.toInt(), 0xFFFFCCBC.toInt(), 0xFF33302B.toInt())
        "Forest" -> ThemeColors(0xFFE8F5E9.toInt(), 0xFF66BB6A.toInt(),
            0xFFA5D6A7.toInt(), 0xFFC8E6C9.toInt(), 0xFF81C784.toInt(), 0xFF0B2013.toInt())
        "Rose Quartz" -> ThemeColors(0xFFFFF5F7.toInt(), 0xFFF48FB1.toInt(),
            0xFFF8BBD0.toInt(), 0xFFFCE4EC.toInt(), 0xFFF9A8C9.toInt(), 0xFF2E1420.toInt())
        "Custom" -> ThemeColors(prefs.customActive, prefs.customKaraoke, prefs.customSide,
            prefs.customSub, prefs.customBacking, prefs.customCard,
            prefs.customVoice1, prefs.customVoice2, prefs.customGroup)
        else -> ThemeColors(Config.ACTIVE, Config.KARAOKE, Config.SIDE,
            Config.SUB, Config.KARAOKE, Config.CARD_BG)
    }
}

object FontUtil {
    // Quick popular shortcuts only — the real catalog is fetched live in
    // FontBrowserActivity from fonts.google.com/metadata/fonts.
    val GOOGLE_FAMILIES = listOf("Inter", "Poppins", "Montserrat", "Roboto", "Open Sans",
        "Lato", "Playfair Display", "Merriweather", "JetBrains Mono", "Space Grotesk",
        "Noto Sans JP", "Noto Sans KR", "Noto Sans SC", "Pacifico", "Bebas Neue",
        "Oswald", "Raleway", "Nunito", "Quicksand", "Comfortaa", "Dancing Script")
    val FAMILIES = listOf("Sans", "Sans Light", "Serif", "Monospace", "Cursive") +
        GOOGLE_FAMILIES.map { "Google: $it" } + listOf("Custom (file)")
    fun slug(family: String): String =
        family.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
    fun googleFile(ctx: Context, family: String): File =
        File(File(ctx.filesDir, "google_fonts").apply { mkdirs() }, slug(family) + ".ttf")
    fun googleBoldFile(ctx: Context, family: String): File =
        File(File(ctx.filesDir, "google_fonts").apply { mkdirs() }, slug(family) + "_bold.ttf")
    fun previewFile(ctx: Context, family: String): File =
        File(File(ctx.cacheDir, "google_font_previews").apply { mkdirs() },
            slug(family) + "_preview.ttf")
    /**
     * Crash-safe typeface load: size cap (huge CJK/variable fonts can OOM or
     * crash native font parsing on some devices), sfnt magic check, and
     * catch Throwable (not just Exception). Returns null on any failure.
     */
    fun safeTypeface(f: File): Typeface? {
        return try {
            if (!f.exists() || f.length() < 1000 || f.length() > 16L * 1024 * 1024)
                return null
            val magic = ByteArray(4)
            f.inputStream().use { if (it.read(magic) < 4) return null }
            val tag = String(magic, Charsets.US_ASCII)
            val okMagic = magic.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
                tag == "OTTO" || tag == "true" || tag == "ttcf" || tag == "typ1"
            if (!okMagic) return null
            Typeface.createFromFile(f)
        } catch (t: Throwable) { null }
    }
    fun typeface(prefs: Prefs): Typeface {
        if (prefs.fontFamily.startsWith("Google:") && prefs.googleFontPath.isNotBlank()) {
            safeTypeface(File(prefs.googleFontPath))?.let { return it }
        }
        if (prefs.fontFamily == "Custom (file)" && prefs.customFontPath.isNotBlank()) {
            safeTypeface(File(prefs.customFontPath))?.let { return it }
        }
        return when (prefs.fontFamily) {
            "Serif" -> Typeface.create("serif", Typeface.NORMAL)
            "Monospace" -> Typeface.create("monospace", Typeface.NORMAL)
            "Cursive" -> Typeface.create("cursive", Typeface.NORMAL)
            "Sans Light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }
    fun bold(prefs: Prefs): Typeface {
        if (prefs.fontFamily.startsWith("Google:") && prefs.googleFontBoldPath.isNotBlank()) {
            safeTypeface(File(prefs.googleFontBoldPath))?.let { return it }
        }
        return Typeface.create(typeface(prefs), Typeface.BOLD)
    }
    fun boldItalic(prefs: Prefs): Typeface =
        Typeface.create(bold(prefs), Typeface.BOLD_ITALIC)
}

/**
 * Google Fonts on-demand download (no API key): css2 returns direct
 * fonts.gstatic.com TTF URLs when requested with a desktop UA. Downloaded
 * once on tap, cached in app storage, never bundled in the APK.
 * Fonts are OFL/Apache licensed (see README).
 */
object GoogleFonts {
    // Truncated/old UAs make css2 return TTF; a modern Chrome UA returns
    // woff2, which Android Typeface cannot load. Try several TTF UAs.
    private val UAS = listOf(
        "Mozilla/5.0 (X11; Linux x86_64)",
        "Mozilla/5.0 (Linux; U; Android 4.0.3; ko-kr; LG-L160L Build/IML74K) " +
            "AppleWebkit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30",
        "Dalvik/2.1.0 (Linux; U; Android 14)")
    @Volatile var lastError: String = ""
        private set

    private fun encFamily(family: String, plus: Boolean): String {
        val e = java.net.URLEncoder.encode(family, "UTF-8")
        return if (plus) e else e.replace("+", "%20")
    }

    /** css2 fetch with UA/encoding retries; records HTTP status in lastError. */
    private fun css(family: String, suffix: String): String? {
        var last = ""
        for (plus in listOf(true, false)) {
            val url = "https://fonts.googleapis.com/css2?family=" +
                encFamily(family, plus) + suffix
            for (ua in UAS) {
                try {
                    val conn = java.net.URL(url).openConnection()
                        as java.net.HttpURLConnection
                    conn.connectTimeout = 15000; conn.readTimeout = 20000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", ua)
                    conn.setRequestProperty("Accept", "text/css,*/*")
                    val code = conn.responseCode
                    if (code in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val faces = parseCss(body)
                        // Only accept TTF/OTF faces (reject woff2-only replies).
                        if (faces.values.any { isTtfUrl(it) }) {
                            lastError = ""; return body
                        }
                        last = L.cssNotTtf(code)
                    } else {
                        val err = try {
                            conn.errorStream?.bufferedReader()?.use { it.readText() }
                                ?.take(120) ?: ""
                        } catch (e: Exception) { "" }
                        last = "css2 HTTP $code $err".trim()
                        if (code == 400) break // bad axis/family: try next encoding/suffix
                    }
                } catch (t: Throwable) {
                    last = "css2 ${t.javaClass.simpleName}: ${t.message}"
                }
            }
        }
        lastError = last.ifBlank { L.cssFailed }
        return null
    }

    private fun isTtfUrl(url: String): Boolean {
        val u = url.lowercase()
        return u.contains(".ttf") || u.contains(".otf") || u.contains("/l/font?kit=")
    }

    /**
     * weight -> TTF url from a css2 response (variable fonts give one face).
     * Uses manual string parsing instead of regex because Android's ICU regex
     * rejects escaped-brace patterns like \@font-face\s*\{{...}}.
     */
    fun parseCss(css: String): Map<Int, String> {
        val out = mutableMapOf<Int, String>()
        var idx = 0
        while (true) {
            val start = css.indexOf("@font-face", idx)
            if (start < 0) break
            val open = css.indexOf('{', start)
            if (open < 0) break
            val close = css.indexOf('}', open)
            if (close < 0) break
            val body = css.substring(open + 1, close)
            idx = close + 1
            val url = extractGstaticUrl(body) ?: continue
            if (!isTtfUrl(url)) continue
            val weight = extractWeight(body)
            if (!out.containsKey(weight)) out[weight] = url
        }
        if (out.isEmpty()) extractGstaticUrl(css)
            ?.takeIf { isTtfUrl(it) }?.let { out[400] = it }
        return out
    }

    private fun extractGstaticUrl(body: String): String? {
        val marker = "url("
        var i = body.indexOf(marker)
        while (i >= 0) {
            val s = i + marker.length
            val e = body.indexOf(')', s)
            if (e < 0) return null
            val url = body.substring(s, e).trim().trim('\'', '"')
            if (url.startsWith("https://fonts.gstatic.com/")) return url
            i = body.indexOf(marker, e)
        }
        return null
    }

    private fun extractWeight(body: String): Int {
        val key = "font-weight:"
        val i = body.indexOf(key)
        if (i < 0) return 400
        var j = i + key.length
        while (j < body.length && body[j].isWhitespace()) j++
        var n = 0; var digits = 0
        while (j < body.length && body[j].isDigit()) {
            n = n * 10 + (body[j] - '0'); digits++; j++
        }
        return if (digits > 0) n else 400
    }

    private fun downloadTo(url: String, dest: File, minBytes: Long = 1000,
                           onProgress: ((String) -> Unit)? = null): File? {
        if (dest.exists() && dest.length() > minBytes) {
            return if (FontUtil.safeTypeface(dest) != null) dest
                else { dest.delete(); null }
        }
        var last = ""
        for (attempt in 1..2) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 45000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UAS[1])
                conn.setRequestProperty("Accept", "*/*")
                val code = conn.responseCode
                if (code !in 200..299) { last = "font HTTP $code"; continue }
                val tmp = File(dest.parentFile, dest.name + ".tmp")
                var total = 0L
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            total += n
                            if (total > 16L * 1024 * 1024) break
                            out.write(buf, 0, n)
                            if (total % (256 * 1024) < 64 * 1024)
                                onProgress?.invoke(L.downloadingFontKb(total / 1024))
                        }
                    }
                }
                if (tmp.length() < minBytes || total > 16L * 1024 * 1024) {
                    last = L.fontInvalidSize(tmp.length())
                    tmp.delete(); continue
                }
                if (FontUtil.safeTypeface(tmp) == null) {
                    last = L.fontNotValidTtf(tmp.length())
                    tmp.delete(); continue
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                lastError = ""
                return dest
            } catch (t: Throwable) {
                last = "font ${t.javaClass.simpleName}: ${t.message}"
            }
        }
        lastError = last.ifBlank { L.fontDownloadFailedGeneric }
        return null
    }

    /**
     * Full family download: regular (required) + bold (when available).
     * Tries wght@400;700, then plain family, then wght@400. Blocking.
     */
    fun downloadFull(ctx: Context, family: String,
                     onProgress: ((String) -> Unit)? = null): Pair<File, File?>? {
        val regularDest = FontUtil.googleFile(ctx, family)
        val boldDest = FontUtil.googleBoldFile(ctx, family)
        if (regularDest.exists() && regularDest.length() > 1000 &&
            FontUtil.safeTypeface(regularDest) != null) {
            lastError = ""
            return regularDest to
                if (boldDest.exists() && boldDest.length() > 1000 &&
                    FontUtil.safeTypeface(boldDest) != null) boldDest else null
        }
        var faces: Map<Int, String>? = null
        for (suffix in listOf(":wght@400;700&display=swap", "&display=swap",
                              ":wght@400&display=swap")) {
            onProgress?.invoke(L.requestingFont(family))
            faces = css(family, suffix)?.let { parseCss(it) }
            if (!faces.isNullOrEmpty()) break
        }
        if (faces.isNullOrEmpty()) {
            if (lastError.isBlank()) lastError = L.cssNoTtfUrl
            return null
        }
        val regularUrl = faces[400] ?: faces.entries.minByOrNull {
            kotlin.math.abs(it.key - 400) }?.value ?: return null
        val regular = downloadTo(regularUrl, regularDest, onProgress = onProgress)
            ?: return null
        val bold = faces[700]?.takeIf { it != regularUrl }
            ?.let { downloadTo(it, boldDest, onProgress = onProgress) }
        lastError = ""
        return regular to bold
    }

    fun download(ctx: Context, family: String): File? = downloadFull(ctx, family)?.first

    /** Tiny subset TTF for list-row previews. Blocking, off main thread. */
    fun downloadPreview(ctx: Context, family: String, text: String): File? {
        val dest = FontUtil.previewFile(ctx, family)
        if (dest.exists() && dest.length() > 500) {
            return if (FontUtil.safeTypeface(dest) != null) dest
                else { dest.delete(); null }
        }
        val t = java.net.URLEncoder.encode(text, "UTF-8")
        var url: String? = null
        for (suffix in listOf("&text=$t&display=swap", ":wght@400&text=$t&display=swap")) {
            url = css(family, suffix)?.let { parseCss(it).values.firstOrNull() }
            if (url != null) break
        }
        if (url == null) return null
        val f = downloadTo(url, dest, minBytes = 500) ?: return null
        prunePreviewCache(ctx)
        return f
    }

    private fun prunePreviewCache(ctx: Context, capBytes: Long = 24L * 1024 * 1024) {
        try {
            val dir = File(ctx.cacheDir, "google_font_previews")
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= capBytes) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= capBytes) break
                total -= f.length(); f.delete()
            }
        } catch (e: Exception) { /* best effort */ }
    }
}

/** Local transliteration: kana->romaji, Hangul->romaja. Kanji/Han need provider/endpoint. */
object Romanize {
    fun hasKana(s: String) = s.any { it in '\u3040'..'\u30FF' }
    fun hasKanjiOrHan(s: String) = s.any { it in '\u4E00'..'\u9FFF' }
    fun hasHangul(s: String) = s.any { it in '\uAC00'..'\uD7A3' }
    fun needsTranslit(s: String) = hasKana(s) || hasKanjiOrHan(s) || hasHangul(s)
    fun sourceLang(s: String): String = when {
        hasKana(s) -> "ja"
        hasHangul(s) -> "ko"
        hasKanjiOrHan(s) -> "zh"
        else -> "en"
    }

    private val kana = mapOf(
        "きゃ" to "kya","きゅ" to "kyu","きょ" to "kyo","しゃ" to "sha","しゅ" to "shu","しょ" to "sho",
        "ちゃ" to "cha","ちゅ" to "chu","ちょ" to "cho","にゃ" to "nya","にゅ" to "nyu","にょ" to "nyo",
        "ひゃ" to "hya","ひゅ" to "hyu","ひょ" to "hyo","みゃ" to "mya","みゅ" to "myu","みょ" to "myo",
        "りゃ" to "rya","りゅ" to "ryu","りょ" to "ryo","ぎゃ" to "gya","ぎゅ" to "gyu","ぎょ" to "gyo",
        "じゃ" to "ja","じゅ" to "ju","じょ" to "jo","ぢゃ" to "ja","ぢゅ" to "ju","ぢょ" to "jo",
        "びゃ" to "bya","びゅ" to "byu","びょ" to "byo","ぴゃ" to "pya","ぴゅ" to "pyu","ぴょ" to "pyo",
        "ふぁ" to "fa","ふぃ" to "fi","ふぇ" to "fe","ふぉ" to "fo","うぃ" to "wi","うぇ" to "we",
        "てぃ" to "ti","でぃ" to "di","とぅ" to "tu","どぅ" to "du","しぇ" to "she","ちぇ" to "che","じぇ" to "je",
        "キャ" to "kya","キュ" to "kyu","キョ" to "kyo","シャ" to "sha","シュ" to "shu","ショ" to "sho",
        "チャ" to "cha","チュ" to "chu","チョ" to "cho","ニャ" to "nya","ニュ" to "nyu","ニョ" to "nyo",
        "ヒャ" to "hya","ヒュ" to "hyu","ヒョ" to "hyo","ミャ" to "mya","ミュ" to "myu","ミョ" to "myo",
        "リャ" to "rya","リュ" to "ryu","リョ" to "ryo","ギャ" to "gya","ギュ" to "gyu","ギョ" to "gyo",
        "ジャ" to "ja","ジュ" to "ju","ジョ" to "jo","ビャ" to "bya","ビュ" to "byu","ビョ" to "byo",
        "ピャ" to "pya","ピュ" to "pyu","ピョ" to "pyo","ファ" to "fa","フィ" to "fi","フェ" to "fe","フォ" to "fo",
        "あ" to "a","い" to "i","う" to "u","え" to "e","お" to "o",
        "か" to "ka","き" to "ki","く" to "ku","け" to "ke","こ" to "ko",
        "さ" to "sa","し" to "shi","す" to "su","せ" to "se","そ" to "so",
        "た" to "ta","ち" to "chi","つ" to "tsu","て" to "te","と" to "to",
        "な" to "na","に" to "ni","ぬ" to "nu","ね" to "ne","の" to "no",
        "は" to "ha","ひ" to "hi","ふ" to "fu","へ" to "he","ほ" to "ho",
        "ま" to "ma","み" to "mi","む" to "mu","め" to "me","も" to "mo",
        "や" to "ya","ゆ" to "yu","よ" to "yo","ら" to "ra","り" to "ri","る" to "ru","れ" to "re","ろ" to "ro",
        "わ" to "wa","を" to "o","ん" to "n","が" to "ga","ぎ" to "gi","ぐ" to "gu","げ" to "ge","ご" to "go",
        "ざ" to "za","じ" to "ji","ず" to "zu","ぜ" to "ze","ぞ" to "zo",
        "だ" to "da","ぢ" to "ji","づ" to "zu","で" to "de","ど" to "do",
        "ば" to "ba","び" to "bi","ぶ" to "bu","べ" to "be","ぼ" to "bo",
        "ぱ" to "pa","ぴ" to "pi","ぷ" to "pu","ぺ" to "pe","ぽ" to "po",
        "ぁ" to "a","ぃ" to "i","ぅ" to "u","ぇ" to "e","ぉ" to "o","ゃ" to "ya","ゅ" to "yu","ょ" to "yo","ゎ" to "wa",
        "ア" to "a","イ" to "i","ウ" to "u","エ" to "e","オ" to "o",
        "カ" to "ka","キ" to "ki","ク" to "ku","ケ" to "ke","コ" to "ko",
        "サ" to "sa","シ" to "shi","ス" to "su","セ" to "se","ソ" to "so",
        "タ" to "ta","チ" to "chi","ツ" to "tsu","テ" to "te","ト" to "to",
        "ナ" to "na","ニ" to "ni","ヌ" to "nu","ネ" to "ne","ノ" to "no",
        "ハ" to "ha","ヒ" to "hi","フ" to "fu","ヘ" to "he","ホ" to "ho",
        "マ" to "ma","ミ" to "mi","ム" to "mu","メ" to "me","モ" to "mo",
        "ヤ" to "ya","ユ" to "yu","ヨ" to "yo","ラ" to "ra","リ" to "ri","ル" to "ru","レ" to "re","ロ" to "ro",
        "ワ" to "wa","ヲ" to "o","ン" to "n","ガ" to "ga","ギ" to "gi","グ" to "gu","ゲ" to "ge","ゴ" to "go",
        "ザ" to "za","ジ" to "ji","ズ" to "zu","ゼ" to "ze","ゾ" to "zo",
        "ダ" to "da","ヂ" to "ji","ヅ" to "zu","デ" to "de","ド" to "do",
        "バ" to "ba","ビ" to "bi","ブ" to "bu","ベ" to "be","ボ" to "bo",
        "パ" to "pa","ピ" to "pi","プ" to "pu","ペ" to "pe","ポ" to "po",
        "ァ" to "a","ィ" to "i","ゥ" to "u","ェ" to "e","ォ" to "o","ャ" to "ya","ュ" to "yu","ョ" to "yo","ヮ" to "wa",
        "ヴ" to "vu","ヰ" to "wi","ヱ" to "we"
    )

    fun kanaToRomaji(s: String): String {
        val out = StringBuilder(); var i = 0; var geminate = false
        while (i < s.length) {
            val c = s[i]
            if (c == 'っ' || c == 'ッ') { geminate = true; i++; continue }
            if (c == 'ー') { // long vowel: repeat last vowel
                val last = out.lastOrNull()
                if (last != null && last in "aiueo") out.append(last)
                i++; continue
            }
            val two = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            val roma = kana[two] ?: kana[c.toString()]
            if (roma != null) {
                var r = roma
                // particles は/へ as wa/e when standalone-ish (preceded/followed by space or boundary)
                if ((c == 'は' && (i == 0 || s[i - 1] == ' ')) ) r = "wa"
                if (geminate && r.isNotEmpty()) {
                    out.append(if (r.startsWith("ch")) "t" else r[0].toString())
                    geminate = false
                }
                out.append(r); i += if (kana.containsKey(two)) 2 else 1
            } else {
                if (geminate) { geminate = false }
                out.append(c); i++
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private val cho = arrayOf("g","kk","n","d","tt","r","m","b","pp","s","ss","","j","jj","ch","k","t","p","h")
    private val jong = arrayOf("","k","k","k","n","n","n","t","l","l","l","l","l","l","l","l","m",
        "p","p","t","t","ng","t","t","k","t","p","t","t")

    fun hangulToRomaja(s: String): String {
        val vowels = arrayOf("a","ae","ya","yae","eo","e","yeo","ye","o","wa","wae","oe","yo",
            "u","wo","we","wi","yu","eu","ui","i")
        val out = StringBuilder()
        for (c in s) {
            if (c in '\uAC00'..'\uD7A3') {
                val code = c.code - 0xAC00
                out.append(cho[code / 588])
                out.append(vowels[(code % 588) / 28])
                out.append(jong[code % 28])
            } else out.append(c)
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Local-only transliteration; "" if it needs kanji/Han readings from endpoint. */
    fun local(text: String): String = when {
        hasHangul(text) && !hasKanjiOrHan(text) -> hangulToRomaja(text)
        hasKana(text) && !hasKanjiOrHan(text) -> kanaToRomaji(text)
        else -> ""
    }
}

/**
 * Per-word transliteration (ruby) alignment: romaji/romaja/pinyin sits
 * above the exact word it belongs to instead of as one sub-line.
 * Returns one (text, span) per word; span > 1 means the reading covers
 * that many following words (grouped, drawn centered over the group).
 * Blank text = nothing above that word.
 */
object WordTranslit {
    fun align(words: List<Word>, translit: String): List<Pair<String, Int>> {
        val blank = words.map { "" to 1 }
        val idx = words.indices.filter { words[it].text.isNotBlank() }
        if (idx.isEmpty()) return blank
        // 1) Local per-word reading (kana -> romaji, Hangul -> romaja):
        //    exact by construction when every CJK word converts.
        val local = idx.map { Romanize.local(words[it].text.trim()) }
        val cjk = idx.map { Romanize.needsTranslit(words[it].text) }
        if (cjk.any { it } && idx.indices.all { !cjk[it] || local[it].isNotBlank() }) {
            val out = blank.toMutableList()
            idx.forEachIndexed { k, wi -> if (cjk[k]) out[wi] = local[k] to 1 }
            return out
        }
        // 2) Provider/remote transliteration line: split into tokens and
        //    map onto words. Equal counts map 1:1; otherwise group by
        //    character proportion so readings stay over their words.
        val tokens = translit.trim().split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return blank
        val out = blank.toMutableList()
        if (tokens.size == idx.size) {
            idx.forEachIndexed { k, wi -> out[wi] = tokens[k] to 1 }
            return out
        }
        if (tokens.size > idx.size) {
            // More readings than words: join each word's share.
            var from = 0
            idx.forEachIndexed { k, wi ->
                val to = if (k == idx.lastIndex) tokens.size
                    else ((k + 1) * tokens.size) / idx.size
                out[wi] = tokens.subList(from, maxOf(to, from + 1))
                    .joinToString(" ") to 1
                from = maxOf(to, from + 1)
            }
            return out
        }
        // Fewer readings than words (e.g. one pinyin syllable over a
        // two-character word split into per-character timings): group
        // consecutive words per token, proportional to word length.
        val weights = idx.map { maxOf(1, words[it].text.trim().length) }
        val total = weights.sum().toDouble()
        var start = 0; var acc = 0.0
        for (ti in tokens.indices) {
            val target = total * (ti + 1) / tokens.size
            var end = start
            while (end < idx.size - (tokens.size - ti - 1)) {
                acc += weights[end]; end++
                if (acc >= target) break
            }
            if (end == start) { acc += weights[end]; end++ }
            out[idx[start]] = tokens[ti] to (end - start)
            start = end
        }
        return out
    }
}

/**
 * Transliteration + translation enrichment. Provider sub-line first, then local
 * kana/Hangul, then Google gtx (dt=rm / dt=t) batched, MyMemory fallback for
 * translation. Cached per track+language+toggles. Gentle: chunked requests,
 * stops at first success per chunk, failures leave lines unchanged.
 */
object Enhance {
    fun targetLang(prefs: Prefs): String =
        if (prefs.translateLang == "system") Locale.getDefault().language.ifBlank { "id" }
        else prefs.translateLang

    fun enhance(ctx: Context, key: String, lines: List<Line>, prefs: Prefs) {
        if (lines.isEmpty()) return
        val lang = targetLang(prefs)
        if (readCache(ctx, key, lang, prefs, lines)) return
        // provider sub-line: latin sub under CJK main = transliteration, else translation
        for (l in lines) {
            if (l.sub.isNotBlank() && l.translit.isBlank() && l.translation.isBlank()) {
                if (Romanize.needsTranslit(l.text) && !Romanize.needsTranslit(l.sub)) l.translit = l.sub
                else l.translation = l.sub
            }
        }
        if (prefs.showTranslit) {
            val needRemote = mutableListOf<Line>()
            for (l in lines) {
                if (l.translit.isNotBlank() || !Romanize.needsTranslit(l.text)) continue
                val local = Romanize.local(l.text)
                if (local.isNotBlank()) l.translit = local else needRemote.add(l)
            }
            if (needRemote.isNotEmpty()) {
                val got = gtxBatch(needRemote.map { it.text }, "en", "rm")
                if (got != null) needRemote.forEachIndexed { i, l ->
                    val v = got.getOrNull(i)?.trim().orEmpty()
                    if (v.isNotBlank() && v != l.text) l.translit = v
                }
            }
        }
        if (prefs.showTranslation) {
            val todo = lines.filter { l ->
                l.translation.isBlank() && l.text.isNotBlank() &&
                    Romanize.sourceLang(l.text) != lang &&
                    !(lang == "id" && isLikelyIndonesian(l.text))
            }
            if (todo.isNotEmpty()) {
                var got = gtxBatch(todo.map { it.text }, lang, "t")
                if (got == null) got = myMemoryBatch(todo.map { it.text }, lang)
                if (got != null) todo.forEachIndexed { i, l ->
                    val v = got.getOrNull(i)?.trim().orEmpty()
                    if (v.isNotBlank() && !v.equals(l.text, true) &&
                        !v.contains("MYMEMORY WARNING")) l.translation = v
                }
            }
        }
        writeCache(ctx, key, lang, prefs, lines)
    }

    private fun isLikelyIndonesian(s: String): Boolean {
        val words = s.lowercase().split(Regex("[^a-z]+")).toSet()
        val idWords = setOf("yang","dan","di","ke","dari","aku","kau","kamu","ini","itu",
            "tidak","ada","akan","untuk","dengan","cinta","hati","lagi","sudah","belum")
        return words.count { it in idWords } >= 2
    }

    /** Batched gtx; returns per-line results or null. Chunks ~1200 chars. */
    fun gtxBatch(texts: List<String>, tl: String, dt: String): List<String>? {
        val out = MutableList(texts.size) { "" }
        var i = 0; var any = false
        while (i < texts.size) {
            var j = i; var len = 0
            while (j < texts.size && len + texts[j].length < 1200) { len += texts[j].length + 1; j++ }
            if (j == i) j++
            val chunk = texts.subList(i, j)
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx" +
                "&sl=auto&tl=" + tl + "&dt=" + dt + "&q=" + Http.enc(chunk.joinToString("\n"))
            val body = Http.get(url) ?: return if (any) out else null
            val parsed = parseGtx(body, dt) ?: return if (any) out else null
            val parts = parsed.split("\n")
            if (parts.size == chunk.size) {
                chunk.indices.forEach { k -> out[i + k] = parts[k] }; any = true
            } else if (chunk.size == 1) { out[i] = parsed; any = true }
            else {
                // segment mismatch: fall back per line for this chunk
                for (k in chunk.indices) {
                    val single = gtxBatch(listOf(chunk[k]), tl, dt)
                    if (single != null) { out[i + k] = single[0]; any = true }
                }
            }
            i = j
        }
        return if (any) out else null
    }

    fun parseGtx(body: String, dt: String): String? = try {
        val root = JSONArray(body)
        val segs = root.optJSONArray(0) ?: return null
        val sb = StringBuilder()
        for (i in 0 until segs.length()) {
            val seg = segs.optJSONArray(i) ?: continue
            val v = if (dt == "rm") {
                // romanization sits at index 3 (sometimes 2) of each segment
                seg.optString(3).ifBlank { seg.optString(2) }
            } else seg.optString(0)
            if (v.isNotBlank() && v != "null") sb.append(v)
        }
        sb.toString().ifBlank { null }
    } catch (e: Exception) { null }

    private fun myMemoryBatch(texts: List<String>, tl: String): List<String>? {
        val out = MutableList(texts.size) { "" }; var any = false
        for (i in texts.indices) {
            val src = Romanize.sourceLang(texts[i])
            if (src == tl) continue
            val url = "https://api.mymemory.translated.net/get?q=" + Http.enc(texts[i].take(450)) +
                "&langpair=" + src + "|" + tl
            val body = Http.get(url) ?: continue
            try {
                val v = org.json.JSONObject(body).optJSONObject("responseData")
                    ?.optString("translatedText").orEmpty()
                if (v.isNotBlank() && !v.contains("MYMEMORY WARNING")) { out[i] = v; any = true }
            } catch (e: Exception) { /* skip */ }
            if (i > 80) break // gentle cap
        }
        return if (any) out else null
    }

    private fun cacheFile(ctx: Context, key: String, lang: String, prefs: Prefs): File {
        val k = (key + "|" + lang + "|" + prefs.showTranslit + "|" + prefs.showTranslation)
            .hashCode().toUInt().toString(16)
        val dir = File(ctx.cacheDir, "enhance").apply { mkdirs() }
        return File(dir, "$k.txt")
    }

    private fun writeCache(ctx: Context, key: String, lang: String, prefs: Prefs, lines: List<Line>) {
        try {
            val sb = StringBuilder()
            for (l in lines) sb.append(l.translit.replace("\t", " ").replace("\n", " "))
                .append("\t").append(l.translation.replace("\t", " ").replace("\n", " ")).append("\n")
            cacheFile(ctx, key, lang, prefs).writeText(sb.toString())
        } catch (e: Exception) { /* best effort */ }
    }

    private fun readCache(ctx: Context, key: String, lang: String, prefs: Prefs,
                          lines: List<Line>): Boolean = try {
        val f = cacheFile(ctx, key, lang, prefs)
        if (!f.exists()) false else {
            val rows = f.readText().lines()
            if (rows.size < lines.size) false else {
                lines.forEachIndexed { i, l ->
                    val parts = rows[i].split("\t")
                    if (l.translit.isBlank()) l.translit = parts.getOrNull(0).orEmpty()
                    if (l.translation.isBlank()) l.translation = parts.getOrNull(1).orEmpty()
                }
                true
            }
        }
    } catch (e: Exception) { false }
}
