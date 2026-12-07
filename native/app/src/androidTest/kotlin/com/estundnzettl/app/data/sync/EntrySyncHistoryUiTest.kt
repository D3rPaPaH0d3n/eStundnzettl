package com.estundnzettl.app.data.sync

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.estundnzettl.app.BuildConfig
import com.estundnzettl.app.MainActivity
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.core.calc.DEMO_USER
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EntrySyncHistoryUiTest {
    @Test fun unseenChangeDoesNotInterruptLaunchAndBadgeClearsAfterOpening() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val db = AppDatabase.get(instrumentation.targetContext)
        val device = UiDevice.getInstance(instrumentation)
        val sample = "Synthetic shift: 15:30 → 16:00"
        runBlocking {
            val settings = SettingsRepository(db.settingsDao())
            settings.setUserData(DEMO_USER); settings.setString(SettingsRepository.Keys.LANGUAGE, "en")
            settings.setString("estundnzettl_native_welcome_seen_v1", "1")
            settings.setString("last_seen_changelog_version_code", BuildConfig.VERSION_CODE.toString())
            settings.setString("estundnzettl_support_prompt_dismissed_v1", "true")
            db.entrySyncDao().record(SyncHistoryRow(entryId=-207L, timestamp=0L, summary=sample, unread=true, choices=null))
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                val button = device.wait(Until.findObject(By.desc("Sync history – new changes from other devices")), 10_000)
                assertNotNull("Open dashboard with a new-changes dot", button)
                assertFalse("No automatic sheet or prompt", device.hasObject(By.text(sample)))
                button.click()
                assertNotNull(device.wait(Until.findObject(By.text(sample)), 5000))
                device.pressBack()
                assertTrue(device.wait(Until.gone(By.text(sample)), 5000))
                assertNotNull(device.wait(Until.findObject(By.desc("Sync history")), 5000))
            }
        } finally {
            db.openHelper.writableDatabase.execSQL("DELETE FROM entry_sync_history WHERE entryId = -207")
        }
    }
}
