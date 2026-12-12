package com.estundnzettl.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.chooser.ChooserResult
import androidx.core.content.edit
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Records that Android's Sharesheet handed the report to a selected target. */
class ShareChosenReceiver : BroadcastReceiver() {
    companion object {
        /** true: a one-off pick that must not replace the preferred target. */
        const val EXTRA_KEEP_PREFERRED = "keep_preferred"
    }

    override fun onReceive(context: Context, intent: Intent) {
        ShareHandoffStore.markChosen(context)
        if (intent.getBooleanExtra(EXTRA_KEEP_PREFERRED, false)) return
        val selectedComponent = if (Build.VERSION.SDK_INT >= 35) {
            IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_CHOOSER_RESULT,
                ChooserResult::class.java,
            )?.selectedComponent
        } else {
            IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_CHOSEN_COMPONENT,
                ComponentName::class.java,
            )
        }
        val component = selectedComponent?.flattenToString() ?: return
        val app = context.applicationContext as EStundnzettlApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Only suggest an actual PDF communication target, never a file manager.
                if (ShareTargetCapabilities.resolve(app, component) != null) {
                    app.pdfDelivery.rememberChoice(component)
                }
            } catch (_: Exception) {
                // The handoff has already succeeded. Learning a suggestion is optional.
            } finally {
                pending.finish()
            }
        }
    }
}

/** A short-lived event, deliberately separate from both the migration source and backups. */
object ShareHandoffStore {
    private const val PREFS_NAME = "share_handoff_event"
    private const val KEY_CHOSEN_AT = "chosen_at"
    private const val MAX_AGE_MS = 10 * 60 * 1_000L

    fun markChosen(context: Context, now: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putLong(KEY_CHOSEN_AT, now)
        }
    }

    fun consume(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val chosenAt = preferences.getLong(KEY_CHOSEN_AT, 0L)
        if (chosenAt == 0L) return false

        preferences.edit { remove(KEY_CHOSEN_AT) }
        return now >= chosenAt && now - chosenAt <= MAX_AGE_MS
    }
}
