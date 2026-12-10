package com.iqbalrifai.minilyrics

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

object Http {
    fun get(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 7000; c.readTimeout = 7000
        c.setRequestProperty("User-Agent", "MiniLyricsAndroid/1.0 (floating lyrics; contact: local app)")
        c.setRequestProperty("Accept", "application/json, text/plain, */*")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) { null }

    fun postForm(url: String, form: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 7000; c.readTimeout = 7000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 MiniLyricsAndroid/1.0")
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.setRequestProperty("Referer", "https://music.163.com/")
        c.outputStream.use { it.write(form.toByteArray()) }
        if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) { null }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/**
 * Provider pipeline: MorpheApp/morphe-patches "Third-party lyrics" providers only,
 * in Morphe's default order, reimplemented from endpoint facts (no Morphe code copied).
 * Skipped (auth/keys/video-id/complex crypto): Lyricify, PetitLyrics, QQ, SimpMusic(403),
 * KuGou, Musixmatch, YTMusic, Luna, Kuwo, LunaBeat, Captions, Spotify, Deezer, Genius(plain).
 */
/** Last fetch outcome per provider, shown in the provider picker. */
object ProviderStats {
    enum class Status { LOADING, SUCCESS, NOT_FOUND, ERROR }
    data class Stat(val status: Status, val durationMs: Long? = null,
                    val error: String = "")
    private val stats = java.util.concurrent.ConcurrentHashMap<String, Stat>()
    fun get(name: String): Stat? = stats[name]
    fun put(name: String, stat: Stat) { stats[name] = stat }
}

object Providers {
    val DEFAULT_ORDER = listOf("Apple", "LyricsPlus", "LrcRed", "bLyrics", "Unison",
        "AMLL", "LRCLIB", "NetEase", "RMM")

    fun fetch(ctx: Context, title: String, artist: String, album: String,
              durationSec: Long, order: List<String>,
              useCache: Boolean = true): LyricsResult? {
        if (useCache) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            readCache(ctx, title, artist)?.let { cached ->
                val ms = android.os.SystemClock.elapsedRealtime() - t0
                ProviderStats.put(cached.provider, ProviderStats.Stat(
                    ProviderStats.Status.SUCCESS, ms))
                AodLog.log(ctx, "[Provider] ${cached.provider} cache ${ms}ms")
                return cached
            }
        }
        for (name in order) {
            ProviderStats.put(name, ProviderStats.Stat(
                ProviderStats.Status.LOADING))
            val t0 = android.os.SystemClock.elapsedRealtime()
            var error = ""
            val r = try {
                when (name) {
                    "Apple" -> apple(title, artist)
                    "LyricsPlus" -> lyricsPlus(title, artist, album, durationSec)
                    "LrcRed" -> lrcRed(title, artist)
                    "bLyrics" -> bLyrics(title, artist, album, durationSec)
                    "Unison" -> unison(title, artist, album, durationSec)
                    "AMLL" -> amll(title, artist)
                    "LRCLIB" -> lrclib(title, artist, album, durationSec)
                    "NetEase" -> netease(title, artist)
                    "RMM" -> rmm(title, artist)
                    else -> null
                }
            } catch (e: Exception) {
                error = e.javaClass.simpleName +
                    (e.message?.take(60)?.let { ": $it" } ?: "")
                null
            }
            val ms = android.os.SystemClock.elapsedRealtime() - t0
            when {
                r != null && r.lines.isNotEmpty() -> {
                    ProviderStats.put(name, ProviderStats.Stat(
                        ProviderStats.Status.SUCCESS, ms))
                    AodLog.log(ctx, "[Provider] $name success ${ms}ms")
                    writeCache(ctx, title, artist, r); return r
                }
                error.isNotBlank() -> {
                    ProviderStats.put(name, ProviderStats.Stat(
                        ProviderStats.Status.ERROR, ms, error))
                    AodLog.log(ctx, "[Provider] $name error ${ms}ms $error")
                }
                else -> {
                    ProviderStats.put(name, ProviderStats.Stat(
                        ProviderStats.Status.NOT_FOUND, ms))
                    AodLog.log(ctx, "[Provider] $name not found ${ms}ms")
                }
            }
        }
        return null
    }

    private fun result(name: String, lines: List<Line>): LyricsResult? =
        if (lines.isEmpty()) null else LyricsResult(name, lines, Parse.hasWordSync(lines))

