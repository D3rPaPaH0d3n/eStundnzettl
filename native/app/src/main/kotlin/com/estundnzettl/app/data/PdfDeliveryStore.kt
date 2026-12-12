package com.estundnzettl.app.data

import com.estundnzettl.app.data.SettingsRepository.Keys.PDF_DELIVERY
import com.estundnzettl.core.backup.PdfDeliverySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Read the old, private file only as a migration source. Never migrate the Sharesheet event. */
internal fun legacyPdfDelivery(values: Map<String, *>): PdfDeliverySettings? {
    val component = (values["preferred_component"] as? String)?.takeIf(PdfDeliverySettings::validComponent)
    return PdfDeliverySettings(
        preferredComponent = component,
        usePreferredTarget = component != null && values["use_preferred_target"] == true,
        emailRecipient = values["email_recipient"] as? String ?: "",
        customSubjectTemplate = values["custom_subject_template"] as? String,
        customMessageTemplate = values["custom_message_template"] as? String,
    ).takeUnless { it == PdfDeliverySettings() }
}

/** One instance for the Activity, chooser callback and workers; independent of screen lifetime. */
class PdfDeliveryStore(
    private val settings: SettingsRepository,
    private val legacy: () -> Map<String, *> = { emptyMap<String, Any>() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val current = MutableStateFlow(PdfDeliverySettings())
    val state = current.asStateFlow()
    private val failed = MutableStateFlow(false)
    val saveFailed = failed.asStateFlow()
    private var loaded = false
    private var saved: PdfDeliverySettings? = null

    /** Also used by a worker that runs before the first Activity after an update. */
    suspend fun snapshot(): PdfDeliverySettings? = lock.withLock {
        if (!loaded) {
            val raw = settings.getRaw(PDF_DELIVERY)
            saved = if (raw != null) {
                PdfDeliverySettings.fromJson(raw)
            } else {
                val old = withContext(Dispatchers.IO) {
                    // A broken SharedPreferences file must not block unrelated migrations.
                    // Leave the row absent so a later cold start can retry the original file.
                    val values = try { legacy() } catch (_: RuntimeException) { return@withContext null }
                    legacyPdfDelivery(values)
                }
                if (old != null) settings.setRaw(PDF_DELIVERY, old.toJson())
                old
            }
            current.value = saved ?: PdfDeliverySettings()
            loaded = true
        }
        // Read *after* taking the lock. Queued keystrokes can coalesce, but an older
        // write can never land after a newer edit, a backup or a full restore.
        val latest = current.value
        if (latest != (saved ?: PdfDeliverySettings())) {
            settings.setRaw(PDF_DELIVERY, latest.toJson())
            saved = latest
        }
        failed.value = false
        saved
    }

    /** The migration gate has already loaded the record before the form is editable. */
    fun edit(change: (PdfDeliverySettings) -> PdfDeliverySettings) {
        current.update(change)
        scope.launch {
            try {
                snapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the draft and retry on the next edit, backup or background flush.
                failed.value = true
            }
        }
    }

    /** A generic pick is a suggestion, not permission to change an existing route. */
    suspend fun rememberChoice(component: String) {
        snapshot()
        current.update { if (it.preferredComponent == null) it.copy(preferredComponent = component) else it }
        snapshot()
    }

    internal suspend fun restore(value: PdfDeliverySettings, commit: suspend () -> Unit) = lock.withLock {
        val before = current.value
        commit() // update the UI only after the entire Room transaction has succeeded
        saved = value
        loaded = true
        current.compareAndSet(before, value)
        failed.value = false
    }
}
