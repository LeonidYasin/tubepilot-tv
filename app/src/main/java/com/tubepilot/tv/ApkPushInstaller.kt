package com.tubepilot.tv

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Receives and verifies pushed APK updates over LAN/localhost, validates SHA-256,
 * packageId, ABIs, and signing certificate, persists honest install status, posts a
 * high-priority confirmation notification, and launches Android's package installer
 * only when permitted and in foreground.
 */
object ApkPushInstaller {
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L
    private const val PREFS_NAME = "tubepilot_ota_state"
    private const val CHANNEL_ID = "tubepilot_updates"
    private const val NOTIFICATION_ID = 4778
    const val EXTRA_OTA_ACTION = "tp_ota_action"
    const val ACTION_PROMPT = "prompt"

    @Volatile
    var isAppForeground: Boolean = false

    @Volatile
    private var foregroundActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var activeDialog: AlertDialog? = null

    @Volatile
    private var activeNativeDialog: android.app.AlertDialog? = null

    @Volatile
    private var awaitingPermissionSettingsReturn: Boolean = false

    private fun runOnMainUi(action: () -> Unit) {
        Handler(Looper.getMainLooper()).post(action)
    }

    fun setForegroundActivity(activity: Activity?, active: Boolean) {
        if (active && activity != null) {
            isAppForeground = true
            foregroundActivityRef = WeakReference(activity)
        } else {
            val cur = foregroundActivityRef?.get()
            if (cur == null || cur === activity) {
                isAppForeground = false
                if (cur === activity) {
                    foregroundActivityRef = null
                }
            }
        }
    }

    private fun currentForegroundActivity(): Activity? =
        foregroundActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    data class InstallPlan(
        val status: String,
        val installerLaunched: Boolean,
        val reason: String,
        val message: String,
        val shouldOpenInstallerNow: Boolean,
        val shouldPostNotification: Boolean
    )

    data class ReconciledState(
        val status: String,
        val verifiedInstalled: Boolean,
        val reason: String,
        val message: String
    )

    fun resolveInstallPlan(
        installRequested: Boolean,
        canRequestInstalls: Boolean,
        appInForeground: Boolean,
        notificationsEnabled: Boolean,
        targetVersionName: String,
        targetVersionCode: Long,
        currentVersionCode: Long
    ): InstallPlan {
        if (!installRequested) {
            return InstallPlan(
                status = "staged",
                installerLaunched = false,
                reason = "install_not_requested",
                message = "APK v$targetVersionName проверен и сохранён без запуска установки",
                shouldOpenInstallerNow = false,
                shouldPostNotification = false
            )
        }
        if (targetVersionCode > 0L && currentVersionCode == targetVersionCode) {
            return InstallPlan(
                status = "same_version_staged",
                installerLaunched = false,
                reason = "already_on_target_version",
                message = "Версия v$targetVersionName (code $targetVersionCode) уже установлена; подтвердите переустановку вручную в приложении",
                shouldOpenInstallerNow = false,
                shouldPostNotification = true
            )
        }
        if (!canRequestInstalls) {
            val notifHint = if (notificationsEnabled) {
                "Отправлено уведомление с переходом в настройки."
            } else {
                "Уведомления отключены — откройте TubePilot TV вручную."
            }
            return InstallPlan(
                status = "awaiting_permission",
                installerLaunched = false,
                reason = "unknown_sources_permission_required",
                message = "Не выдано разрешение «Установка неизвестных приложений» для TubePilot TV (v$targetVersionName). $notifHint",
                shouldOpenInstallerNow = false,
                shouldPostNotification = true
            )
        }
        if (!appInForeground) {
            return if (notificationsEnabled) {
                InstallPlan(
                    status = "pending_user_confirmation",
                    installerLaunched = false,
                    reason = "app_in_background_notification_posted",
                    message = "Приложение в фоне — системный установщик не запускался. Отправлено уведомление для подтверждения установки v$targetVersionName.",
                    shouldOpenInstallerNow = false,
                    shouldPostNotification = true
                )
            } else {
                InstallPlan(
                    status = "pending_user_confirmation",
                    installerLaunched = false,
                    reason = "app_in_background_notifications_disabled",
                    message = "Приложение в фоне и уведомления отключены — откройте TubePilot TV вручную для подтверждения установки v$targetVersionName.",
                    shouldOpenInstallerNow = false,
                    shouldPostNotification = true
                )
            }
        }
        return InstallPlan(
            status = "installer_opened",
            installerLaunched = true,
            reason = "awaiting_user_tap_in_installer",
            message = "Открыто системное окно установки v$targetVersionName — ожидается подтверждение пользователя",
            shouldOpenInstallerNow = true,
            shouldPostNotification = true
        )
    }

