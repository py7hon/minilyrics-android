package com.iqbalrifai.minilyrics

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * Self-update from GitHub Releases (py7hon/minilyrics-android).
 *
 * The app is sideloaded, so Android never updates it on its own. This
 * checks the latest GitHub Release, compares its tag with the installed
 * version, downloads minilyrics-release.apk and hands it to the system
 * PackageInstaller (the user still confirms the install on screen).
 * No account, no extra dependency: HttpURLConnection + org.json only.
 */
object Updater {
    const val REPO = "py7hon/minilyrics-android"
    const val API_LATEST =
        "https://api.github.com/repos/py7hon/minilyrics-android/releases/latest"
    const val RELEASE_ASSET = "minilyrics-release.apk"

    data class Release(
        val tag: String,
        val version: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
    )

    sealed class CheckResult {
        data class Available(val release: Release) : CheckResult()
        object UpToDate : CheckResult()
        object Failed : CheckResult()
    }

    enum class InstallStart { OK, NEEDS_PERMISSION, FAILED }

    /** Installed version as (versionName, versionCode), e.g. ("1.23", 24). */
    fun currentVersion(ctx: Context): Pair<String, Long> = try {
        val pi = if (Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageInfo(
                ctx.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
            else pi.versionCode.toLong()
        (pi.versionName ?: "0") to code
    } catch (e: Exception) {
        "0" to 0L
    }

    fun currentVersionName(ctx: Context): String = currentVersion(ctx).first

    /** Semantic version compare: >0 if [a] is newer, 0 if equal, <0 if older. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> {
            val clean = v.trim().trimStart('v', 'V')
                .substringBefore('-').substringBefore('+')
            return clean.split('.').map {
                it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0
            }
        }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = (pa.getOrNull(i) ?: 0) - (pb.getOrNull(i) ?: 0)
            if (d != 0) return d
        }
        return 0
    }

    /** Latest GitHub Release that carries the release APK, or null. */
    fun checkLatest(): Release? {
        return try {
            val json = Http.get(API_LATEST,
                mapOf("Accept" to "application/vnd.github+json")) ?: return null
            val o = JSONObject(json)
            val tag = o.optString("tag_name", "")
            if (tag.isBlank()) return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name") == RELEASE_ASSET) {
                    val url = a.optString("browser_download_url", "")
                    if (url.isBlank()) return null
                    return Release(tag, tag.trimStart('v', 'V'), url,
                        a.optLong("size", 0))
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Is there a newer release than the installed build? */
    fun checkForUpdate(ctx: Context): CheckResult {
        val latest = checkLatest() ?: return CheckResult.Failed
        return if (compareVersions(latest.version, currentVersionName(ctx)) > 0)
            CheckResult.Available(latest) else CheckResult.UpToDate
    }

    /**
     * Download the APK to the app cache dir. [onProgress] gets
     * (downloadedBytes, totalBytes) with total -1 when unknown.
     * Returns the file, or null on any failure. Runs on the caller thread.
     */
    fun downloadApk(
        ctx: Context,
        url: String,
        onProgress: (Long, Long) -> Unit,
    ): File? {
        val out = File(ctx.cacheDir, "update.apk")
        return try {
            out.delete()
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent",
                "MiniLyricsAndroid/1.0 (floating lyrics; contact: local app)")
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) return null
            val total = c.contentLengthLong
            var done = 0L
            val buf = ByteArray(8192)
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            if (done == 0L) {
                out.delete()
                null
            } else out
        } catch (e: Exception) {
            out.delete()
            null
        }
    }

    /**
     * Hand the downloaded APK to the system installer. The system still
     * shows its own install confirmation — nothing installs silently.
     */
    fun installApk(activity: Activity, apk: File): InstallStart {
        val pm = activity.packageManager
        if (!pm.canRequestPackageInstalls()) return InstallStart.NEEDS_PERMISSION
        return try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = pm.packageInstaller.createSession(params)
            pm.packageInstaller.openSession(sessionId).use { session ->
                session.openWrite("apk", 0, -1).use { out ->
                    FileInputStream(apk).use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(activity, MainActivity::class.java)
                val pi = PendingIntent.getActivity(activity, sessionId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pi.intentSender)
            }
            InstallStart.OK
        } catch (e: Exception) {
            InstallStart.FAILED
        }
    }

    /** Open the system screen where the user allows unknown-app installs. */
    fun openInstallSettings(activity: Activity) {
        try {
            activity.startActivity(Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.packageName)))
        } catch (e: Exception) {
            /* Best effort: the user can enable it manually in Settings. */
        }
    }
}
