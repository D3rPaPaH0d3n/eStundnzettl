package com.estundnzettl.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.*
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.UserData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageTargetsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val settings = SettingsRepository(db.settingsDao())

    @After fun close() = db.close()

    @Test fun pausedEasyBackupSkipsAutomaticRunsButKeepsManualTarget() = runBlocking {
        settings.setUserData(UserData(simpleMode = true))
        settings.setBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED, true)
        settings.setBoolean(AutoBackupManager.KEY_EASY_AUTO, false)
        val backup = AutoBackupManager(context, settings, BackupRepository(db, settings), NextcloudManager(settings, SecretStore(context)))
        assertFalse(backup.performBackup(AutoBackupManager.Source.AUTO).skippedEmpty)
        assertTrue(backup.performBackup(AutoBackupManager.Source.MANUAL).skippedEmpty)
        assertTrue(settings.getBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED))
    }

    @Test fun changingBackupFolderDoesNotRedirectLegacyPdfArchive() = runBlocking {
        val old = "content://test/tree/old"
        settings.setBoolean(PdfArchiveManager.KEY_LOCAL, true)
        settings.setString(LocalBackupFolder.KEY_TREE_URI, old)
        val backup = LocalBackupFolder(context, settings)
        val pdf = LocalBackupFolder(context, settings, archive = true)
        backup.clear()
        assertNull(backup.treeUri())
        assertEquals(old, pdf.treeUri())
        settings.setString(LocalBackupFolder.KEY_TREE_URI, "content://test/tree/new")
        assertEquals(old, pdf.treeUri())
    }

    @Test fun nextcloudOnlyIsDormantInEasyAndReturnsInProForBothOperations() = runBlocking {
        val easy = UserData(simpleMode = true)
        val pro = easy.copy(simpleMode = false)
        val backup = AutoBackupManager(context, settings, BackupRepository(db, settings), NextcloudManager(settings, SecretStore(context)))
        val pdf = PdfArchiveManager(context, settings)
        fun data(user: UserData) = PdfArchiveManager.Data(emptyList(), user, emptyList(), getLocale(null), null)
        settings.setBoolean(SettingsRepository.Keys.NEXTCLOUD_ENABLED, true)
        settings.setBoolean(PdfArchiveManager.KEY_ENABLED, true)
        settings.setBoolean(PdfArchiveManager.KEY_NEXTCLOUD, true)
        settings.setUserData(easy)
        assertFalse(backup.performBackup(AutoBackupManager.Source.BACKGROUND, AutoBackupManager.CLOUD_TARGETS).skippedEmpty)
        assertFalse(backup.performBackup(AutoBackupManager.Source.MANUAL).ran)
        assertEquals("disabled", pdf.performRun(data(easy), "test").reason)
        settings.setUserData(pro)
        assertTrue(backup.performBackup(AutoBackupManager.Source.BACKGROUND, AutoBackupManager.CLOUD_TARGETS).skippedEmpty)
        assertTrue(pdf.performRun(data(pro), "test").ok)
    }
}