    fun reconcilePersistedState(
        savedStatus: String,
        savedReason: String,
        savedMessage: String,
        pendingVersionCode: Long,
        pendingVersionName: String,
        currentVersionCode: Long,
        stagedFileExists: Boolean
    ): ReconciledState {
        if (savedStatus.isBlank() || savedStatus == "none") {
            return ReconciledState(
                status = "none",
                verifiedInstalled = false,
                reason = "no_pending_update",
                message = "Нет ожидающих обновлений"
            )
        }
        if (pendingVersionCode > 0L && currentVersionCode >= pendingVersionCode && savedStatus != "same_version_staged") {
            return ReconciledState(
                status = "installed",
                verifiedInstalled = true,
                reason = "version_code_reached",
                message = "Обновление v$pendingVersionName (code $pendingVersionCode) успешно установлено"
            )
        }
        if (savedStatus == "installed") {
            return ReconciledState(
                status = "installed",
                verifiedInstalled = true,
                reason = savedReason.ifBlank { "version_code_reached" },
                message = savedMessage.ifBlank { "Обновление v$pendingVersionName установлено" }
            )
        }
        if (!stagedFileExists) {
            return ReconciledState(
                status = "expired_or_missing",
                verifiedInstalled = false,
                reason = "staged_apk_missing",
                message = "Файл обновления v$pendingVersionName был удалён или устарел до установки"
            )
        }
        return ReconciledState(
            status = savedStatus,
            verifiedInstalled = false,
            reason = savedReason,
            message = savedMessage
        )
    }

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
            val canInstall = canRequestPackageInstalls(appContext)
            val notificationsEnabled = areNotificationsEnabled(appContext)
            val fgActivity = currentForegroundActivity()
            val inForeground = isAppForeground || fgActivity != null

            val plan = resolveInstallPlan(
                installRequested = install,
                canRequestInstalls = canInstall,
                appInForeground = inForeground,
                notificationsEnabled = notificationsEnabled,
                targetVersionName = archiveVersionName,
                targetVersionCode = archiveVersionCode,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong()
            )

            var finalStatus = plan.status
            var finalReason = plan.reason
            var finalMessage = plan.message
            var installerLaunched = false
            var launchError = ""

            if (plan.shouldOpenInstallerNow) {
                val launchRes = launchInstaller(fgActivity ?: appContext, readyFile)
                installerLaunched = launchRes.first
                launchError = launchRes.second
                if (!installerLaunched) {
                    finalStatus = "launch_failed"
                    finalReason = "installer_intent_failed"
                    finalMessage = "Не удалось открыть системный установщик: $launchError"
                }
            }

            val notificationPosted = if (plan.shouldPostNotification) {
                postUpdateNotification(
                    context = appContext,
                    versionName = archiveVersionName,
                    versionCode = archiveVersionCode,
                    needsPermission = !canInstall,
                    installerAlreadyOpened = installerLaunched
                )
            } else {
                false
            }

