package com.estundnzettl.app.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.GooglePlayServicesStatus
import com.estundnzettl.app.data.AutoBackupManager
import com.estundnzettl.app.data.GoogleDriveErrorKind
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.UiMessageTone
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Data backups. Changing recording mode affects the controls, never the saved targets. */
@Composable
fun CloudBackupContent(viewModel: MainViewModel) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsState()
    val simpleMode = state.userData?.simpleMode == true
    val nc = state.nextcloud
    val playServicesAvailable =
        state.googleDrive.playServices == GooglePlayServicesStatus.AVAILABLE

    var serverUrl by remember { mutableStateOf("") }
    var easyAutomatic by remember { mutableStateOf(false) }
    var pdfFolder by remember { mutableStateOf<String?>(null) }
    var localEnabled by remember { mutableStateOf(false) }
    var folderLabel by remember { mutableStateOf<String?>(null) }
    var lastBackup by remember { mutableStateOf("") }
    var ncLastError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var testingDrive by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    fun toast(message: String, tone: UiMessageTone = UiMessageTone.INFO) =
        viewModel.showRawMessage(message, tone)

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            toast(t.t("settings.backup.toast.folderCancelled"), UiMessageTone.WARNING)
        } else {
            scope.launch {
                val linked = viewModel.adoptLocalBackupFolder(uri)
                if (linked) localEnabled = true
                if (linked) {
                    toast(t.t("settings.backup.toast.localActivated"), UiMessageTone.SUCCESS)
                } else {
                    toast(t.t("settings.backup.toast.folderCancelled"), UiMessageTone.WARNING)
                }
                refreshTick++
            }
        }
    }

    LaunchedEffect(t.language, refreshTick, nc.connected, state.googleDrive.backupConnected, simpleMode) {
        // The switch shows the flag the backup run uses. Local backup that
        // was turned on before folders existed has no folder and still runs.
        localEnabled = viewModel.settings.getBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED)
        easyAutomatic = if (viewModel.settings.getRaw(AutoBackupManager.KEY_EASY_AUTO) == null)
            localEnabled || state.googleDrive.backupConnected else viewModel.settings.getBoolean(AutoBackupManager.KEY_EASY_AUTO)
        pdfFolder = viewModel.chosenFolderLabel(forPdf = true, t = t)
        folderLabel = viewModel.chosenFolderLabel(forPdf = false, t = t)
        lastBackup = viewModel.settings.getString(AutoBackupManager.KEY_LAST_BACKUP) ?: ""
        ncLastError = viewModel.settings.getString(AutoBackupManager.KEY_NC_LAST_ERROR) ?: ""
    }

    LaunchedEffect(Unit) { viewModel.refreshGooglePlayServices() }

    fun formatLastBackup(): String {
        if (lastBackup.isEmpty()) return t.t("settings.backup.last.never")
        return try {
            val time = Instant.parse(lastBackup).atZone(ZoneId.systemDefault())
            val pattern = if (t.language == "en") "MM/dd/yyyy HH:mm" else "dd.MM.yyyy HH:mm"
            t.t("settings.backup.last.lastAt", "time" to time.format(DateTimeFormatter.ofPattern(pattern)))
        } catch (_: Exception) {
            lastBackup
        }
    }

    fun formatTimestamp(value: String): String? {
        if (value.isEmpty()) return null
        return try {
            val time = Instant.parse(value).atZone(ZoneId.systemDefault())
            val pattern = if (t.language == "en") "MM/dd/yyyy HH:mm" else "dd.MM.yyyy HH:mm"
            time.format(DateTimeFormatter.ofPattern(pattern))
        } catch (_: Exception) {
            null
        }
    }

    val driveFailureCount = state.backupHealth.googleDriveFailureCount
    val driveLastSuccess = formatTimestamp(state.backupHealth.googleDriveLastSuccess)
    val driveLastError = state.backupHealth.googleDriveLastError
    val driveLastErrorKind = state.backupHealth.googleDriveLastErrorKind

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {

        if (simpleMode) SettingsToggleRow(t.t("setup.autoBackup"), t.t("setup.backupHint"), easyAutomatic, colors.accent) { enabled ->
            easyAutomatic = enabled
            scope.launch { viewModel.setEasyAutomaticBackup(enabled) }
        }
        if (!simpleMode || easyAutomatic) {
            // ── Google Drive ────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    if (state.googleDrive.backupConnected) Icons.Filled.CloudDone else Icons.Filled.Cloud,
                    contentDescription = null,
                    tint = when {
                        !playServicesAvailable -> colors.danger
                        state.googleDrive.backupReconnectRequired -> colors.danger
                        driveFailureCount > 0 -> colors.negative
                        state.googleDrive.backupConnected -> colors.positive
                        else -> colors.textFaint
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Google Drive", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    if (!playServicesAvailable) {
                        Text(
                            t.t(state.googleDrive.playServices.messageKey()),
                            color = colors.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!simpleMode) Text(
                            t.t("settings.backup.gdrive.alternativesHint"),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                        )
                        ActionButton(
                            label = t.t("settings.backup.gdrive.unavailableButton"),
                            tint = colors.textFaint,
                            enabled = false,
                        ) {}
                    } else if (state.googleDrive.backupReconnectRequired) {
                        Text(
                            t.t("settings.backup.warning.gdriveReconnect"),
                            color = colors.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!simpleMode && driveLastError.isNotBlank()) {
                            GoogleDriveErrorReason(driveLastErrorKind, driveLastError)
                        }
                        ActionButton(label = t.t("settings.backup.gdrive.connect"), tint = colors.accent) {
                            viewModel.connectGoogleDrive(forPdfArchive = false)
                        }
                    } else if (state.googleDrive.backupConnected) {
                        Text(
                            t.t("settings.backup.gdrive.connectedAs", "label" to state.googleDrive.backupEmail),
                            color = colors.positive, fontSize = 12.sp,
                        )
                        if (!simpleMode) Text(
                            t.t("settings.backup.gdrive.activeAppData"),
                            color = colors.textMuted, fontSize = 12.sp,
                        )
                        if (driveFailureCount > 0 && simpleMode) {
                            Text(t.t("settings.backup.warning.gdriveFailed"), color = colors.danger, fontSize = 12.sp)
                        } else if (driveFailureCount > 0) {
                            GoogleDriveHealthNotice(
                                failureCount = driveFailureCount,
                                lastSuccess = driveLastSuccess,
                                errorKind = driveLastErrorKind,
                                errorDetail = driveLastError,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!simpleMode) Box(modifier = Modifier.weight(1f)) {
                                ActionButton(
                                    label = t.t(
                                        if (testingDrive) "settings.backup.gdrive.testing"
                                        else "settings.backup.gdrive.testConnection"
                                    ),
                                    tint = colors.info,
                                    enabled = !testingDrive,
                                ) {
                                    testingDrive = true
                                    scope.launch {
                                        viewModel.testGoogleDriveBackup()
                                        testingDrive = false
                                        refreshTick++
                                    }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ActionButton(label = t.t("settings.backup.gdrive.disconnect"), tint = colors.danger) {
                                    viewModel.disconnectGoogleDrive(forPdfArchive = false)
                                    refreshTick++
                                }
                            }
                        }
                    } else {
                        Text(
                            t.t("settings.backup.gdrive.notConnected"),
                            color = colors.textMuted, fontSize = 12.sp,
                        )
                        // Letzter Verbindungsversuch gescheitert: Ursache statt Rätselraten
                        if (driveLastError.isNotBlank()) {
                            if (simpleMode) {
                                Text(
                                    t.t(driveLastErrorKind?.messageKey ?: "settings.backup.toast.gdriveFailed"),
                                    color = colors.danger, fontSize = 12.sp,
                                )
                            } else {
                                GoogleDriveErrorReason(driveLastErrorKind, driveLastError)
                            }
                        }
                        ActionButton(label = t.t("settings.backup.gdrive.connect"), tint = colors.accent) {
                            viewModel.connectGoogleDrive(forPdfArchive = false)
                        }
                    }
                }
            }

            // ── Nextcloud ───────────────────────────────────────────
            if (!simpleMode) Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    if (nc.connected) Icons.Filled.CloudDone else Icons.Filled.Cloud,
                    contentDescription = null,
                    tint = if (nc.connected) colors.positive else colors.textFaint,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nextcloud", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)

                    when {
                        nc.connected -> {
                            Text(
                                t.t("settings.backup.nextcloud.connectedAs", "user" to nc.user),
                                color = colors.positive, fontSize = 12.sp,
                            )
                            if (ncLastError.isNotEmpty()) {
                                Text(
                                    t.t("settings.backup.warning.nextcloudWithError", "error" to ncLastError),
                                    color = colors.danger, fontSize = 12.sp,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(modifier = Modifier.weight(1f)) {
                                    ActionButton(label = t.t("settings.backup.nextcloud.testConnection"), tint = colors.info) {
                                        viewModel.testNextcloud()
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    ActionButton(label = t.t("settings.backup.nextcloud.disconnect"), tint = colors.danger) {
                                        viewModel.disconnectNextcloud()
                                        refreshTick++
                                    }
                                }
                            }
                        }

                        nc.connecting -> {
                            Text(
                                t.t("settings.backup.nextcloud.pollingTitle"),
                                color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            )
                            Text(
                                t.t("settings.backup.nextcloud.pollingHint"),
                                color = colors.textMuted, fontSize = 12.sp,
                            )
                            ActionButton(label = t.t("common.cancel"), tint = colors.textPrimary) {
                                viewModel.cancelNextcloudConnect()
                            }
                        }

                        else -> {
                            Text(
                                t.t(if (nc.needsHttps) "settings.backup.toast.ncHttpsRequired" else "settings.backup.nextcloud.notConfigured"),
                                color = colors.textMuted, fontSize = 12.sp,
                            )
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                label = { Text(t.t("settings.backup.nextcloud.serverUrlLabel")) },
                                placeholder = { Text(t.t("settings.backup.nextcloud.serverUrlPlaceholder")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ActionButton(label = t.t("settings.backup.nextcloud.connectButton"), tint = colors.accent) {
                                if (serverUrl.isBlank()) {
                                    toast(t.t("settings.backup.toast.ncEnterUrl"))
                                    return@ActionButton
                                }
                                scope.launch {
                                    try {
                                        val loginUrl = viewModel.nextcloudInitiate(serverUrl)
                                        CustomTabsIntent.Builder().build()
                                            .launchUrl(context, Uri.parse(loginUrl))
                                    } catch (e: Exception) {
                                        toast(t.t(if (e is com.estundnzettl.app.data.NextcloudHttpsRequired) "settings.backup.toast.ncHttpsRequired" else "settings.backup.toast.nextcloudLoginFailed"))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Lokales Backup ──────────────────────────────────────
            SettingsToggleRow(
                title = t.t("settings.backup.local.title"),
                subtitle = if (localEnabled) folderLabel ?: t.t("settings.backup.local.activeDaily") else t.t("settings.backup.local.notConfigured"),
                checked = localEnabled,
                accent = colors.accentStrong,
                icon = { Icon(Icons.Filled.Folder, contentDescription = null, tint = if (localEnabled) colors.positive else colors.textFaint) },
            ) { next ->
                if (!next) {
                    localEnabled = false
                    scope.launch {
                        viewModel.clearLocalBackupFolder()
                        toast(t.t("settings.backup.toast.localDisconnected"))
                        refreshTick++
                    }
                } else {
                    scope.launch {
                        if (viewModel.hasLocalBackupFolder()) {
                            viewModel.setLocalBackupEnabled(true)
                            localEnabled = true
                            toast(t.t("settings.backup.toast.localActivated"), UiMessageTone.SUCCESS)
                            refreshTick++
                        } else {
                            folderLauncher.launch(null)
                        }
                    }
                }
            }

            if (localEnabled) {
                ActionButton(label = t.t("settings.backup.local.chooseFolder"), tint = colors.accent) {
                    folderLauncher.launch(null)
                }
            }

            if (simpleMode && !localEnabled && pdfFolder != null) {
                ActionButton(label = t.t("setup.reusePdf", "folder" to pdfFolder.orEmpty()), tint = colors.accent, outlined = true) {
                    scope.launch {
                        if (!viewModel.reuseFolder(forPdf = false)) toast(t.t("onboarding.toast.folderAccessError"))
                        refreshTick++
                    }
                }
            }
        }

        // ── Status + Jetzt sichern ──────────────────────────────
        Text(formatLastBackup(), color = colors.textMuted, fontSize = 12.sp)
        ActionButton(
            label = if (saving) t.t("settings.backup.manual.saving") else t.t("settings.backup.manual.saveNow"),
            tint = colors.accentStrong,
            enabled = !simpleMode || (!saving && (localEnabled || state.googleDrive.backupConnected)),
        ) {
            if (saving) return@ActionButton
            saving = true
            scope.launch {
                try {
                    val outcome = viewModel.manualBackup()
                    when {
                        outcome.anySucceeded && outcome.allSatisfied -> {
                            toast(t.t("toasts.autoBackup.completed"), UiMessageTone.SUCCESS)
                        }
                        // Nichts zu sichern ist kein Fehlschlag.
                        outcome.reviewPending -> toast(t.t("demo.backupPaused"), UiMessageTone.WARNING)
                        outcome.skippedEmpty -> {
                            toast(t.t("toasts.autoBackup.noData"), UiMessageTone.WARNING)
                        }
                        outcome.isPartial -> {
                            val failedTargets = outcome.failedTargets.joinToString(", ") { target ->
                                when (target) {
                                    AutoBackupManager.Target.GOOGLE_DRIVE -> "Google Drive"
                                    AutoBackupManager.Target.NEXTCLOUD -> "Nextcloud"
                                    AutoBackupManager.Target.LOCAL -> t.t("settings.backup.targetLocal")
                                }
                            }
                            toast(
                                t.t("toasts.autoBackup.partial", "targets" to failedTargets),
                                UiMessageTone.WARNING,
                            )
                        }
                        else -> toast(t.t("toasts.autoBackup.failed"), UiMessageTone.ERROR)
                    }
                } catch (_: Exception) {
                    toast(t.t("toasts.autoBackup.failed"), UiMessageTone.ERROR)
                } finally {
                    saving = false
                    refreshTick++
                }
            }
        }
    }
}

/** Ursache des letzten Drive-Fehlers: verständlich plus technisches Detail für den Support. */
@Composable
private fun GoogleDriveErrorReason(kind: GoogleDriveErrorKind?, detail: String) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (kind != null) {
            Text(t.t(kind.messageKey), color = colors.textSecondary, fontSize = 12.sp)
        }
        Text(
            t.t("settings.backup.gdriveError.detail", "detail" to detail),
            color = colors.textMuted,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun GoogleDriveHealthNotice(
    failureCount: Int,
    lastSuccess: String?,
    errorKind: GoogleDriveErrorKind?,
    errorDetail: String,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val shape = RoundedCornerShape(12.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.negative.copy(alpha = if (colors.isDark) 0.12f else 0.08f))
            .border(1.dp, colors.negative.copy(alpha = 0.28f), shape)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.negative,
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                t.t("settings.backup.warning.gdriveFailed"),
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
            )
            if (errorDetail.isNotBlank()) {
                GoogleDriveErrorReason(errorKind, errorDetail)
            }
            Text(
                t.t("settings.backup.warning.gdriveFailureCount", "count" to failureCount),
                color = colors.textMuted,
                fontSize = 11.sp,
            )
            if (lastSuccess != null) {
                Text(
                    t.t("settings.backup.warning.lastSuccessfulAt", "time" to lastSuccess),
                    color = colors.textMuted,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

internal fun GooglePlayServicesStatus.messageKey(): String = when (this) {
    GooglePlayServicesStatus.CHECKING -> "settings.backup.gdrive.playServicesChecking"
    GooglePlayServicesStatus.MISSING -> "settings.backup.gdrive.playServicesMissing"
    GooglePlayServicesStatus.UPDATE_REQUIRED -> "settings.backup.gdrive.playServicesUpdateRequired"
    GooglePlayServicesStatus.DISABLED -> "settings.backup.gdrive.playServicesDisabled"
    GooglePlayServicesStatus.INVALID -> "settings.backup.gdrive.playServicesInvalid"
    GooglePlayServicesStatus.UNAVAILABLE -> "settings.backup.gdrive.playServicesUnavailable"
    GooglePlayServicesStatus.AVAILABLE -> "settings.backup.gdrive.notConnected"
}
