package de.nova.player.update

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import de.nova.player.core.Net
import de.nova.player.data.Diagnose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

class UpdateError(message: String) : Exception(message)

data class UpdateRelease(
    val tag: String,
    val name: String,
    val apkUrl: String,
    val apkSize: Long,
    val notes: String
)

/**
 * Reads the newest release from a GitHub repository, loads the APK and hands it
 * to the Android package installer. The installer of the TV does the rest.
 */
object Updater {

    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val API = "https://api.github.com/repos"

    // Safety stop for the page loop. 1000 releases are far more than any repo.
    private const val MAX_RELEASE_PAGES = 10

    fun currentVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "0.1.0" }

    suspend fun latest(repo: String): UpdateRelease = withContext(Dispatchers.IO) {
        val clean = repo.trim().removePrefix("https://github.com/").trim('/')
        if (!clean.contains('/')) throw UpdateError("Bitte owner/repo angeben, z. B. name/nova")
        val found = mutableListOf<UpdateRelease>()
        var page = 1
        while (page <= MAX_RELEASE_PAGES) {
            val parsed = UpdateReleases.parsePage(fetchReleases(clean, page))
            if (parsed.rawCount == 0) {
                if (page == 1) throw UpdateError("Dieses Repository hat noch kein Release.")
                break
            }
            found += parsed.releases
            if (parsed.rawCount < UpdateReleases.PAGE_SIZE) break
            page += 1
        }
        // GitHub lists releases by creation date. Take the highest version,
        // also when several newer versions exist or an older one is newer.
        val release = UpdateReleases.newest(found)
            ?: throw UpdateError("Das Release hat keine APK-Datei.")
        // The APK is only loaded over a safe connection.
        if (!release.apkUrl.startsWith("https://", ignoreCase = true)) {
            throw UpdateError("Der Download-Link des Releases ist nicht sicher.")
        }
        release
    }

    private fun fetchReleases(clean: String, page: Int): String = try {
        val request = Request.Builder()
            .url("$API/$clean/releases?per_page=${UpdateReleases.PAGE_SIZE}&page=$page")
            .header("User-Agent", Net.UA)
            .header("Accept", "application/vnd.github+json")
            .build()
        Net.apiClient.newCall(request).execute().use { resp ->
            when {
                resp.isSuccessful -> resp.body?.string().orEmpty()
                resp.code == 404 -> throw UpdateError("Repository oder Release nicht gefunden")
                resp.code == 403 -> throw UpdateError("GitHub begrenzt die Anfragen. Später erneut versuchen.")
                else -> throw UpdateError("GitHub antwortet mit Fehler ${resp.code}")
            }
        }
    } catch (e: UpdateError) {
        throw e
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (t: Throwable) {
        Diagnose.record("Update", t)
        throw UpdateError("Kein Netz oder GitHub nicht erreichbar.")
    }

    /** One APK per release tag, so two loads never delete each other's file. */
    private fun apkFile(context: Context, release: UpdateRelease): File {
        val safe = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifBlank { "update" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(dir, "nova-update-$safe.apk")
    }

    /**
     * An already loaded APK for [release], e.g. from a finished download. A
     * partial or broken file is not used, so a retry downloads again.
     */
    fun cachedApk(context: Context, release: UpdateRelease): File? =
        apkFile(context, release).takeIf {
            it.isFile && it.length() >= MIN_APK_BYTES && signaturesMatch(context, it)
        }

    /**
     * Loads the APK into the cache and reports the percent it has done.
     * [keepGoing] is asked during the download, so a quiet background load can
     * stop when the connection changes. Null means no check.
     */
    suspend fun download(
        context: Context,
        release: UpdateRelease,
        onProgress: (Int) -> Unit,
        keepGoing: (() -> Boolean)? = null
    ): File = withContext(Dispatchers.IO) {
        if (!release.apkUrl.startsWith("https://", ignoreCase = true)) {
            throw UpdateError("Der Download-Link des Releases ist nicht sicher.")
        }
        val target = apkFile(context, release)
        // Load into a temp file first. Only a complete file gets the final
        // name, so a killed download never looks like a finished one.
        val part = File(target.parentFile, target.name + ".part")
        val request = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", Net.UA)
            .header("Accept", "application/octet-stream")
            .build()
        try {
            Net.apiClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateError("Download fehlgeschlagen: HTTP ${resp.code}")
                val total = resp.body?.contentLength()?.takeIf { it > 0 } ?: release.apkSize
                resp.body?.byteStream()?.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var last = -1
                        var checked = 0L
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (keepGoing != null && done - checked >= GUARD_BYTES) {
                                checked = done
                                if (!keepGoing()) throw UpdateError("Download abgebrochen.")
                            }
                            if (total > 0) {
                                val percent = ((done * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != last) {
                                    last = percent
                                    onProgress(percent)
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: UpdateError) {
            runCatching { part.delete() }
            throw e
        } catch (c: kotlinx.coroutines.CancellationException) {
            runCatching { part.delete() }
            throw c
        } catch (t: Throwable) {
            Diagnose.record("Update", t)
            runCatching { part.delete() }
            throw UpdateError("Download abgebrochen.")
        }
        if (part.length() < MIN_APK_BYTES) {
            runCatching { part.delete() }
            throw UpdateError("Die geladene Datei ist zu klein.")
        }
        if (target.exists() && !target.delete()) {
            runCatching { part.delete() }
            throw UpdateError("Download abgebrochen.")
        }
        if (!part.renameTo(target)) {
            runCatching { part.delete() }
            throw UpdateError("Download abgebrochen.")
        }
        target
    }

    private const val MIN_APK_BYTES = 1024L * 1024L

    /** How much data is loaded between two checks of [download]'s keepGoing. */
    private const val GUARD_BYTES = 512L * 1024L

    /**
     * Android only installs an update when the key is the same. This check gives a
     * clear message instead of the short "App nicht installiert" of the installer.
     */
    fun signaturesMatch(context: Context, apk: File): Boolean {
        val pm = context.packageManager
        val flags = signingFlags()
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
            ?: return true
        val wanted = fingerprints(archive)
        val have = fingerprints(installed)
        // Android 9 to 12 read no certificate from an APK file when only
        // GET_SIGNING_CERTIFICATES is set. If one side stays empty, the system
        // installer decides. It rejects a wrong key on its own.
        if (wanted.isEmpty() || have.isEmpty()) return true
        return wanted.any { it in have }
    }

    /** Short certificate data for the diagnose log. */
    fun signatureDetails(context: Context, apk: File): String {
        val pm = context.packageManager
        val flags = signingFlags()
        val archive = runCatching { pm.getPackageArchiveInfo(apk.absolutePath, flags) }.getOrNull()
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
        fun show(info: PackageInfo?): String {
            val prints = info?.let { fingerprints(it) }.orEmpty()
            val text = if (prints.isEmpty()) "?" else prints.joinToString(",") { it.take(12) }
            return "${info?.packageName ?: "?"} $text"
        }
        return "App=${show(installed)}; APK=${show(archive)}"
    }

    @SuppressLint("SetWorldReadable")
    private fun makeReadableForOldInstaller(apk: File) {
        runCatching { apk.setReadable(true, false) }
    }

    // Android 9 to 12 fill PackageInfo.signingInfo from an APK file only when
    // GET_SIGNATURES is set too, so both flags are passed together.
    @Suppress("DEPRECATION")
    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun fingerprints(info: PackageInfo): Set<String> {
        val certs = mutableListOf<Signature>()
        if (Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo
            if (signing != null) {
                certs += signing.apkContentsSigners.orEmpty()
                certs += signing.signingCertificateHistory.orEmpty()
            }
        }
        info.signatures?.let { certs += it }
        return certs.mapTo(mutableSetOf()) {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b ->
                "%02x".format(b)
            }
        }
    }

    fun canInstall(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
        } else {
            true
        }

    /** Opens the system switch for "install unknown apps". */
    fun openInstallPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun install(context: Context, apk: File) {
        val uri = if (Build.VERSION.SDK_INT >= 24) {
            FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        } else {
            // Android 7 and older installers read the APK as a file path, so it
            // must be readable. Newer Android gets a temporary URI grant and
            // the file stays private.
            makeReadableForOldInstaller(apk)
            Uri.fromFile(apk)
        }
        Diagnose.log(
            "Update",
            "Installer-Start: APK=${apk.name}, ${apk.length()} Bytes, Android ${Build.VERSION.SDK_INT}, " +
                "Uri=$uri"
        )
        fun installIntent(action: String) = Intent(action)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            .also { if (Build.VERSION.SDK_INT >= 24) it.clipData = ClipData.newRawUri("", uri) }

        fun tryStart(action: String, label: String): Throwable? {
            val intent = installIntent(action)
            val handler = runCatching {
                intent.resolveActivity(context.packageManager)
                    ?.packageName ?: "keiner"
            }.getOrNull() ?: "keiner"
            val error = runCatching { context.startActivity(intent) }.exceptionOrNull()
            if (error == null) {
                Diagnose.log(
                    "Update",
                    "Installer gestartet: $label, Handler=$handler, Flags=${intent.flags}, " +
                        "Extras=${intent.extras?.keySet()?.joinToString(",").orEmpty()}"
                )
            } else {
                Diagnose.log(
                    "Update",
                    "Installer nicht gestartet: $label, Handler=$handler, " +
                        "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
            }
            return error
        }

        // Some Fire TV versions do not answer ACTION_VIEW. The package
        // installer intent is the fallback, like in Streamflix.
        if (tryStart(Intent.ACTION_VIEW, "ACTION_VIEW") == null) return
        if (tryStart(Intent.ACTION_INSTALL_PACKAGE, "ACTION_INSTALL_PACKAGE") == null) return
        throw UpdateError("Der Fire TV hat keinen Installer für APK-Dateien gefunden.")
    }
}
