package com.estundnzettl.app.ui.settings

import com.estundnzettl.app.GoogleDriveUiState
import com.estundnzettl.app.GooglePlayServicesStatus
import com.estundnzettl.app.data.AutoBackupManager as Backup
import com.estundnzettl.app.data.PdfArchiveManager as Archive
import com.estundnzettl.app.data.SettingsRepository.Keys
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SettingsStatusTest {
    private val now = Instant.parse("2026-12-12T10:53:00Z")
    private val google = GoogleDriveUiState(backupConnected = true, pdfConnected = true,
        playServices = GooglePlayServicesStatus.AVAILABLE)
    private val local = mapOf(Keys.LOCAL_BACKUP_ENABLED to "true", Backup.KEY_LOCAL_LAST_SUCCESS to now.toString())
    private val pdf = mapOf(Archive.KEY_ENABLED to "true", Archive.KEY_LOCAL to "true",
        Archive.KEY_LAST_SUCCESS to now.toString(), Archive.KEY_SUCCESS_TARGETS to "L")

    @Test fun syncRequiresAnActualExchange() {
        fun sync(status: String, time: Long = now.toEpochMilli()) = syncStatus("drive", status, true, time)
        assertEquals(CardStatus(Indicator.OFF), syncStatus("", "idle", false, now.toEpochMilli()))
        assertEquals(CardStatus(Indicator.WAITING), sync("idle", 0))
        assertEquals(Indicator.RUNNING, sync("running").kind)
        assertEquals(Indicator.WAITING, sync("pending").kind)
        assertEquals(CardStatus(Indicator.SUCCESS, now), sync("idle"))
        assertEquals(CardStatus(Indicator.ERROR, now), sync("error"))
        assertEquals(Indicator.PAUSED, syncStatus("drive", "idle", false, 1).kind)
        assertEquals(Indicator.PAUSED, sync("auth").kind)
    }

    @Test fun localBackupAndEasyModeRespectTheActualSwitches() {
        fun status(values: Map<String, String>) = backupStatus(values, true, google, true, false)
        assertEquals(Indicator.OFF, status(emptyMap()).kind)
        assertEquals(Indicator.OFF, status(local + (Backup.KEY_EASY_AUTO to "false")).kind)
        assertEquals(Indicator.SETUP, status(mapOf(Backup.KEY_EASY_AUTO to "true")).kind)
        assertEquals(Indicator.WAITING, status(local + (Backup.KEY_LOCAL_LAST_SUCCESS to "invalid")).kind)
        assertEquals(CardStatus(Indicator.SUCCESS, now), status(local))
        assertEquals(Indicator.ERROR, status(local + (Backup.KEY_LOCAL_FAILED to "true")).kind)
        assertEquals(Indicator.SUCCESS, status(local + (Keys.NEXTCLOUD_ENABLED to "true")).kind)
    }

    @Test fun activeDestinationFailuresAndPendingRetriesOutrankLocalSuccess() {
        val drive = local + (Keys.CLOUD_SYNC_ENABLED to "true")
        val all = drive + (Backup.KEY_CLOUD_LAST_SUCCESS to now.toString())
        fun status(values: Map<String, String>) = backupStatus(values, false, google, false, false).kind
        assertEquals(Indicator.WAITING, status(drive))
        assertEquals(Indicator.SUCCESS, status(all))
        fun queued(values: Map<String, String>) = backupStatus(values, false, google, true, false, queued = true)
        assertEquals(CardStatus(Indicator.WAITING), queued(all))
        assertEquals(Indicator.WAITING, queued(local + (Keys.NEXTCLOUD_ENABLED to "true") +
            (Backup.KEY_NC_LAST_SUCCESS to now.toString())).kind)
        assertEquals(Indicator.ERROR, queued(all + (Backup.KEY_CLOUD_FAIL_COUNT to "1")).kind)
        assertEquals(CardStatus(Indicator.SUCCESS, now), queued(local))
        assertEquals(Indicator.ERROR, status(all + (Backup.KEY_CLOUD_FAIL_COUNT to "1")))
        assertEquals(Indicator.ERROR, status(all + (Keys.NEXTCLOUD_ENABLED to "true")))
        assertEquals(Indicator.SUCCESS, status(local + (Backup.KEY_NC_LAST_ERROR to "unrelated")))
        assertEquals(Indicator.ERROR, backupStatus(all, false, google.copy(backupReconnectRequired = true), true, false).kind)
    }

    @Test fun pdfRunDateIsNotADeliveryReceiptAndReceiptsBelongToTheirTargets() {
        fun status(values: Map<String, String>) = archiveStatus(values, false, google, true, false)
        assertEquals(Indicator.OFF, status(pdf - Archive.KEY_ENABLED).kind)
        assertEquals(Indicator.SETUP, status(pdf - Archive.KEY_LOCAL).kind)
        assertEquals(Indicator.WAITING, status(pdf - Archive.KEY_LAST_SUCCESS + (Archive.KEY_LAST_RUN to "2026-12-12")).kind)
        assertEquals(Indicator.WAITING, status(pdf + (Archive.KEY_GDRIVE to "true")).kind)
        assertEquals(CardStatus(Indicator.SUCCESS, now), status(pdf))
        assertEquals(Indicator.ERROR, status(pdf + (Archive.KEY_LAST_ERROR to "local: failed")).kind)
        assertEquals(Indicator.SUCCESS, status(pdf + (Archive.KEY_LAST_ERROR to "nextcloud: old")).kind)
        assertEquals(Indicator.RUNNING, archiveStatus(pdf, false, google, false, true).kind)
    }
}
