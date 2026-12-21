package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Public GitHub releases only; never embed an access token in the APK. */
class Updater(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences("updates", Activity.MODE_PRIVATE)
    private var busy = false
    private var pending: File? = null
    private var progress: ProgressDialog? = null
    private val repo = BuildConfig.UPDATE_REPO
    private data class Update(val code: Int, val version: String, val commit: String, val url: String, val sha: String, val size: Long)
    private class HttpStatus(val code: Int, url: String) : IOException("GitHub HTTP $code: $url")
    private class ChannelUnavailable(message: String) : IOException(message)
    private fun alive() = !activity.isFinishing && !activity.isDestroyed
    fun autoCheck() { if (prefs.getBoolean("automatic", true) && repo.isNotBlank()) check(false) }
    fun menu() {
        val stable = prefs.getBoolean("stable", true)
        val automatic = prefs.getBoolean("automatic", true)
        AlertDialog.Builder(activity).setTitle("Relay / updates\n${repo.ifBlank { "not configured" }}")
            .setItems(arrayOf("Check now (${if (stable) "stable" else "nightly"})", "Channel: ${if (stable) "stable" else "nightly"} — switch", "Check on launch: ${if (automatic) "on" else "off"} — toggle")) { _, which ->
                when (which) {
                    0 -> check(true)
                    1 -> { prefs.edit().putBoolean("stable", !stable).apply(); menu() }
                    2 -> { prefs.edit().putBoolean("automatic", !automatic).apply(); menu() }
                }
            }.setNegativeButton("Close", null).show()
    }
    private fun message(title: String, text: String) {
        if (alive()) AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("OK", null).show()
    }
    private fun connect(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000; readTimeout = 20000; instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Relay-Android/${BuildConfig.VERSION_NAME}")
    }
    private fun json(url: String): JSONObject {
        val c = connect(url)
        try {
            if (c.responseCode != 200) throw HttpStatus(c.responseCode, url)
            return c.inputStream.use { input ->
                val bytes = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
                while (true) { val n = input.read(buf); if (n < 0) break; if (bytes.size() + n > 1024*1024) throw IOException("Metadata too large"); bytes.write(buf, 0, n) }
                JSONObject(bytes.toString("UTF-8"))
            }
        } finally { c.disconnect() }
    }
    private fun findUpdate(stable: Boolean): Update? {
        require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "No GitHub repository configured" }
        val endpoint = if (stable) "latest" else "tags/nightly"
        val api = "https://api.github.com/repos/$repo"
        val release = try { json("$api/releases/$endpoint") } catch (e: HttpStatus) {
            if (e.code != 404) throw e
            // A missing release and an inaccessible repository both return 404.
            try { json(api) } catch (r: HttpStatus) {
                if (r.code != 404) throw r
                throw IOException("Repository $repo is not accessible without authentication (HTTP 404). Check visibility, owner and name.")
            }
            if (stable) throw ChannelUnavailable("No stable release published for $repo. Switch to Nightly to receive development builds.")
            throw ChannelUnavailable("No nightly release published for $repo. Check Actions: the publish job must succeed on the default branch and repository variable RELAY_PUBLISH_NIGHTLY must be true.")
        }
        val tag = release.getString("tag_name")
        require(!release.optBoolean("draft") && (!stable || !release.optBoolean("prerelease")))
        val base = "https://github.com/$repo/releases/download/${Uri.encode(tag)}"
        val meta = try { json("$base/relay-update.json") } catch (e: HttpStatus) {
            if (e.code != 404) throw e
            throw IOException("Release $tag exists in $repo, but relay-update.json is missing or inaccessible (HTTP 404). Check release assets and wait until publication completes.")
        }
        require(meta.getInt("schema") == 1 && meta.getString("package") == activity.packageName) { "Invalid update manifest" }
        val code = meta.getInt("versionCode")
        if (code <= BuildConfig.VERSION_CODE) return null
        val declaredCert = meta.getString("signingCertSha256").lowercase(java.util.Locale.ROOT)
        require(declaredCert.matches(Regex("[0-9a-f]{64}")) && declaredCert == installedCertSha256()) { "Update manifest signing certificate differs from this installation" }
        val assets = meta.getJSONObject("assets")
        val abi = (Build.SUPPORTED_ABIS.toList() + "universal").firstOrNull { assets.has(it) } ?: throw IOException("No compatible APK")
        val asset = assets.getJSONObject(abi)
        val name = asset.getString("name")
        require(name == "relay-$abi.apk") { "Invalid APK name" }
        val sha = asset.getString("sha256").lowercase(); val size = asset.getLong("size")
        require(sha.matches(Regex("[0-9a-f]{64}")) && size in 1L..500_000_000L) { "Invalid APK metadata" }
        return Update(code, meta.getString("versionName"), meta.optString("commit").take(8), "$base/$name", sha, size)
    }
    fun check(manual: Boolean) {
        if (busy) { if (manual) message("Updates", "Already working…"); return }
        if (repo.isBlank()) { if (manual) message("Updates", "No GitHub repository configured at build time."); return }
        busy = true
        val stable = prefs.getBoolean("stable", true)
        worker.execute {
            val result = runCatching { findUpdate(stable) }
            activity.runOnUiThread {
                busy = false
                if (!alive()) return@runOnUiThread
                result.onSuccess { update ->
                    if (update == null) { if (manual) message("Updates", "No newer build available.") }
                    else AlertDialog.Builder(activity).setTitle("New Relay build")
                        .setMessage("Installed: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nAvailable: ${update.version} (${update.code})\nCommit: ${update.commit}\nDownload: ${update.size / 1_000_000} MB")
                        .setNegativeButton("Later", null).setPositiveButton("Download & install") { _, _ -> download(update) }.show()
                }.onFailure { if (manual) message(if (it is ChannelUnavailable) "Updates" else "Update check failed", it.message ?: "Unknown error") }
            }
        }
    }
    private fun download(update: Update) {
        if (busy) return
        busy = true
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "relay-update.apk")
        val part = File(dir, "relay-pending.apk")
        progress = ProgressDialog(activity).apply { setTitle("Relay update"); setMessage("Downloading and verifying…"); setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); max = 100; setCancelable(false); show() }
        worker.execute {
            val result = runCatching {
                target.delete(); part.delete()
                require(dir.usableSpace > update.size + 10_000_000L) { "Not enough free storage" }
                val c = connect(update.url)
                try {
                    if (c.responseCode != 200) throw IOException("APK download HTTP ${c.responseCode}")
                    val digest = MessageDigest.getInstance("SHA-256"); var total = 0L; var last = -1
                    c.inputStream.use { input -> part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw IOException("Download cancelled")
                            val n = input.read(buf); if (n < 0) break; total += n
                            if (total > update.size) throw IOException("APK exceeds expected size")
                            out.write(buf, 0, n); digest.update(buf, 0, n)
                            val pct = (total * 100 / update.size).toInt()
                            if (pct != last) { last = pct; activity.runOnUiThread { progress?.progress = pct } }
                        }
                    } }
                    require(total == update.size && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == update.sha) { "APK checksum mismatch" }
                } finally { c.disconnect() }
                verifyApk(part, update.code)
                check(part.renameTo(target)) { "Could not finalize APK" }
                target
            }
            part.delete()
            activity.runOnUiThread {
                busy = false; progress?.dismiss(); progress = null
                if (!alive()) return@runOnUiThread
                result.onSuccess { install(it) }.onFailure { message("Update failed", it.message ?: "Unknown error") }
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun installedCertSha256(): String {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val current = activity.packageManager.getPackageInfo(activity.packageName,flags)
        val signers = if (Build.VERSION.SDK_INT >= 28) current.signingInfo?.apkContentsSigners else current.signatures
        require(signers?.size == 1) { "Expected one installed signing certificate" }
        return MessageDigest.getInstance("SHA-256").digest(checkNotNull(signers).single().toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, code: Int) {
        val pm = activity.packageManager
        // Some Android releases collect archive signing certificates only when
        // GET_SIGNATURES is present, even on API 28+ (AOSP issues 159537841, 243324820).
        // Request both on newer devices; prefer current signer information when exposed.
        val flags = if (Build.VERSION.SDK_INT >= 28)
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        else PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Invalid APK")
        val version = if (Build.VERSION.SDK_INT >= 28) apk.longVersionCode else apk.versionCode.toLong()
        require(apk.packageName == activity.packageName && version == code.toLong() && version > BuildConfig.VERSION_CODE) { "APK package/version mismatch" }
        require((checkNotNull(apk.applicationInfo).flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) { "Debug APKs are not distributed as updates" }
        val signers = if (Build.VERSION.SDK_INT >= 28) {
            val info = apk.signingInfo
            if (info != null) info.apkContentsSigners else apk.signatures
        } else apk.signatures
        val signer = signers?.singleOrNull() ?: throw IOException(
            if (signers.isNullOrEmpty()) "Cannot read the APK signing certificate on this Android device."
            else "Unexpected number of APK signing certificates."
        )
        val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        // Never skip the signer comparison, even if the modern archive API is broken.
        // The installed certificate is still obtained through the existing strict check.
        require(digest == installedCertSha256()) { "APK signing certificate differs from this installation. Do not install this update." }
    }
    @Suppress("DEPRECATION")
    private fun install(file: File) {
        if (!alive()) return
        try {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                pending = file
                activity.startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")), 718)
                return
            }
            pending = null
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { message("Installation unavailable", e.message ?: "Use the Android package installer") }
    }
    fun permissionResult() {
        val file = pending ?: return; pending = null
        if (activity.packageManager.canRequestPackageInstalls()) install(file)
        else message("Updates", "Installation permission denied. You can try again from Updates.")
    }
    fun close() { worker.shutdownNow(); progress?.dismiss(); progress = null }
}