    private fun itunesId(title: String, artist: String): Long? {
        val body = Http.get("https://itunes.apple.com/search?term=" +
            Http.enc("$title $artist") + "&entity=song&limit=5") ?: return null
        val arr = JSONObject(body).optJSONArray("results") ?: return null
        var best: Long? = null; var bestScore = -1
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            var score = 0
            if (o.optString("trackName").contains(title, true)) score += 2
            if (o.optString("artistName").contains(artist, true)) score += 2
            if (score > bestScore) { bestScore = score; best = o.optLong("trackId") }
        }
        return best
    }

    private fun apple(title: String, artist: String): LyricsResult? {
        val id = itunesId(title, artist) ?: return null
        val body = Http.get("https://lyrics.paxsenix.org/apple-music/lyrics?id=$id") ?: return null
        val o = JSONObject(body)
        val ttml = o.optString("ttmlContent")
        if (ttml.isNotBlank()) result("Apple", Parse.ttml(ttml))?.let { return it }
        val elrc = o.optString("elrc")
        if (elrc.isNotBlank()) result("Apple", Parse.lrc(elrc))?.let { return it }
        val lrc = o.optString("lrc")
        return if (lrc.isNotBlank()) result("Apple", Parse.lrc(lrc)) else null
    }

    private fun lyricsPlus(title: String, artist: String, album: String, dur: Long): LyricsResult? {
        val url = "https://lyricsplus.prjktla.my.id/v2/lyrics/get?title=" + Http.enc(title) +
            "&artist=" + Http.enc(artist) + "&album=" + Http.enc(album) + "&duration=" + dur
        val body = Http.get(url) ?: return null
        val arr = JSONObject(body).optJSONArray("lyrics") ?: return null
        val lines = mutableListOf<Line>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = o.optLong("time"); val end = start + o.optLong("duration", 3000)
            val syl = o.optJSONArray("syllabus")
            val words = mutableListOf<Word>()
            if (syl != null) for (j in 0 until syl.length()) {
                val s = syl.optJSONObject(j) ?: continue
                val ws = s.optLong("time")
                words.add(Word(s.optString("text"), ws, ws + s.optLong("duration", 200)))
            }
            if (words.isEmpty()) words.addAll(Parse.estimateWords(o.optString("text"), start, end))
            lines.add(Line(start, end, words, "",
                agent = o.optString("agent").ifBlank { o.optString("singer") },
                isBg = o.optBoolean("isBG") || o.optBoolean("background")))
        }
        return result("LyricsPlus", Parse.finalize(lines))
    }

    private fun lrcRed(title: String, artist: String): LyricsResult? {
        val body = Http.get("https://lrc.red/search.json?q=" + Http.enc(title) +
            "&artist=" + Http.enc(artist)) ?: return null
        val hits = JSONObject(body).optJSONArray("hits") ?: return null
        if (hits.length() == 0) return null
        val isrc = hits.optJSONObject(0)?.optString("isrc") ?: return null
        val doc = Http.get("https://lrc.red/s/$isrc.song.json") ?: return null
        val ttml = JSONObject(doc).optString("source")
        return if (ttml.isNotBlank()) result("LrcRed", Parse.ttml(ttml)) else null
    }

    private fun bLyrics(title: String, artist: String, album: String, dur: Long): LyricsResult? {
        val url = "https://lyrics-api.boidu.dev/getLyrics?s=" + Http.enc(title) +
            "&a=" + Http.enc(artist) + "&al=" + Http.enc(album) + "&d=" + dur
        val body = Http.get(url) ?: return null
        val ttml = JSONObject(body).optString("ttml")
        return if (ttml.isNotBlank()) result("bLyrics", Parse.ttml(ttml)) else null
    }

    private fun unison(title: String, artist: String, album: String, dur: Long): LyricsResult? {
        var url = "https://unison.boidu.dev/lyrics?song=" + Http.enc(title) +
            "&artist=" + Http.enc(artist)
        if (album.isNotBlank()) url += "&album=" + Http.enc(album)
        if (dur > 0) url += "&duration=$dur"
        val body = Http.get(url) ?: return null
        val data = JSONObject(body).optJSONObject("data") ?: return null
        val ttml = data.optString("lyrics")
        return if (ttml.isNotBlank()) result("Unison", Parse.ttml(ttml)) else null
    }

    private fun amll(title: String, artist: String): LyricsResult? {
        val body = Http.get("https://api.amll.dev/v1/lyrics/search?musicName=" +
            Http.enc(title) + "&artistName=" + Http.enc(artist)) ?: return null
        val items = JSONObject(body).optJSONObject("data")?.optJSONArray("items") ?: return null
        if (items.length() == 0) return null
        val id = items.optJSONObject(0)?.optLong("id") ?: return null
        val got = Http.get("https://api.amll.dev/v1/lyrics/get?id=$id") ?: return null
        val data = JSONObject(got).optJSONObject("data") ?: return null
        val ttml = data.optString("ttml").ifBlank { data.optString("lyrics") }
        return if (ttml.isNotBlank()) result("AMLL", Parse.ttml(ttml)) else null
    }

    private fun lrclib(title: String, artist: String, album: String, dur: Long): LyricsResult? {
        var url = "https://lrclib.net/api/get?track_name=" + Http.enc(title) +
            "&artist_name=" + Http.enc(artist)
        if (album.isNotBlank()) url += "&album_name=" + Http.enc(album)
        if (dur > 0) url += "&duration=$dur"
        Http.get(url)?.let { body ->
            val synced = JSONObject(body).optString("syncedLyrics")
            if (synced.isNotBlank()) result("LRCLIB", Parse.lrc(synced))?.let { return it }
        }
        val search = Http.get("https://lrclib.net/api/search?q=" +
            Http.enc("$title $artist")) ?: return null
        val arr = JSONArray(search)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val synced = o.optString("syncedLyrics")
            if (synced.isNotBlank()) return result("LRCLIB", Parse.lrc(synced))
        }
        return null
    }

    private fun netease(title: String, artist: String): LyricsResult? {
        val form = "s=" + Http.enc("$title $artist") + "&type=1&offset=0&limit=5"
        val body = Http.postForm("https://music.163.com/api/cloudsearch/pc", form) ?: return null
        val songs = JSONObject(body).optJSONObject("result")?.optJSONArray("songs") ?: return null
        if (songs.length() == 0) return null
        val id = songs.optJSONObject(0)?.optLong("id") ?: return null
        val lyricBody = Http.get("https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1",
            mapOf("Referer" to "https://music.163.com/")) ?: return null
        val o = JSONObject(lyricBody)
        val lrc = o.optJSONObject("lrc")?.optString("lyric") ?: ""
        if (lrc.isBlank()) return null
        var lines = Parse.lrc(lrc)
        // translation as sub-line when timestamps align
        val tlyric = o.optJSONObject("tlyric")?.optString("lyric") ?: ""
        if (tlyric.isNotBlank()) {
            val subs = Parse.lrc(tlyric).associateBy { it.startMs }
            lines = lines.map { l ->
                val s = subs.entries.minByOrNull { abs(it.key - l.startMs) }
                if (s != null && abs(s.key - l.startMs) < 600) l.copy(sub = s.value.text) else l
            }
        }
        return result("NetEase", lines)
    }

    private fun rmm(title: String, artist: String): LyricsResult? {
        val id = itunesId(title, artist) ?: return null
        val body = Http.get("https://lyrics.rmmreviv.al/lyrics?id=$id") ?: return null
        val o = JSONObject(body)
        val ttml = o.optString("ttml")
        if (ttml.isNotBlank()) result("RMM", Parse.ttml(ttml))?.let { return it }
        val synced = o.optString("syncedLyrics")
        return if (synced.isNotBlank()) result("RMM", Parse.lrc(synced)) else null
    }

    // --- cache: one file per track, enhanced-LRC-like serialization ---
    private fun cacheFile(ctx: Context, title: String, artist: String): File {
        val key = (artist.lowercase() + "|" + title.lowercase()).hashCode().toUInt().toString(16)
        val dir = File(ctx.cacheDir, "lyrics").apply { mkdirs() }
        return File(dir, "$key.txt")
    }

    private fun fmt(ms: Long): String {
        val m = ms / 60000; val s = (ms % 60000) / 1000; val cs = (ms % 1000) / 10
        return "%02d:%02d.%02d".format(m, s, cs)
    }

    private fun writeCache(ctx: Context, title: String, artist: String, r: LyricsResult) {
        try {
            val sb = StringBuilder("#provider=${r.provider}\n")
            for (l in r.lines) {
                sb.append("[").append(fmt(l.startMs)).append("]")
                // Group lines round-trip as v1000; the original group agent
                // id alone would not be recognised as group on cache read.
                val agentOut = if (l.vocalType == VocalType.GROUP) "v1000" else l.agent
                if (agentOut.isNotBlank()) sb.append("{agent:").append(agentOut).append("}")
                if (l.isBg) sb.append("{bg}")
                for (w in l.words) sb.append("<").append(fmt(w.startMs)).append(">").append(w.text)
                sb.append("\n")
                if (l.backing.isNotEmpty()) {
                    sb.append("[").append(fmt(l.backing.first().startMs)).append("]{bg}")
                    for (w in l.backing) sb.append("<").append(fmt(w.startMs)).append(">").append(w.text)
                    sb.append("\n")
                }
                if (l.sub.isNotBlank()) sb.append("[").append(fmt(l.startMs)).append("]")
                    .append(l.sub).append("\n")
            }
            cacheFile(ctx, title, artist).writeText(sb.toString())
        } catch (e: Exception) { /* cache best-effort */ }
    }

    private fun readCache(ctx: Context, title: String, artist: String): LyricsResult? {
        return try {
            val f = cacheFile(ctx, title, artist)
            if (!f.exists()) return null
            val text = f.readText()
            val provider = text.lineSequence().firstOrNull()
                ?.removePrefix("#provider=")?.ifBlank { "Cache" } ?: "Cache"
            val lines = Parse.lrc(text)
            if (lines.isEmpty()) null
            else LyricsResult("$provider (cache)", lines, Parse.hasWordSync(lines))
        } catch (e: Exception) { null }
    }
}
