package com.estundnzettl.app.data

import com.estundnzettl.app.GoogleDriveUiState
import com.estundnzettl.app.data.PdfArchiveManager as Archive
import com.estundnzettl.app.ui.settings.Indicator
import com.estundnzettl.app.ui.settings.archiveStatus
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class PdfArchiveManagerTest {
    private val enabled = mapOf(Archive.KEY_ENABLED to "true", Archive.KEY_LOCAL to "true")
    private val timestamp = Instant.parse("2026-03-12T10:00:00Z")
    private val delivered = enabled + mapOf(
        Archive.KEY_LAST_SUCCESS to timestamp.toString(), Archive.KEY_SUCCESS_TARGETS to "L",
    )

    @Test fun missingInvalidOrMismatchedReceiptBypassesBothDailyAndHashChecks() {
        for (values in listOf(
            enabled, delivered - Archive.KEY_LAST_SUCCESS, delivered - Archive.KEY_SUCCESS_TARGETS,
            delivered + (Archive.KEY_LAST_SUCCESS to "invalid"), delivered + (Archive.KEY_SUCCESS_TARGETS to "LG"),
        )) {
            val receipt = Archive.receipt(values, "L")
            assertNull(receipt)
            for (manual in listOf(false, true)) {
                assertEquals(ArchiveAction.WRITE, archiveAction(ranToday = true, force = manual,
                    rewrite = false, hasEntries = true, receipt = receipt))
            }
        }
    }

    @Test fun validReceiptKeepsDailyAndHashGuardsUnlessExplicitlyRewriting() {
        val receipt = Archive.receipt(delivered, "L")
        assertEquals(timestamp, receipt)
        fun action(today: Boolean, force: Boolean = false, rewrite: Boolean = false) =
            archiveAction(today, force, rewrite, hasEntries = true, receipt = receipt)
        assertEquals(ArchiveAction.SKIP_TODAY, action(today = true))
        assertEquals(ArchiveAction.CHECK_HASH, action(today = false))
        assertEquals(ArchiveAction.CHECK_HASH, action(today = true, force = true))
        assertEquals(ArchiveAction.WRITE, action(today = true, force = true, rewrite = true))
    }

    @Test fun deliveryRequiresAllAndOnlyTheSelectedTargetsToSucceed() {
        val local = Archive.TargetResult(true, "local")
        val drive = Archive.TargetResult(true, "gdrive")
        val month = Archive.MonthResult("2026-03", false, "report.pdf", listOf(local, drive))
        assertTrue(month.deliveredTo("LG"))
        assertFalse(month.deliveredTo("LN"))
        assertFalse(month.copy(skipped = true).deliveredTo("LG"))
        assertFalse(month.copy(results = listOf(local)).deliveredTo("LG"))
        assertFalse(month.copy(results = listOf(local, drive.copy(ok = false))).deliveredTo("LG"))
        assertFalse(month.copy(results = emptyList()).deliveredTo(""))
    }

    @Test fun snapshotIgnoresInactiveTargetsButDetectsFolderAccountAndModeChanges() {
        fun targets(values: Map<String, String>, pro: Boolean = true) = archiveTargets(values, pro)
        assertNull(targets(enabled - Archive.KEY_ENABLED))
        assertNull(targets(enabled - Archive.KEY_LOCAL))
        val legacy = enabled + (LocalBackupFolder.KEY_TREE_URI to "folder-a")
        val local = legacy + (LocalBackupFolder.KEY_PDF_TREE_URI to "folder-a")
        assertEquals(targets(legacy), targets(local))
        assertNotEquals(targets(local), targets(local + (LocalBackupFolder.KEY_PDF_TREE_URI to "folder-b")))
        val drive = local + (Archive.KEY_GDRIVE to "true")
        val account = GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL to "demo@example.invalid"
        assertEquals(targets(local), targets(local + account))
        assertNotEquals(targets(drive), targets(drive + account))
        val cloud = drive + (Archive.KEY_NEXTCLOUD to "true")
        assertNotEquals(targets(cloud), targets(cloud + (SettingsRepository.Keys.NEXTCLOUD_USER to "demo")))
        assertEquals(targets(drive), targets(cloud, pro = false))
    }

    @Test fun emptyMonthDoesNotRequestARepairOrMaskAnError() {
        assertEquals(ArchiveAction.SKIP_TODAY, archiveAction(ranToday = true, force = false,
            rewrite = false, hasEntries = false, receipt = null))
        fun status(values: Map<String, String>) = archiveStatus(values, false, GoogleDriveUiState(),
            nextcloudConnected = false, running = false, hasEntries = false)
        assertEquals(Indicator.ARCHIVE_EMPTY, status(enabled).kind)
        assertNull(status(enabled).lastSuccess)
        assertEquals(timestamp, status(delivered).lastSuccess)
        assertEquals(Indicator.ERROR, status(enabled + (Archive.KEY_LAST_ERROR to "local: failed")).kind)
    }
}
