package com.estundnzettl.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.material3.OutlinedTextField
import com.estundnzettl.app.GooglePlayServicesStatus
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.ui.AppConfirmDialog
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sign-in is user initiated and independent of both automatic backups and enabling entry sync. */
@Composable
internal fun EntrySyncSection(viewModel: MainViewModel) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showServer by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf("") }
    val provider by viewModel.entrySyncProvider.collectAsStateWithLifecycle()
    val status by viewModel.entrySyncStatus.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val drive = state.googleDrive
    val nc = state.nextcloud
    val accounts = mapOf(
        "drive" to drive.syncAccountEmail.takeIf { it.isNotBlank() },
        "nextcloud" to nc.user.takeIf { !nc.needsHttps && it.isNotBlank() },
    )
    // Invalidate a pending opt-in if either the connection or active provider changes.
    var proposed by remember(provider, accounts) { mutableStateOf<String?>(null) }
    fun name(id: String) = if (id == "drive") "Google Drive" else "Nextcloud"

    val enabled = provider.isNotEmpty()
    val paused = enabled && (status == "auth" || accounts[provider] == null)
    val failed = enabled && !paused && status == "error"
    val statusText = when {
        !enabled -> t.t("entrySync.off")
        paused -> t.t("entrySync.paused", "cloud" to name(provider))
        failed -> t.t("entrySync.failed", "cloud" to name(provider))
        else -> t.t("entrySync.active", "cloud" to name(provider))
    }
    val (statusIcon, tint) = when {
        !enabled -> Icons.Outlined.RemoveCircleOutline to colors.textMuted
        paused || failed -> Icons.Outlined.ErrorOutline to colors.danger
        else -> Icons.Outlined.CheckCircle to colors.positive
    }
    CollapsibleSettingsCard(
        title = t.t("entrySync.settingsTitle"),
        subtitle = statusText,
        persistentSubtitle = true,
        icon = { SectionIconBadge(statusIcon, tint, materialYouTint = tint) },
        headerAction = {
            IconButton(onClick = { showInfo = true }) {
                Icon(Icons.Outlined.Info, contentDescription = t.t("entrySync.info"),
                    tint = colors.textSecondary, modifier = Modifier.size(20.dp))
            }
        },
        defaultExpanded = false,
    ) {
        if (!enabled) {
            if (status == "auth" || status == "error" || status == "pending") {
                val key = when (status) {
                    "auth" -> "accountMismatch"
                    "pending" -> "preparing"
                    else -> "enableError"
                }
                Text(t.t("entrySync.$key"), color = colors.textSecondary)
            }
            accounts.forEach { (id, account) ->
                OutlinedButton(
                    onClick = {
                        if (account != null) proposed = id
                        else if (id == "drive") viewModel.connectGoogleDrive(syncOnly = true)
                        else showServer = true
                    },
                    enabled = status != "pending" && (account != null || if (id == "drive")
                        drive.playServices == GooglePlayServicesStatus.AVAILABLE && !drive.backupReconnectRequired else !nc.connecting),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (account == null) t.t("entrySync.notConnected", "cloud" to name(id))
                        else t.t("entrySync.connect", "cloud" to name(id), "account" to account))
                }
            }
            if (showServer && accounts["nextcloud"] == null) {
                OutlinedTextField(value = server, onValueChange = { server = it }, singleLine = true,
                    label = { Text(t.t("settings.backup.nextcloud.serverUrlLabel")) })
                TextButton(enabled = server.isNotBlank() && !nc.connecting, onClick = {
                    scope.launch {
                        try {
                            val url = viewModel.nextcloudInitiate(server, syncOnly = true)
                            CustomTabsIntent.Builder().build().launchUrl(context, android.net.Uri.parse(url))
                        } catch (e: CancellationException) { throw e }
                          catch (_: Exception) { viewModel.showRawMessage(t.t("settings.backup.toast.nextcloudLoginFailed")) }
                    }
                }) { Text(t.t("settings.backup.nextcloud.connectButton")) }
                if (nc.connecting) TextButton(onClick = viewModel::cancelNextcloudConnect) { Text(t.t("common.cancel")) }
            }
        } else {
            val key = when {
                status == "auth" || accounts[provider] == null -> "auth"
                status in setOf("idle", "running", "error", "pending") -> status
                else -> "error"
            }
            if (key != "idle") Text(t.t("entrySync.status.$key"), color = colors.textSecondary)
            OutlinedButton(
                onClick = viewModel::requestEntrySync,
                enabled = status != "running" && accounts[provider] != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(t.t("entrySync.now")) }
            TextButton(onClick = viewModel::disableEntrySync) { Text(t.t("entrySync.disable")) }
        }
        PreSyncCopyExport(viewModel)
    }

    if (showInfo) AlertDialog(
        onDismissRequest = { showInfo = false },
        title = { Text(t.t("entrySync.info")) },
        text = {
            Text(listOf("scope", "accountHint", "copyHint").joinToString("\n\n") { t.t("entrySync.$it") },
                modifier = Modifier.verticalScroll(rememberScrollState()), color = colors.textSecondary)
        },
        confirmButton = {
            TextButton(onClick = { showInfo = false }) { Text(t.t("common.close")) }
        },
        containerColor = colors.surface,
    )

    proposed?.let { id ->
        accounts[id]?.let { account ->
            AppConfirmDialog(
                title = t.t("entrySync.confirmTitle"),
                message = t.t("entrySync.confirmBody", "cloud" to name(id), "account" to account),
                confirmLabel = t.t("entrySync.enable"),
                dismissLabel = t.t("common.cancel"),
                onConfirm = { proposed = null; viewModel.enableEntrySync(id) },
                onDismiss = { proposed = null },
            )
        }
    }
}

/** Export, never automatically restore, the snapshot kept before opt-in. */
@Composable
private fun PreSyncCopyExport(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = LocalI18n.current
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Never put hours into savedInstanceState. After rotation, reopen the verified local copy.
    var pending by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val snapshot = pending
        pending = null
        if (uri == null) {
            busy = false
        } else scope.launch {
            try {
                val content = snapshot ?: checkNotNull(viewModel.getPreSyncCopy())
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                        it.write(content)
                    }
                }
                message = "exported"
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { message = "exportError" }
              finally { busy = false }
        }
    }
    TextButton(enabled = !busy, onClick = {
        busy = true
        message = null
        scope.launch {
            try {
                pending = viewModel.getPreSyncCopy()
                if (pending == null) {
                    busy = false
                    message = "noCopy"
                } else launcher.launch("eStundnzettl-before-sync.json")
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { pending = null; busy = false; message = "exportError" }
        }
    }) { Text(t.t("entrySync.exportCopy")) }
    message?.let { Text(t.t("entrySync.$it"), color = LocalAppColors.current.textSecondary) }
}