            val nowMs = System.currentTimeMillis()
            prefs(appContext).edit()
                .putString("fileName", readyFile.name)
                .putString("stagedPath", readyFile.absolutePath)
                .putLong("sizeBytes", readyFile.length())
                .putString("sha256", sha256Hex)
                .putLong("versionCode", archiveVersionCode)
                .putString("versionName", archiveVersionName)
                .putString("status", finalStatus)
                .putString("reason", finalReason)
                .putString("message", finalMessage)
                .putBoolean("canRequestPackageInstalls", canInstall)
                .putBoolean("appInForeground", inForeground)
                .putBoolean("notificationsEnabled", notificationsEnabled)
                .putBoolean("notificationPosted", notificationPosted)
                .putBoolean("installerLaunched", installerLaunched)
                .putLong("updatedAtMs", nowMs)
                .putBoolean("dismissed", false)
                .apply()

            TelemetryLogBuffer.record(
                "OTA",
                "v$archiveVersionName ($archiveVersionCode): status=$finalStatus reason=$finalReason launched=$installerLaunched fg=$inForeground canInstall=$canInstall notifPosted=$notificationPosted",
                isError = finalStatus == "launch_failed"
            )

            fgActivity?.let { act ->
                runOnMainUi {
                    if (act.isFinishing || act.isDestroyed) return@runOnMainUi
                    if (act is TvMainActivity) {
                        act.onOtaUpdateStaged()
                    }
                    if (install && (!installerLaunched || !canInstall || finalStatus == "same_version_staged")) {
                        if (activeDialog?.isShowing != true && activeNativeDialog?.isShowing != true) {
                            showConfirmationDialog(act, readyFile, archiveVersionName, archiveVersionCode)
                        }
                    }
                }
            }

