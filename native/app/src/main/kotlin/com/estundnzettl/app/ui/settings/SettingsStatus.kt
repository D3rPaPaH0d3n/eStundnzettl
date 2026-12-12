package com.estundnzettl.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.estundnzettl.app.GoogleDriveUiState
import com.estundnzettl.app.GooglePlayServicesStatus
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.R
import com.estundnzettl.app.data.AutoBackupManager as Backup
import com.estundnzettl.app.data.PdfArchiveManager as Archive
import com.estundnzettl.app.data.SettingsRepository.Keys
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class Indicator(val key: String) {
    OFF("off"), SETUP("choose"), WAITING("pending"), RUNNING("running"),
    PAUSED("paused"), ERROR("error"), SUCCESS("success"),
    DIRECT("direct"), PICKER("picker"), MISSING("missing"),
}

internal data class CardStatus(val kind: Indicator, val lastSuccess: Instant? = null)

internal fun syncStatus(provider: String, status: String, connected: Boolean, lastSuccess: Long): CardStatus {
    val receipt = lastSuccess.takeIf { it > 0L && provider.isNotEmpty() }?.let(Instant::ofEpochMilli)
    val kind = when {
        status == "auth" || status == "review" -> Indicator.PAUSED
        status == "error" -> Indicator.ERROR
        status == "pending" -> Indicator.WAITING
        provider.isEmpty() -> Indicator.OFF
        !connected -> Indicator.PAUSED
        status == "running" -> Indicator.RUNNING
        status != "idle" -> Indicator.ERROR
        receipt == null -> Indicator.WAITING
        else -> Indicator.SUCCESS
    }
    return CardStatus(kind, receipt)
}

private val backupKeys = listOf(
    Keys.LOCAL_BACKUP_ENABLED, Keys.CLOUD_SYNC_ENABLED, Keys.NEXTCLOUD_ENABLED, Backup.KEY_EASY_AUTO,
    Backup.KEY_LOCAL_FAILED, Backup.KEY_LOCAL_LAST_SUCCESS, Backup.KEY_CLOUD_LAST_SUCCESS, Backup.KEY_NC_LAST_SUCCESS,
    Backup.KEY_CLOUD_FAIL_COUNT, Backup.KEY_NC_FAIL_COUNT,
    Backup.KEY_CLOUD_LAST_ERROR, Backup.KEY_NC_LAST_ERROR,
)
private val archiveKeys = listOf(
    Archive.KEY_ENABLED, Archive.KEY_LOCAL, Archive.KEY_GDRIVE, Archive.KEY_NEXTCLOUD,
    Archive.KEY_LAST_ERROR, Archive.KEY_LAST_SUCCESS, Archive.KEY_SUCCESS_TARGETS,
)

private fun String?.instant(): Instant? = this?.let { runCatching { Instant.parse(it) }.getOrNull() }
private fun GoogleDriveUiState.unavailable() = playServices != GooglePlayServicesStatus.AVAILABLE &&
    playServices != GooglePlayServicesStatus.CHECKING

/** A successful local write cannot turn a failed or outstanding cloud backup green. */
internal fun backupStatus(
    values: Map<String, String?>, simple: Boolean, google: GoogleDriveUiState,
    nextcloudConnected: Boolean, running: Boolean, queued: Boolean = false,
): CardStatus = with(values) {
    if (simple && get(Backup.KEY_EASY_AUTO) == "false") return CardStatus(Indicator.OFF)
    val local = get(Keys.LOCAL_BACKUP_ENABLED) == "true"
    val drive = get(Keys.CLOUD_SYNC_ENABLED) == "true"
    val nc = !simple && get(Keys.NEXTCLOUD_ENABLED) == "true"
    val receipts = buildList {
        if (local) add(values[Backup.KEY_LOCAL_LAST_SUCCESS].instant())
        if (drive) add(values[Backup.KEY_CLOUD_LAST_SUCCESS].instant())
        if (nc) add(values[Backup.KEY_NC_LAST_SUCCESS].instant())
    }
    if (receipts.isEmpty()) return CardStatus(
        if (simple && get(Backup.KEY_EASY_AUTO) == "true") Indicator.SETUP else Indicator.OFF,
    )
    val driveFailed = drive && (!google.backupConnected || google.backupReconnectRequired || google.unavailable() ||
        (get(Backup.KEY_CLOUD_FAIL_COUNT)?.toIntOrNull() ?: 0) > 0 || !get(Backup.KEY_CLOUD_LAST_ERROR).isNullOrBlank())
    val ncFailed = nc && (!nextcloudConnected || (get(Backup.KEY_NC_FAIL_COUNT)?.toIntOrNull() ?: 0) > 0 ||
        !get(Backup.KEY_NC_LAST_ERROR).isNullOrBlank())
    val kind = when {
        running -> Indicator.RUNNING
        driveFailed || ncFailed || (local && get(Backup.KEY_LOCAL_FAILED) == "true") -> Indicator.ERROR
        (queued && (drive || nc)) || receipts.any { it == null } -> Indicator.WAITING
        else -> Indicator.SUCCESS
    }
    // With multiple destinations, never show a partial success as the last complete backup.
    CardStatus(kind, if (receipts.size == 1 || kind == Indicator.SUCCESS) receipts.filterNotNull().maxOrNull() else null)
}

