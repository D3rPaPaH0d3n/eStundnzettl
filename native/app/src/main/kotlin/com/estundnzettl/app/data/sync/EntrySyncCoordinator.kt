package com.estundnzettl.app.data.sync

import android.content.Context
import android.util.AtomicFile
import com.estundnzettl.app.data.BackupRepository
import com.estundnzettl.app.data.db.DemoReview
import com.estundnzettl.app.data.db.reviewKey
import com.estundnzettl.app.data.toRow
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.core.backup.BackupIntegrity
import com.estundnzettl.core.backup.BackupSections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One owner across foreground and all WorkManager jobs. Binding is device-only, never imported. */
class EntrySyncCoordinator internal constructor(
    private val context: Context,
    private val db: AppDatabase,
    private val accountLookup: suspend (Context, String) -> String = ::syncAccount,
    private val connect: suspend (Context, String, String) -> EntrySyncTransport = ::entrySyncTransport,
    private val scheduler: EntrySyncSchedule = EntrySyncWorker,
) {
    private val lock = Mutex()
    private val config = context.getSharedPreferences("entry-sync-local-v1", Context.MODE_PRIVATE)
    private val _provider = MutableStateFlow(config.getString("enabled", "").orEmpty())
    val provider = _provider.asStateFlow()
    private val _status = MutableStateFlow("idle")
    val status = _status.asStateFlow()
    private val _lastSuccess = MutableStateFlow(config.getLong("lastSuccessAt", 0L))
    val lastSuccess = _lastSuccess.asStateFlow()
    private val ledger = EntrySyncLedger(db)
    val history get() = ledger.observeHistory()
    val demoItems get() = db.demoReviewDao().observe()

    internal suspend fun reviewDemo(items: List<DemoReview>, real: Boolean) = lock.withLock {
        ledger.reviewDemo(items, real)
        if (real) request(afterEdit = true)
    }
    private val settings = SettingsRepository(db.settingsDao())
    private val safetyCopy get() = AtomicFile(File(context.noBackupFilesDir, "entries-before-sync.json"))

    suspend fun scheduleAtOpen() = withContext(Dispatchers.IO) {
        lock.withLock {
            // A rebase interrupted by process death can still refer to the replaced dataset.
            ledger.inspectDemoRows(replan = !config.getBoolean("rebase", false))
            // A v4 preview may already have booked both rows. Inspect its actual journal once
            // on upgrade, even if the device is offline or the account is paused. Never seed
            // an unbound device, send anything here or resurrect a replica awaiting replacement.
            if (config.contains("account") && !config.getBoolean("rebase", false) && !config.getBoolean("overlapLocalV2", false)) {
                try {
                    ledger.reviewExistingReplica()
                    check(config.edit().putBoolean("overlapLocalV2", true).commit())
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { _status.value = "error"; return@withLock }
            }
            scheduleEnabled()
        }
    }

    private fun scheduleEnabled() {
        if (provider.value.isEmpty()) return
        scheduler.schedule(context)
        request()
    }

    fun request(afterEdit: Boolean = false) {
        if (provider.value.isNotEmpty()) {
            if (status.value == "idle") _status.value = "pending"
            scheduler.request(context, afterEdit)
        }
    }

    suspend fun enable(target: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (target !in setOf("drive", "nextcloud") || provider.value.isNotEmpty()) return@withLock
            try {
                _status.value = "pending"
                val account = accountLookup(context, target)
                require(account.isNotBlank())
                // A paused device may have pending private entries. Never upload that journal to another account.
                if (config.getBoolean("rebase", false)) resetAfterLocalReplacement()
                val old = config.getString("account", null)
                if (old != null && (old != account || config.getString("target", null) != target)) {
                    _status.value = "auth"
                    return@withLock
                }
                if (old == null) createRecoveryCopy()
                check(config.edit().putString("target", target).putString("account", account)
                    .putString("enabled", target).commit())
                _provider.value = target
                scheduleEnabled()
            } catch (e: CancellationException) { throw e }
              catch (_: SecurityException) { _status.value = "auth" }
              catch (_: Exception) { _status.value = "error" }
        }
    }

    private suspend fun createRecoveryCopy() {
        // Only entries are ever replaced by sync. Preserve precisely those in a normal v7 import file.
        // Recovery evidence includes quarantined originals; a normal backup never does.
        val entries = db.entrySyncDao().storedEntries().map { it.toDomain() }
        val backups = BackupRepository(db, settings)
        val body = backups.toFileContent(backups.createBackupPayload(note = "Before device sync", sections = BackupSections(entries = entries)))
        val file = safetyCopy
        val stream = file.startWrite()
        try {
            stream.write(body.toByteArray(Charsets.UTF_8)); file.finishWrite(stream)
        } catch (e: Throwable) { file.failWrite(stream); throw e }
        val stored = file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        val decoded = backups.analyze(stored)
        check(com.estundnzettl.core.backup.verifyBackupIntegrity(kotlinx.serialization.json.Json.parseToJsonElement(stored)) == BackupIntegrity.VERIFIED &&
            (entries.isEmpty() || decoded.integrity == BackupIntegrity.VERIFIED) && decoded.entries == entries) { "Entry recovery copy failed verification" }
    }

    suspend fun safetyCopyText(): String? = withContext(Dispatchers.IO) {
        try { safetyCopy.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() } }
        catch (_: java.io.FileNotFoundException) { null }
    }

    /** Only compare against the current binding. A reset can intentionally retain an older
     * safety file for export. Never label that file as evidence for the next restore. */
    internal suspend fun preSyncFingerprints(): Map<Long, String>? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!config.contains("account") || config.getBoolean("rebase", false)) return@withLock null
            try {
                val body = safetyCopyText() ?: return@withLock null
                val analysis = BackupRepository(db, settings).analyze(body)
                if (!analysis.valid || analysis.integrity != BackupIntegrity.VERIFIED) return@withLock null
                analysis.entries.map { it.toRow() }.associate { it.id to it.reviewKey() }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { null }
        }
    }

    suspend fun disable() = withContext(Dispatchers.IO) {
        if (provider.value.isNotEmpty()) scheduler.cancel(context)
        lock.withLock { pauseLocked() }
    }

    private fun pauseLocked() {
        if (provider.value.isEmpty()) return
        check(config.edit().remove("enabled").commit())
        _provider.value = ""
        _status.value = "idle"
        scheduler.cancel(context)
    }

    /** A settings-only import still pauses the device, but cannot retire unresolved
     * comparisons, forget its account, discard the outbox or replace the start copy. */
    internal suspend fun <T> restoreBackup(hasEntries: Boolean, block: suspend () -> T): T {
        if (hasEntries) return replaceLocalData(block = block)
        return lock.withLock {
            withContext(Dispatchers.IO) { pauseLocked() }
            block()
        }
    }

    /** Local restore/reset is not a request to delete everyone else's hours. Fence running jobs too. */
    suspend fun <T> replaceLocalData(eraseCopy: Boolean = false, block: suspend () -> T): T = lock.withLock {
        if (!config.contains("account")) return@withLock block().also {
            if (eraseCopy) withContext(Dispatchers.IO) { safetyCopy.delete() }
        }
        withContext(Dispatchers.IO) {
            pauseLocked()
            check(config.edit().putBoolean("rebase", true).commit())
        }
        val result = block()
        // A crash before reset finishes must never re-enable a stale baseline.
        resetAfterLocalReplacement()
        if (eraseCopy) withContext(Dispatchers.IO) { safetyCopy.delete() }
        result
    }

    private suspend fun resetAfterLocalReplacement() {
        ledger.clearLocalReplica()
        withContext(Dispatchers.IO) { check(config.edit().clear().commit()) }
        _lastSuccess.value = 0L
    }

    suspend fun markRead() = ledger.markRead()
    suspend fun resolve(entryId: Long, version: String) = lock.withLock {
        if (provider.value.isEmpty()) return@withLock
        try { ledger.resolve(entryId, version); request(afterEdit = true) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { _status.value = "error" }
    }

    /** Immutable objects + durable local outbox make an interrupted upload safe to repeat. */
    suspend fun runOnce(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val target = provider.value.takeIf { it.isNotEmpty() } ?: return@withLock true
            try {
                _status.value = "running"
                val account = checkNotNull(config.getString("account", null))
                val remote = connect(context, target, account)
                exchangeEntries(ledger, remote)
                // A sign-in, opt-in or scheduled job alone is not a completed exchange.
                val completed = System.currentTimeMillis()
                config.edit().putLong("lastSuccessAt", completed).apply()
                _lastSuccess.value = completed
                _status.value = "idle"
                true
            } catch (e: CancellationException) {
                _status.value = "pending"; throw e
            } catch (_: DemoSyncPaused) {
                _status.value = "review"; true
            } catch (_: SecurityException) {
                _status.value = "auth"; true
            } catch (_: Exception) {
                _status.value = "error"; false
            }
        }
    }
}
