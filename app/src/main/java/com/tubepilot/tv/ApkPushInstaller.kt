package com.tubepilot.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Receives and verifies pushed APK updates over LAN/localhost, validates SHA-256,
 * packageId, ABIs, and signing certificate, and opens Android's package installer.
 */
object ApkPushInstaller {
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L

    fun sanitizeFileName(raw: String?): String {
        val base = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val withExt = if (cleaned.lowercase(Locale.ROOT).endsWith(".apk")) cleaned else "$cleaned.apk"
        return withExt.takeIf { it.length > 4 && !it.startsWith(".") } ?: "tubepilot-tv-update.apk"
    }

    fun normalizeSha256(raw: String?): String? {
        val clean = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        require(clean.matches(Regex("[0-9a-f]{64}"))) { "sha256 must be 64 hex chars" }
        return clean
    }

    fun receiveRawStream(
        context: Context,
        input: InputStream,
        contentLength: Long,
        fileName: String?,
        expectedSha256: String?,
        install: Boolean
    ): JSONObject {
        val appContext = context.applicationContext
        val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
        cleanupOld(dir)

        require(contentLength in 1L..MAX_APK_BYTES) {
            "Content-Length must be between 1 and $MAX_APK_BYTES"
        }
        val expectedSha = normalizeSha256(expectedSha256)
        val safeName = sanitizeFileName(fileName)
        val partFile = File(dir, "push-${UUID.randomUUID()}.apk.part")

        val actualSha = try {
            val digest = MessageDigest.getInstance("SHA-256")
            var remaining = contentLength
            val buf = ByteArray(32768)
            FileOutputStream(partFile, false).use { out ->
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) throw EOFException("Incomplete APK upload body")
                    if (n == 0) continue
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    remaining -= n
                }
            }
            hex(digest.digest())
        } catch (t: Throwable) {
            partFile.delete()
            throw t
        }

        if (expectedSha != null && actualSha != expectedSha) {
            partFile.delete()
            error("SHA-256 mismatch: got $actualSha, expected $expectedSha")
        }

        return verifyAndStage(appContext, dir, partFile, safeName, actualSha, install)
    }

    @Suppress("DEPRECATION")
    private fun verifyAndStage(
        appContext: Context,
        dir: File,
        partFile: File,
        targetName: String,
        sha256Hex: String,
        install: Boolean
    ): JSONObject {
        try {
            val pm = appContext.packageManager
            val flags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val archive = pm.getPackageArchiveInfo(partFile.absolutePath, flags)
                ?: error("Uploaded file is not a valid Android APK")
            require(archive.packageName == appContext.packageName) {
                "Package ID mismatch: ${archive.packageName} != ${appContext.packageName}"
            }
            val minSdk = if (Build.VERSION.SDK_INT >= 24) archive.applicationInfo?.minSdkVersion ?: 1 else 1
            require(minSdk <= Build.VERSION.SDK_INT) {
                "APK minSdk=$minSdk exceeds device SDK ${Build.VERSION.SDK_INT}"
            }

            val nativeAbis = ZipFile(partFile).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("lib/") && it.endsWith(".so") }
                    .mapNotNull { it.split('/').getOrNull(1) }
                    .toSet()
            }
            if (nativeAbis.isNotEmpty()) {
                require(nativeAbis.any { it in Build.SUPPORTED_ABIS }) {
                    "APK ABIs $nativeAbis incompatible with device ABIs ${Build.SUPPORTED_ABIS.toList()}"
                }
            }

            val installedInfo = pm.getPackageInfo(appContext.packageName, flags)
            val installedSigners = extractSigners(installedInfo)
            val archiveSigners = extractSigners(archive)
            require(installedSigners.isNotEmpty() && archiveSigners == installedSigners) {
                "APK signing certificate does not match installed app certificate"
            }

            val readyFile = File(dir, targetName)
            if (readyFile.exists()) readyFile.delete()
            check(partFile.renameTo(readyFile)) { "Failed to stage APK ${readyFile.name}" }

            val archiveVersionCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
            val archiveVersionName = archive.versionName.orEmpty()
            val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                pm.canRequestPackageInstalls()
            } else true

            var installerLaunched = false
            if (install) {
                installerLaunched = launchInstaller(appContext, readyFile)
            }

            return JSONObject()
                .put("verified", true)
                .put("fileName", readyFile.name)
                .put("sizeBytes", readyFile.length())
                .put("sha256", sha256Hex)
                .put("versionCode", archiveVersionCode)
                .put("versionName", archiveVersionName)
                .put("abis", JSONArray(nativeAbis.toList()))
                .put("canRequestPackageInstalls", canInstall)
                .put("installerLaunched", installerLaunched)
        } catch (t: Throwable) {
            partFile.delete()
            throw t
        }
    }

    private fun launchInstaller(appContext: Context, apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.updatefiles", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun extractSigners(info: PackageInfo): Set<String> {
        val modern = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null
        val signatures = modern?.takeIf { it.isNotEmpty() } ?: info.signatures
        return signatures.orEmpty().map {
            hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
        }.toSet()
    }

    private fun cleanupOld(dir: File) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f ->
            if (now - f.lastModified() > 2 * 3_600_000L) {
                runCatching { f.delete() }
            }
        }
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