internal fun archiveStatus(
    values: Map<String, String?>, simple: Boolean, google: GoogleDriveUiState,
    nextcloudConnected: Boolean, running: Boolean,
): CardStatus = with(values) {
    if (get(Archive.KEY_ENABLED) != "true") return CardStatus(Indicator.OFF)
    val local = get(Archive.KEY_LOCAL) == "true"
    val drive = get(Archive.KEY_GDRIVE) == "true"
    val nc = !simple && get(Archive.KEY_NEXTCLOUD) == "true"
    val targets = Archive.targetSet(local, drive, nc)
    if (targets.isEmpty()) return CardStatus(Indicator.SETUP)
    val receipt = get(Archive.KEY_LAST_SUCCESS).instant()?.takeIf { get(Archive.KEY_SUCCESS_TARGETS) == targets }
    val errors = get(Archive.KEY_LAST_ERROR).orEmpty().split(" · ").any {
        when (it.substringBefore(':').lowercase()) {
            "local" -> local
            "gdrive" -> drive
            "nextcloud" -> nc
            else -> it.isNotBlank()
        }
    }
    val kind = when {
        running -> Indicator.RUNNING
        errors || (nc && !nextcloudConnected) || (drive && (!google.pdfConnected ||
            google.pdfReconnectRequired || google.unavailable())) -> Indicator.ERROR
        receipt == null -> Indicator.WAITING
        else -> Indicator.SUCCESS
    }
    CardStatus(kind, receipt)
}

@Composable
internal fun ProtectionStatusLine(viewModel: MainViewModel, archive: Boolean) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val values by remember(viewModel, archive) {
        viewModel.settings.observeValues(if (archive) archiveKeys else backupKeys)
    }.collectAsStateWithLifecycle(initialValue = null)
    val running by (if (archive) viewModel.archiveRunning else viewModel.backupRunning).collectAsStateWithLifecycle()
    val queued = if (archive) false else viewModel.backupQueued.collectAsStateWithLifecycle(initialValue = null).value ?: return
    val snapshot = values ?: return
    val simple = state.userData?.simpleMode == true
    val result = if (archive) archiveStatus(snapshot, simple, state.googleDrive, state.nextcloud.connected, running)
        else backupStatus(snapshot, simple, state.googleDrive, state.nextcloud.connected, running, queued)
    val reviews by viewModel.demoItems.collectAsStateWithLifecycle()
    if (result.kind != Indicator.OFF && reviews.any { it.review.state == com.estundnzettl.app.data.db.DemoReview.PENDING }) {
        StatusLine(CardStatus(Indicator.PAUSED))
    } else StatusLine(result)
}

/** Matching Zettl strokes and a text equivalent: status never depends on colour alone. */
@Composable
internal fun StatusLine(status: CardStatus, detail: String? = null) {
    val t = LocalI18n.current
    val colors = LocalAppColors.current
    val (icon, tint) = when (status.kind) {
        Indicator.SUCCESS -> R.drawable.zettl_status_ok to colors.positive
        Indicator.ERROR, Indicator.PAUSED, Indicator.MISSING -> R.drawable.zettl_warning to colors.danger
        Indicator.WAITING, Indicator.RUNNING, Indicator.SETUP -> R.drawable.zettl_clock to
            if (colors.isDark) Palette.Amber400 else Palette.Amber600
        Indicator.DIRECT -> R.drawable.zettl_send to colors.accent
        Indicator.PICKER, Indicator.OFF -> R.drawable.zettl_status_off to colors.textMuted
    }
    val time = status.lastSuccess?.let {
        val pattern = if (t.language == "en") "MM/dd/yy HH:mm" else "dd.MM.yy HH:mm"
        val date = it.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern))
        if (status.kind == Indicator.SUCCESS) date else t.t("settings.status.lastOk", "date" to date)
    }
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.Top) {
        Icon(ImageVector.vectorResource(icon), contentDescription = null, modifier = Modifier.size(16.dp), tint = tint)
        Text(listOfNotNull(t.t("settings.status.${status.kind.key}"), detail, time).joinToString(" · "),
            color = colors.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
    }
}
