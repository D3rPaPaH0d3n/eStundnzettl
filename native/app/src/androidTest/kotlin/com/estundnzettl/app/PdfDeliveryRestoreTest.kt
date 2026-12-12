package com.estundnzettl.app

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.BackupRepository
import com.estundnzettl.app.data.PdfDeliveryStore
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.core.backup.BackupIntegrity
import com.estundnzettl.core.backup.PdfDeliverySettings
import com.estundnzettl.core.model.UserData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfDeliveryRestoreTest {
    @Test fun legacyFileToRoomAndFullBackup() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "test-pdf-delivery-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val original = PdfDeliverySettings("example.mail/.Write", true, "demo@example.invalid", "", "Hallo {{name}}\n{{period}}")
            assertTrue(prefs.edit().putString("preferred_component", original.preferredComponent)
                .putBoolean("use_preferred_target", true).putString("email_recipient", original.emailRecipient)
                .putString("custom_subject_template", original.customSubjectTemplate)
                .putString("custom_message_template", original.customMessageTemplate)
                .putLong("chosen_at", 123L).commit())
            val settings = SettingsRepository(db.settingsDao())
            settings.setUserData(UserData(name = "Testprofil"))
            settings.setString("unrelated", "unchanged")
            val store = PdfDeliveryStore(settings) { prefs.all }
            val repo = BackupRepository(db, settings, deliveryStore = store)
            // Backup worker before Activity startup, while the preferred app isn't installed.
            val text = repo.toFileContent(repo.createBackupPayload())
            val full = repo.analyze(text)
            assertEquals(BackupIntegrity.VERIFIED, full.integrity)
            assertEquals(original, full.pdfDelivery)
            assertFalse(text.contains("chosen_at"))
            assertEquals(original, PdfDeliveryStore(settings).snapshot())
            val older = repo.analyze(repo.toFileContent(repo.createBackupPayload(
                sections = repo.collectSections().copy(pdfDelivery = null),
            )))
            val local = original.copy(emailRecipient = "local@example.invalid", customSubjectTemplate = null)
            store.edit { local }
            assertEquals(local, repo.collectSections().pdfDelivery)
            assertNotNull(repo.apply(full, "ENTRIES_ONLY"))
            assertNotNull(repo.apply(older, "ALL"))
            assertEquals(local, PdfDeliveryStore(settings) { prefs.all }.snapshot())
            assertNotNull(repo.apply(full, "ALL"))
            assertEquals(original, store.state.value)
            assertTrue(prefs.edit().clear().commit())
            assertEquals(original, PdfDeliveryStore(settings) { prefs.all }.snapshot())
            assertEquals("unchanged", settings.getString("unrelated"))
        } finally {
            db.close()
            context.deleteSharedPreferences(file)
        }
    }
}
