package com.estundnzettl.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons

import com.estundnzettl.app.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.GooglePlayServicesStatus
import com.estundnzettl.app.data.PdfArchiveManager
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Monthly PDF archive; its targets and Drive consent are separate from backups. */
@Composable
fun PdfArchiveSection(viewModel: MainViewModel) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val scope = rememberCoroutineScope()

    val vmState = viewModel.state.collectAsState().value
    val simpleMode = vmState.userData?.simpleMode == true
    val ncConnected = vmState.nextcloud.connected
    val gdriveConnected = vmState.googleDrive.pdfConnected
    val gdriveEmail = vmState.googleDrive.pdfEmail
    val playServicesAvailable =
        vmState.googleDrive.playServices == GooglePlayServicesStatus.AVAILABLE

    var enabled by remember { mutableStateOf(false) }
    var localTarget by remember { mutableStateOf(false) }
    var backupFolder by remember { mutableStateOf<String?>(null) }
    var folderLabel by remember { mutableStateOf<String?>(null) }
    var nextcloudTarget by remember { mutableStateOf(false) }
    var gdriveTarget by remember { mutableStateOf(false) }
    var lastRun by remember { mutableStateOf("") }
    var lastError by remember { mutableStateOf("") }
    var isRunning by remember { mutableStateOf(false) }
    val hasVisibleTarget = localTarget || (gdriveConnected && gdriveTarget) ||
        (!simpleMode && ncConnected && nextcloudTarget)

    fun toast(message: String) = viewModel.showRawMessage(message)

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            if (viewModel.adoptLocalPdfFolder(uri)) {
                localTarget = true
                folderLabel = viewModel.chosenFolderLabel(forPdf = true, t = t)
                toast(t.t("onboarding.toast.folderLinked"))
            } else toast(t.t("onboarding.toast.folderAccessError"))
        }
    }

    suspend fun reloadStatus() {
        lastRun = viewModel.settings.getString(PdfArchiveManager.KEY_LAST_RUN) ?: ""
        lastError = viewModel.settings.getString(PdfArchiveManager.KEY_LAST_ERROR) ?: ""
    }

    LaunchedEffect(t.language) {
        viewModel.refreshGooglePlayServices()
        backupFolder = viewModel.chosenFolderLabel(forPdf = false, t = t)
        enabled = viewModel.settings.getBoolean(PdfArchiveManager.KEY_ENABLED)
        folderLabel = viewModel.chosenFolderLabel(forPdf = true, t = t)
        localTarget = viewModel.settings.getBoolean(PdfArchiveManager.KEY_LOCAL)
        nextcloudTarget = viewModel.settings.getBoolean(PdfArchiveManager.KEY_NEXTCLOUD)
        reloadStatus()
    }

    LaunchedEffect(gdriveConnected) {
        gdriveTarget = viewModel.settings.getBoolean(PdfArchiveManager.KEY_GDRIVE)
    }

    fun formatLastRun(dateStr: String): String {
        if (dateStr.isEmpty()) return t.t("settings.pdfArchive.lastRunNever")
        return try {
            val pattern = if (t.language == "en") "MM/dd/yyyy" else "dd.MM.yyyy"
            LocalDate.parse(dateStr).format(DateTimeFormatter.ofPattern(pattern))
        } catch (_: Exception) {
            dateStr
        }
    }

    CollapsibleSettingsCard(
        title = t.t(if (simpleMode) "setup.autoPdf" else "settings.pdfArchive.header"),
        subtitle = if (simpleMode) {
            listOf(t.t("settings.pdfArchive.local.title"), t.t("settings.pdfArchive.gdrive.title")).joinToString(" · ")
        } else t.t("settings.pdfArchive.subtitle"),
        icon = { ZettlBadge(R.drawable.zettl_pdf) },
        statusLine = { ProtectionStatusLine(viewModel, archive = true) },
        defaultExpanded = false,
    ) {
        SettingsToggleRow(
            title = t.t(if (simpleMode) "setup.autoPdf" else "settings.pdfArchive.header"),
            subtitle = if (simpleMode) null else t.t("settings.pdfArchive.subtitle"),
            checked = enabled,
            accent = colors.special,
        ) { next ->
            enabled = next
            scope.launch {
                viewModel.settings.setBoolean(PdfArchiveManager.KEY_ENABLED, next)
                // Keep the original Pro default. Easy users explicitly choose their targets.
                if (!simpleMode && next && !localTarget) {
                    localTarget = true
                    viewModel.settings.setBoolean(PdfArchiveManager.KEY_LOCAL, true)
                }
                if (next && (!simpleMode || hasVisibleTarget)) viewModel.onPdfArchiveTargetsChanged()
            }
        }

        if (enabled) {
            // ── Ziel: Lokaler Ordner ────────────────────────────
            TargetRow(
                icon = { Icon(Icons.Filled.Storage, contentDescription = null, tint = if (localTarget) colors.positive else colors.textFaint) },
            ) {
                Column {
                    SettingsToggleRow(
                        title = t.t("settings.pdfArchive.local.title"),
                        subtitle = folderLabel ?: if (localTarget || !simpleMode) t.t("settings.pdfArchive.local.path") else null,
                        checked = localTarget,
                        accent = colors.special,
                    ) { next ->
                        if (next && simpleMode) {
                            folderLauncher.launch(null)
                        } else {
                            localTarget = next
                            scope.launch {
                                viewModel.settings.setBoolean(PdfArchiveManager.KEY_LOCAL, next)
                                if (next) viewModel.onPdfArchiveTargetsChanged()
                            }
                        }
                    }
                    if (simpleMode && !localTarget && backupFolder != null) ActionButton(
                        label = t.t("setup.reuseBackup", "folder" to backupFolder.orEmpty()), tint = colors.accent, outlined = true,
                    ) {
                        scope.launch {
                            if (viewModel.reuseFolder(forPdf = true)) {
                                localTarget = true
                                folderLabel = viewModel.chosenFolderLabel(forPdf = true, t = t)
                            } else toast(t.t("onboarding.toast.folderAccessError"))
                        }
                    }
                    if (localTarget) ActionButton(label = t.t("settings.backup.local.chooseFolder"), tint = colors.special) {
                        folderLauncher.launch(null)
                    }
                }
            }

            // ── Ziel: Nextcloud (aktivierbar sobald verbunden) ──
            if (!simpleMode) TargetRow(
                icon = {
                    Icon(
                        Icons.Filled.Cloud, contentDescription = null,
                        tint = if (ncConnected && nextcloudTarget) colors.positive else colors.textFaint,
                    )
                },
            ) {
                SettingsToggleRow(
                    title = t.t("settings.pdfArchive.nextcloud.title"),
                    subtitle = if (ncConnected) {
                        t.t("settings.pdfArchive.nextcloud.path")
                    } else {
                        t.t("settings.pdfArchive.nextcloud.requiresConnect")
                    },
                    checked = ncConnected && nextcloudTarget,
                    accent = colors.special,
                ) { next ->
                    if (!ncConnected) {
                        toast(t.t("settings.pdfArchive.toast.ncNotConnected"))
                    } else {
                        nextcloudTarget = next
                        scope.launch {
                            viewModel.settings.setBoolean(PdfArchiveManager.KEY_NEXTCLOUD, next)
                            if (next) viewModel.onPdfArchiveTargetsChanged()
                        }
                    }
                }
            }

            // ── Ziel: Google Drive (eigener drive.file-Zugriff) ──
            TargetRow(
                icon = {
                    Icon(
                        Icons.Filled.Cloud, contentDescription = null,
                        tint = if (gdriveConnected && gdriveTarget) colors.positive else colors.textFaint,
                    )
                },
            ) {
                Column {
                    SettingsToggleRow(
                        title = t.t("settings.pdfArchive.gdrive.title"),
                        subtitle = if (!playServicesAvailable) {
                            t.t(vmState.googleDrive.playServices.messageKey())
                        } else if (vmState.googleDrive.pdfReconnectRequired) {
                            t.t("settings.backup.warning.gdriveReconnect")
                        } else if (gdriveConnected) {
                            t.t("settings.pdfArchive.gdrive.folderWithEmail", "email" to gdriveEmail)
                        } else if (simpleMode) {
                            t.t("settings.backup.gdrive.notConnected")
                        } else {
                            t.t("settings.pdfArchive.gdrive.info")
                        },
                        checked = gdriveConnected && gdriveTarget,
                        accent = colors.special,
                    ) { next ->
                        if (!playServicesAvailable) {
                            toast(t.t("settings.backup.toast.gdriveUnavailable"))
                        } else if (!gdriveConnected) {
                            if (simpleMode) viewModel.connectGoogleDrive(forPdfArchive = true)
                            else toast(t.t("settings.pdfArchive.toast.gdriveConnectFirst"))
                        } else {
                            gdriveTarget = next
                            scope.launch {
                                viewModel.settings.setBoolean(PdfArchiveManager.KEY_GDRIVE, next)
                                if (next) viewModel.onPdfArchiveTargetsChanged()
                            }
                        }
                    }
                    if (!gdriveConnected) {
                        ActionButton(
                            label = if (playServicesAvailable) t.t("settings.pdfArchive.gdrive.connect")
                            else t.t("settings.backup.gdrive.unavailableButton"),
                            tint = if (playServicesAvailable) colors.special else colors.textFaint,
                            enabled = playServicesAvailable,
                        ) {
                            viewModel.connectGoogleDrive(forPdfArchive = true)
                        }
                    } else {
                        ActionButton(label = t.t("settings.pdfArchive.gdrive.disconnect"), tint = colors.danger) {
                            gdriveTarget = false
                            viewModel.disconnectGoogleDrive(forPdfArchive = true)
                        }
                    }
                }
            }

            // ── Status + manueller Lauf ─────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = t.t("settings.pdfArchive.lastRun", "date" to formatLastRun(lastRun)),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                    val visibleError = if (!simpleMode) lastError else lastError.split(" · ")
                        .filterNot { it.startsWith("nextcloud:", ignoreCase = true) }.joinToString(" · ")
                    if (visibleError.isNotEmpty()) {
                        Text(
                            text = "⚠ $visibleError",
                            color = colors.danger,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            ActionButton(
                label = if (isRunning) "…" else t.t("settings.pdfArchive.runNow"),
                tint = colors.special,
            ) {
                if (isRunning) return@ActionButton
                if (!enabled) {
                    toast(t.t("settings.pdfArchive.toast.archiveDisabled"))
                    return@ActionButton
                }
                if (!hasVisibleTarget) {
                    toast(t.t("settings.pdfArchive.toast.pickTarget"))
                    return@ActionButton
                }
                isRunning = true
                toast(t.t("settings.pdfArchive.toast.generating"))
                scope.launch {
                    try {
                        val res = viewModel.runPdfArchiveNow()
                        when {
                            res.reason == "targets-changed" -> toast(t.t("settings.pdfArchive.toast.targetsChanged"))
                            !res.ok -> toast(
                                t.t(
                                    "settings.pdfArchive.toast.notRun",
                                    "reason" to (res.reason ?: res.error
                                        ?: t.t("settings.pdfArchive.toast.unknownReason")),
                                ),
                            )
                            res.anyFailure -> toast(t.t("settings.pdfArchive.toast.partiallyFailed"))
                            res.reason == "no-entries" -> toast(t.t("settings.status.archiveEmpty"))
                            res.anyRealUpload -> toast(t.t("settings.pdfArchive.toast.updated"))
                            else -> toast(t.t("settings.pdfArchive.toast.upToDate"))
                        }
                    } catch (e: Exception) {
                        toast(t.t("settings.pdfArchive.toast.genericError", "message" to (e.message ?: "")))
                    } finally {
                        reloadStatus()
                        isRunning = false
                    }
                }
            }
        }
    }
}

/** Grauer Ziel-Container (Pendant zu den bg-zinc-100-Zeilen). */
@Composable
private fun TargetRow(
    icon: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.padding(top = 2.dp)) { icon() }
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}
