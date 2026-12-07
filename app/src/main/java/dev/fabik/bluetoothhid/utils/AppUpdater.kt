package dev.fabik.bluetoothhid.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.fabik.bluetoothhid.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * SKYTRAC build only: in-app updates from the public GitHub repo [BuildConfig.UPDATE_REPO].
 *
 * The repo's workflow replaces one release, tag [TAG], on every push to main: title
 * "BT Scanner SKYTRAC build N (x.y.z)", asset [ASSET], and "Signing key SHA-256: ..." in its notes.
 * No token: the repo is public. Network is used only when the user taps "Check for updates".
 * Builds without an update repo (upstream, PC test builds) never show the button.
 *
 * Derived from: Leaf Watcher v0.47 Updater.kt (release check, build number from the title,
 * signing-key comparison), changed to need no token and to install through Android's own installer.
 */
class AppUpdater(context: Context) {
    private val app = context.applicationContext

    data class Available(
        val build: Long,
        val title: String,
        val url: String,
        val size: Long,
        val signing: String?
    )

    val repo: String get() = BuildConfig.UPDATE_REPO
    val installedBuild: Long get() = BuildConfig.VERSION_CODE.toLong()

    /** SHA-256 of the installed app's signing certificate, "AB:CD:..." (keytool's format). */
    fun installedSigning(): String? = signingOf(
        runCatching {
            app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull()?.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
    )

    private fun signingOf(cert: ByteArray?): String? = cert?.let {
        MessageDigest.getInstance("SHA-256").digest(it).joinToString(":") { b -> "%02X".format(b) }
    }

    private fun open(url: String): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", "BT-Scanner-SKYTRAC")
            connectTimeout = 15000
            readTimeout = 30000
        }

    /** Newer build on the update channel, or null if this one is current. Blocking: call off the main thread. */
    fun check(): Available? {
        val c = open("https://api.github.com/repos/$repo/releases/tags/$TAG").apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        when (val code = c.responseCode) {
            200 -> Unit
            404 -> throw IOException("No build published yet in $repo.")
            403, 429 -> throw IOException("GitHub is limiting checks from this network. Try again in an hour.")
            else -> throw IOException("GitHub answered $code.")
        }
        val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val title = json.optString("name")
        val build = Regex("build (\\d+)").find(title)?.groupValues?.get(1)?.toLongOrNull()
            ?: throw IOException("Release title '$title' has no build number.")
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == ASSET }
            ?: throw IOException("Release has no $ASSET.")
        val signing = Regex("Signing key SHA-256: ([0-9A-F:]{95})").find(json.optString("body"))
            ?.groupValues?.get(1)
        return if (build > installedBuild) {
            Available(build, title, apk.getString("browser_download_url"), apk.optLong("size"), signing)
        } else null
    }

    /** True when the release states a signing key and it differs from the installed app's. */
    fun keyDiffers(a: Available): Boolean =
        a.signing != null && installedSigning()?.let { it != a.signing } == true

    /** Download the APK into the app's cache. Blocking: call off the main thread. */
    fun download(a: Available, progress: (Int) -> Unit): File {
        val dir = File(app.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, ASSET)
        val c = open(a.url).apply { readTimeout = 60000 }   // GitHub redirects to its file host (https)
        if (c.responseCode != 200) throw IOException("Download failed: GitHub answered ${c.responseCode}.")
        var done = 0L
        var lastPct = -1
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (a.size > 0) {
                        val pct = (done * 100 / a.size).toInt()
                        if (pct != lastPct) { lastPct = pct; progress(pct) }
                    }
                }
            }
        }
        if (a.size > 0 && done != a.size) throw IOException("Download incomplete ($done of ${a.size} bytes). Try again.")
        return file
    }

    /**
     * Check the downloaded APK is this app, signed with the same key, then open Android's installer.
     * Returns a status line for the user.
     */
    fun install(file: File): String {
        val pm = app.packageManager
        val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "The downloaded file is not a valid app. Try again."
        if (info.packageName != app.packageName) {
            return "The download is a different app (${info.packageName}). Not installed."
        }
        val newKey = signingOf(info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray())
        if (newKey != null && newKey != installedSigning()) {
            return "This build is signed with a different key. Uninstall BT Scanner SKYTRAC once, " +
                    "then install the new build from the GitHub release page."
        }
        if (!pm.canRequestPackageInstalls()) {
            app.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:${app.packageName}".toUri()
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "Allow \"Install unknown apps\" for this app, come back, and tap Install again."
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        app.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return "Android's installer is open. Confirm there to update."
    }

    /** The release page, to download by hand. */
    val releasePage: String get() = "https://github.com/$repo/releases/tag/$TAG"

    companion object {
        const val TAG = "bt-scanner-skytrac-latest"
        const val ASSET = "BT-Scanner-SKYTRAC.apk"
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