            return JSONObject()
                .put("verified", true)
                .put("verifiedInstalled", false)
                .put("status", finalStatus)
                .put("reason", finalReason)
                .put("message", finalMessage)
                .put("fileName", readyFile.name)
                .put("sizeBytes", readyFile.length())
                .put("sha256", sha256Hex)
                .put("currentVersionCode", BuildConfig.VERSION_CODE)
                .put("currentVersionName", BuildConfig.VERSION_NAME)
                .put("versionCode", archiveVersionCode)
                .put("versionName", archiveVersionName)
                .put("abis", JSONArray(nativeAbis.toList()))
                .put("canRequestPackageInstalls", canInstall)
                .put("appInForeground", inForeground)
                .put("notificationsEnabled", notificationsEnabled)
                .put("notificationPosted", notificationPosted)
                .put("installerLaunched", installerLaunched)
                .put("launchError", launchError)
                .put("updatedAtMs", nowMs)
        } catch (t: Throwable) {
            partFile.delete()
            TelemetryLogBuffer.record("OTA", "Failed to verify pushed APK: ${t.message}", isError = true)
            throw t
        }
    }

    fun getStatusJson(context: Context): JSONObject {
        val appContext = context.applicationContext
        val p = prefs(appContext)
        val savedStatus = p.getString("status", "none").orEmpty()
        val savedReason = p.getString("reason", "").orEmpty()
        val savedMessage = p.getString("message", "").orEmpty()
        val pendingVersionCode = p.getLong("versionCode", 0L)
        val pendingVersionName = p.getString("versionName", "").orEmpty()
        val stagedPath = p.getString("stagedPath", "").orEmpty()
        val stagedFile = stagedPath.takeIf { it.isNotBlank() }?.let { File(it) }
        val stagedExists = stagedFile?.isFile == true

        val reconciled = reconcilePersistedState(
            savedStatus = savedStatus,
            savedReason = savedReason,
            savedMessage = savedMessage,
            pendingVersionCode = pendingVersionCode,
            pendingVersionName = pendingVersionName,
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            stagedFileExists = stagedExists
        )

        if (reconciled.status == "installed" && savedStatus != "installed") {
            p.edit()
                .putString("status", "installed")
                .putString("reason", reconciled.reason)
                .putString("message", reconciled.message)
                .putLong("updatedAtMs", System.currentTimeMillis())
                .putBoolean("dismissed", true)
                .apply()
            stagedFile?.delete()
            cancelUpdateNotification(appContext)
            TelemetryLogBuffer.record("OTA", "Confirmed installed: v$pendingVersionName (code $pendingVersionCode)")
        } else if (reconciled.status == "expired_or_missing" && savedStatus != "expired_or_missing") {
            p.edit()
                .putString("status", "expired_or_missing")
                .putString("reason", reconciled.reason)
                .putString("message", reconciled.message)
                .putLong("updatedAtMs", System.currentTimeMillis())
                .apply()
            cancelUpdateNotification(appContext)
        }

        val canInstall = canRequestPackageInstalls(appContext)
        val notificationsEnabled = areNotificationsEnabled(appContext)

        return JSONObject()
            .put("status", reconciled.status)
            .put("verifiedInstalled", reconciled.verifiedInstalled)
            .put("reason", reconciled.reason)
            .put("message", reconciled.message)
            .put("currentVersionCode", BuildConfig.VERSION_CODE)
            .put("currentVersionName", BuildConfig.VERSION_NAME)
            .put("pendingVersionCode", pendingVersionCode)
            .put("pendingVersionName", pendingVersionName)
            .put("fileName", p.getString("fileName", "").orEmpty())
            .put("sizeBytes", p.getLong("sizeBytes", 0L))
            .put("sha256", p.getString("sha256", "").orEmpty())
            .put("stagedFileExists", stagedExists)
            .put("canRequestPackageInstalls", canInstall)
            .put("appInForeground", isAppForeground)
            .put("notificationsEnabled", notificationsEnabled)
            .put("notificationPosted", p.getBoolean("notificationPosted", false))
            .put("installerLaunched", p.getBoolean("installerLaunched", false))
            .put("updatedAtMs", p.getLong("updatedAtMs", 0L))
    }

    fun getPendingVersionName(context: Context): String? {
        val st = getStatusJson(context)
        val status = st.optString("status")
        if (status == "none" || status == "installed" || status == "expired_or_missing" || status == "cancelled_by_user") {
            return null
        }
        if (!st.optBoolean("stagedFileExists", false)) return null
        val vName = st.optString("pendingVersionName", "").trim()
        return vName.takeIf { it.isNotBlank() }
    }

    fun triggerPendingUpdate(activity: Activity) {
        val st = getStatusJson(activity)
        val p = prefs(activity)
        val stagedPath = p.getString("stagedPath", "").orEmpty()
        val stagedFile = stagedPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (stagedFile == null || !stagedFile.isFile || !st.optBoolean("stagedFileExists", false)) {
            android.widget.Toast.makeText(activity, "Файл обновления не найден", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val pendingCode = p.getLong("versionCode", 0L)
        val pendingName = p.getString("versionName", "").orEmpty()
        showConfirmationDialog(activity, stagedFile, pendingName, pendingCode)
    }

    fun checkPendingUpdateOnResume(activity: Activity, intent: Intent?) {
        val statusObj = getStatusJson(activity)
        val status = statusObj.optString("status")
        val explicitPrompt = intent?.getStringExtra(EXTRA_OTA_ACTION) == ACTION_PROMPT
        if (explicitPrompt) {
            intent?.removeExtra(EXTRA_OTA_ACTION)
        }
        val p = prefs(activity)
        val stagedPath = p.getString("stagedPath", "").orEmpty()
        val stagedFile = stagedPath.takeIf { it.isNotBlank() }?.let { File(it) } ?: return
        if (!stagedFile.isFile) return

        val pendingCode = p.getLong("versionCode", 0L)
        val pendingName = p.getString("versionName", "").orEmpty()
        val currentCode = BuildConfig.VERSION_CODE.toLong()
        if (pendingCode <= 0L || (currentCode >= pendingCode && status != "same_version_staged")) {
            return
        }

        if (awaitingPermissionSettingsReturn) {
            awaitingPermissionSettingsReturn = false
            if (canRequestPackageInstalls(activity)) {
                launchStagedWithStateUpdate(activity, stagedFile, pendingName, pendingCode)
                return
            }
        }

        val dismissed = p.getBoolean("dismissed", false)
        if (!explicitPrompt && dismissed) return
        if (!explicitPrompt && status == "installer_opened") return
        if (activeDialog?.isShowing == true || activeNativeDialog?.isShowing == true) return

        showConfirmationDialog(activity, stagedFile, pendingName, pendingCode)
    }

    private fun showConfirmationDialog(
        activity: Activity,
        stagedFile: File,
        versionName: String,
        versionCode: Long
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val canInstall = canRequestPackageInstalls(activity)
        val title = if (canInstall) {
            "Обновить TubePilot TV до v$versionName?"
        } else {
            "Нужно разрешение для обновления v$versionName"
        }
        val body = buildString {
            appendLine("Получено и проверено обновление TubePilot TV v$versionName (code $versionCode).")
            appendLine("Текущая версия: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}).")
            appendLine()
            if (canInstall) {
                append("Нажмите «Установить», чтобы открыть системный установщик Android и подтвердить обновление.")
            } else {
                append("У TubePilot TV пока нет разрешения «Установка неизвестных приложений». Нажмите «Разрешить», чтобы открыть системные настройки и включить его.")
            }
        }

        val positiveLabel = if (canInstall) "Установить" else "Разрешить"
        val onConfirm = {
            if (canRequestPackageInstalls(activity)) {
                launchStagedWithStateUpdate(activity, stagedFile, versionName, versionCode)
            } else {
                awaitingPermissionSettingsReturn = true
                openUnknownSourcesSettings(activity)
                prefs(activity).edit()
                    .putString("status", "awaiting_permission")
                    .putString("reason", "permission_settings_opened")
                    .putString("message", "Открыты настройки «Установка неизвестных приложений» для v$versionName")
                    .putLong("updatedAtMs", System.currentTimeMillis())
                    .putBoolean("dismissed", false)
                    .apply()
            }
        }
        val onLater = {
            prefs(activity).edit()
                .putBoolean("dismissed", true)
                .putString("status", "pending_user_confirmation")
                .putString("reason", "deferred_by_user")
                .putString("message", "Пользователь отложил установку v$versionName")
                .putLong("updatedAtMs", System.currentTimeMillis())
                .apply()
            if (activity is TvMainActivity) {
                activity.onOtaUpdateStaged()
            }
        }
        val onDelete = {
            stagedFile.delete()
            cancelUpdateNotification(activity)
            prefs(activity).edit()
                .putString("status", "cancelled_by_user")
                .putString("reason", "deleted_by_user")
                .putString("message", "Пользователь удалил файл обновления v$versionName")
                .putString("stagedPath", "")
                .putLong("updatedAtMs", System.currentTimeMillis())
                .putBoolean("dismissed", true)
                .apply()
            if (activity is TvMainActivity) {
                activity.onOtaUpdateStaged()
            }
        }

        if (activity is AppCompatActivity) {
            val dialog = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(body)
                .setCancelable(true)
                .setPositiveButton(positiveLabel) { d, _ ->
                    d.dismiss()
                    activeDialog = null
                    onConfirm()
                }
                .setNeutralButton("Позже") { d, _ ->
                    d.dismiss()
                    activeDialog = null
                    onLater()
                }
                .setNegativeButton("Удалить") { d, _ ->
                    d.dismiss()
                    activeDialog = null
                    onDelete()
                }
                .create()
            dialog.setOnDismissListener {
                if (activeDialog === dialog) activeDialog = null
            }
            activeDialog = dialog
            dialog.show()
        } else {
            val dialog = android.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(body)
                .setCancelable(true)
                .setPositiveButton(positiveLabel) { d, _ ->
                    d.dismiss()
                    activeNativeDialog = null
                    onConfirm()
                }
                .setNeutralButton("Позже") { d, _ ->
                    d.dismiss()
                    activeNativeDialog = null
                    onLater()
                }
                .setNegativeButton("Удалить") { d, _ ->
                    d.dismiss()
                    activeNativeDialog = null
                    onDelete()
                }
                .create()
            dialog.setOnDismissListener {
                if (activeNativeDialog === dialog) activeNativeDialog = null
            }
            activeNativeDialog = dialog
            dialog.show()
        }
    }

    private fun launchStagedWithStateUpdate(
        context: Context,
        stagedFile: File,
        versionName: String,
        versionCode: Long
    ) {
        val (launched, err) = launchInstaller(context, stagedFile)
        val status = if (launched) "installer_opened" else "launch_failed"
        val reason = if (launched) "awaiting_user_tap_in_installer" else "installer_intent_failed"
        val message = if (launched) {
            "Открыто системное окно установки v$versionName — ожидается подтверждение пользователя"
        } else {
            "Не удалось открыть системный установщик: $err"
        }
        prefs(context).edit()
            .putString("status", status)
            .putString("reason", reason)
            .putString("message", message)
            .putBoolean("installerLaunched", launched)
            .putBoolean("canRequestPackageInstalls", canRequestPackageInstalls(context))
            .putLong("updatedAtMs", System.currentTimeMillis())
            .putBoolean("dismissed", launched)
            .apply()
        TelemetryLogBuffer.record("OTA", "Manual confirm launch v$versionName ($versionCode): $status ($reason)", isError = !launched)
    }

    private fun openUnknownSourcesSettings(context: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }

    private fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    private fun areNotificationsEnabled(context: Context): Boolean {
        val systemAllowed = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        if (!systemAllowed) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureUpdateNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Обновления TubePilot TV",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Запросы подтверждения при получении нового APK по Wi-Fi или локально"
                    enableVibration(true)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun postUpdateNotification(
        context: Context,
        versionName: String,
        versionCode: Long,
        needsPermission: Boolean,
        installerAlreadyOpened: Boolean
    ): Boolean {
        if (!areNotificationsEnabled(context)) return false
        return runCatching {
            ensureUpdateNotificationChannel(context)
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val useTvActivity = !AppPrefs(context).phoneMode && TvDeviceUtil.isTvDevice(context)
            val targetClass = if (useTvActivity) TvMainActivity::class.java else MainActivity::class.java
            val openIntent = Intent(context, targetClass).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_OTA_ACTION, ACTION_PROMPT)
                if (useTvActivity) {
                    putExtra("force_tv_mode", true)
                }
            }
            val openPi = PendingIntent.getActivity(context, NOTIFICATION_ID, openIntent, piFlags)

            val title = when {
                needsPermission -> "Разрешите установку TubePilot TV v$versionName"
                installerAlreadyOpened -> "Подтвердите обновление до v$versionName"
                else -> "Обновить TubePilot TV до v$versionName?"
            }
            val text = when {
                needsPermission -> "Нажмите, чтобы включить «Установка неизвестных приложений» и установить v$versionName (code $versionCode)."
                installerAlreadyOpened -> "Открыто окно установки (текущая v${BuildConfig.VERSION_NAME}). Нажмите, если окно не появилось."
                else -> "Текущая v${BuildConfig.VERSION_NAME}. Нажмите, чтобы подтвердить установку v$versionName."
            }
            val actionLabel = if (needsPermission) "Разрешить" else "Установить"

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_upload, actionLabel, openPi)
                .build()

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    private fun cancelUpdateNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    private fun launchInstaller(launchContext: Context, apkFile: File): Pair<Boolean, String> {
        return try {
            val uri = FileProvider.getUriForFile(launchContext, "${launchContext.packageName}.updatefiles", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (launchContext !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            launchContext.startActivity(intent)
            true to ""
        } catch (t: Throwable) {
            false to (t.message ?: t.javaClass.simpleName)
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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
