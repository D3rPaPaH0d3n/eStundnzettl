package com.estundnzettl.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.pdf.ReportPdfGenerator
import com.estundnzettl.app.pdf.ReportPdfInput
import com.estundnzettl.core.calc.applyEffectiveDurations
import com.estundnzettl.core.calc.buildArchiveFilename
import com.estundnzettl.core.calc.calculateOvertimeAccount
import com.estundnzettl.core.calc.calculateVacationBalance
import com.estundnzettl.core.calc.calculatePeriodStats
import com.estundnzettl.core.calc.filterEntriesForMonth
import com.estundnzettl.core.calc.getEffectivePdfDisplay
import com.estundnzettl.core.calc.onCallPeriods
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.calc.generateHolidayEntries
import com.estundnzettl.core.calc.hashMonthContent
import com.estundnzettl.core.calc.OvertimeAccountMonth
import com.estundnzettl.core.calc.VacationBalance
import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.model.Attachment
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale as JavaLocale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex

internal enum class ArchiveAction { SKIP_TODAY, CHECK_HASH, WRITE }

/** A manual check bypasses the day limit, not a valid, unchanged delivery. */
internal fun archiveAction(
    ranToday: Boolean, force: Boolean, rewrite: Boolean, hasEntries: Boolean, receipt: Instant?,
): ArchiveAction = when {
    hasEntries && receipt == null -> ArchiveAction.WRITE
    ranToday && !force -> ArchiveAction.SKIP_TODAY
    rewrite -> ArchiveAction.WRITE
    else -> ArchiveAction.CHECK_HASH
}

/** Null means not selected; an empty local path means the system default folder. */
internal data class ArchiveTargets(val local: String?, val drive: String?, val nextcloud: Pair<String?, String?>?) {
    val key = PdfArchiveManager.targetSet(local != null, drive != null, nextcloud != null)
}

internal fun archiveTargets(values: Map<String, String?>, allowNextcloud: Boolean): ArchiveTargets? = with(values) {
    if (get(PdfArchiveManager.KEY_ENABLED) != "true") return null
    ArchiveTargets(
        local = if (get(PdfArchiveManager.KEY_LOCAL) == "true") {
            get(LocalBackupFolder.KEY_PDF_TREE_URI) ?: legacyArchiveFolder(true, get(LocalBackupFolder.KEY_TREE_URI))
        } else null,
        drive = if (get(PdfArchiveManager.KEY_GDRIVE) == "true") {
            get(GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL).orEmpty()
        } else null,
        nextcloud = if (allowNextcloud && get(PdfArchiveManager.KEY_NEXTCLOUD) == "true") {
            get(SettingsRepository.Keys.NEXTCLOUD_URL) to get(SettingsRepository.Keys.NEXTCLOUD_USER)
        } else null,
    ).takeIf { it.key.isNotEmpty() }
}

/**
 * Automatisches monatliches PDF-Archiv — Port von useAutoPdfArchive.ts
 * + pdfArchiveTargets.ts (lokales Ziel; Nextcloud/Google Drive folgen
 * mit den Cloud-Backups in Phase 5).
 *
 * Finalize the previous month first. The daily and content checks may
 * suppress a current report only if its destinations have a receipt.
 */
class PdfArchiveManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val nextcloud: NextcloudManager? = null,
    private val googleDrive: GoogleDriveManager? = null,
) {

    companion object {
        private const val TAG = "PdfArchive"

        // Settings-Keys — identisch zu den SQL-Keys der TS-App, damit die
        // per Legacy-Import übernommenen Werte weitergelten.
        const val KEY_ENABLED = "pdf_archive_enabled"
        const val KEY_LOCAL = "pdf_archive_local"
        const val KEY_NEXTCLOUD = "pdf_archive_nextcloud"
        const val KEY_GDRIVE = "pdf_archive_gdrive"
        const val KEY_LAST_RUN = "pdf_archive_last_run"
        const val KEY_LAST_SUCCESS = "pdf_archive_last_success"
        const val KEY_SUCCESS_TARGETS = "pdf_archive_success_targets"

        fun targetSet(local: Boolean, drive: Boolean, nextcloud: Boolean): String = buildString {
            if (local) append('L')
            if (drive) append('G')
            if (nextcloud) append('N')
        }

        internal fun receipt(values: Map<String, String?>, targets: String): Instant? {
            if (targets.isEmpty() || values[KEY_SUCCESS_TARGETS] != targets) return null
            val timestamp = values[KEY_LAST_SUCCESS] ?: return null
            return runCatching { Instant.parse(timestamp) }.getOrNull()
        }

        internal fun hasEntries(entries: List<Entry>, month: YearMonth = YearMonth.now(), showOnCall: Boolean = true): Boolean {
            val prefix = "$month-"
            return entries.any { it.type != EntryType.ON_CALL && it.date.startsWith(prefix) } ||
                (showOnCall && entries.onCallPeriods(month.atDay(1), month.atEndOfMonth()).isNotEmpty())
        }

        const val KEY_LAST_MONTH = "pdf_archive_last_month"
        const val KEY_FAIL_COUNT = "pdf_archive_fail_count"
        const val KEY_LAST_ERROR = "pdf_archive_last_error"

        /** Hash-Key trägt (wie in der TS-App) den langen Prefix. */
        fun hashKey(year: Int, month: Int): String =
            "estundnzettl_pdf_archive_last_hash_%04d-%02d".format(year, month)
    }

    /** Eingabedaten eines Laufs — Pendant zu latestDataRef im Hook. */
    data class Data(
        val entries: List<Entry>,
        val userData: UserData?,
        val workCodes: List<WorkCode>,
        val locale: AppLocale,
        val calculationConfig: CalculationConfig?,
        /** Alle hochgeladenen Dokumente; pro Monat gefiltert. */
        val attachments: List<Attachment> = emptyList(),
        /** Aufgelöste Dateien der [attachments] (Attachment.id → Datei). */
        val attachmentFiles: Map<String, File> = emptyMap(),
    )

    data class TargetResult(
        val ok: Boolean,
        val target: String,
        val error: String? = null,
        val note: String? = null,
    )

    data class MonthResult(
        val month: String,
        val skipped: Boolean,
        val filename: String,
        val results: List<TargetResult> = emptyList(),
    ) {
        val anyOk: Boolean get() = results.any { it.ok }
        val errors: List<TargetResult> get() = results.filter { !it.ok }

        internal fun deliveredTo(targets: String): Boolean = !skipped && targets.isNotEmpty() &&
            results.size == targets.length && results.all { it.ok } && targetSet(
                local = results.any { it.target == "local" },
                drive = results.any { it.target == "gdrive" },
                nextcloud = results.any { it.target == "nextcloud" },
            ) == targets
    }

    data class RunOutcome(
        val ok: Boolean,
        val reason: String? = null,
        val error: String? = null,
        val results: List<MonthResult> = emptyList(),
    ) {
        val anyRealUpload: Boolean get() = results.any { !it.skipped && it.anyOk }
        val anyFailure: Boolean get() = results.any { !it.skipped && it.errors.isNotEmpty() }
    }

    private val runLock = Mutex()
    private val isRunning = MutableStateFlow(false)
    val running = isRunning.asStateFlow()

    // Include the actual folder/accounts, not just the switches: a destination
    // can change while a PDF is being rendered or uploaded.
    private suspend fun archiveSettings() = settings.observeValues(listOf(
        KEY_ENABLED, KEY_LOCAL, KEY_GDRIVE, KEY_NEXTCLOUD, KEY_LAST_RUN, KEY_LAST_MONTH,
        KEY_LAST_SUCCESS, KEY_SUCCESS_TARGETS, KEY_FAIL_COUNT,
        LocalBackupFolder.KEY_PDF_TREE_URI, LocalBackupFolder.KEY_TREE_URI,
        GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL, SettingsRepository.Keys.NEXTCLOUD_URL,
        SettingsRepository.Keys.NEXTCLOUD_USER,
    )).first()

    private suspend fun stillSelected(targets: ArchiveTargets): Boolean {
        val values = archiveSettings()
        val allowNextcloud = values[KEY_NEXTCLOUD] == "true" && settings.getUserData()?.simpleMode == false
        return archiveTargets(values, allowNextcloud) == targets
    }

    // ─── Ein Monat (Port von runForMonth) ───────────────────────────

    private suspend fun runForMonth(
        data: Data,
        year: Int,
        month: Int,
        targets: ArchiveTargets,
        rewrite: Boolean,
        updates: MutableMap<String, JsonPrimitive>,
    ): MonthResult? {
        val ym = "%04d-%02d".format(year, month)
        val filename = buildArchiveFilename(year, month, data.userData)
        val currentDate = LocalDate.now()
        val language = settings.getString(SettingsRepository.Keys.LANGUAGE)
            ?: I18n.resolveSystemLanguage(JavaLocale.getDefault().language)
        val overtimeAccount = calculateOvertimeAccount(
            data.entries, data.userData, YearMonth.of(year, month),
            currentDate, data.locale, data.calculationConfig,
        )
        val vacationBalance = if (data.userData?.simpleMode == true) null else calculateVacationBalance(
            data.entries, data.userData, YearMonth.of(year, month), data.locale, data.calculationConfig,
        )
        val newHash = hashMonthContent(
            data.entries, data.userData, year, month,
            data.locale, data.calculationConfig, currentDate,
            workCodes = data.workCodes,
            language = language,
            overtimeAccount = overtimeAccount,
            vacationBalance = vacationBalance,
            attachments = data.attachments,
        )
        val key = hashKey(year, month)
        val prevHash = settings.getString(key)

        if (!rewrite && prevHash == newHash) {
            Log.i(TAG, "Hash unverändert für $ym — kein Export.")
            return MonthResult(ym, skipped = true, filename = filename)
        }

        if (prevHash.isNullOrEmpty() && !hasEntries(data.entries, YearMonth.of(year, month), data.showOnCall)) {
            return MonthResult(ym, skipped = true, filename = filename)
        }

        // A failed rewrite must not leave the old hash eligible for a later skip.
        if (rewrite && prevHash != null) settings.setString(key, "")
        val bytes = generateMonthlyPdf(data, year, month, currentDate, overtimeAccount, vacationBalance)

        val results = ArrayList<TargetResult>()
        if (targets.local != null) {
            if (!stillSelected(targets)) return null
            results.add(writeLocalArchive(filename, bytes))
        }
        if (targets.nextcloud != null) {
            if (!stillSelected(targets)) return null
            results.add(uploadNextcloudArchive(filename, bytes))
        }
        if (targets.drive != null) {
            if (!stillSelected(targets)) return null
            results.add(uploadGDriveArchive(filename, bytes))
        }

        val result = MonthResult(ym, skipped = false, filename = filename, results = results)
        if (result.deliveredTo(targets.key)) updates[key] = JsonPrimitive(newHash)
        return result
    }

    /**
     * Erzeugt das Monats-PDF — gleiche Daten-Vorbereitung wie
     * renderMonthlyReportPdfBlob (Feiertage ergänzen, Krank-Korrektur,
     * Stats über den vollen Monat).
     */
    private suspend fun generateMonthlyPdf(
        data: Data,
        year: Int,
        month: Int,
        currentDate: LocalDate,
        overtimeAccount: OvertimeAccountMonth?,
        vacationBalance: VacationBalance?,
    ): ByteArray {
        val holidays = generateHolidayEntries(
            year, month, data.userData, data.locale, data.calculationConfig, currentDate,
        )
        val corrected = applyEffectiveDurations(
            data.entries + holidays, data.userData, data.locale, data.calculationConfig,
        )
        val monthEntries = filterEntriesForMonth(corrected, year, month)
        val monthEntryIds = monthEntries.map { it.id }.toSet()
        val monthAttachments = data.attachments.filter { it.entryId in monthEntryIds }
        val periodStart = LocalDate.of(year, month, 1)
        val periodEnd = YearMonth.of(year, month).atEndOfMonth()
        val stats = calculatePeriodStats(
            monthEntries, data.userData, periodStart, periodEnd,
            corrected, data.locale, data.calculationConfig,
        )

        val language = settings.getString(SettingsRepository.Keys.LANGUAGE)
            ?: I18n.resolveSystemLanguage(JavaLocale.getDefault().language)
        val i18n = I18n.load(context, language)

        return ReportPdfGenerator(i18n).generate(
            ReportPdfInput(
                entries = monthEntries,
                onCallPeriods = if (data.showOnCall) data.entries.onCallPeriods(periodStart, periodEnd) else emptyList(),
                userData = data.userData,
                monthDate = YearMonth.of(year, month),
                filterWeek = null,
                stats = stats,
                workCodes = data.workCodes,
                attachments = monthAttachments,
                attachmentFiles = data.attachmentFiles,
                customNote = "",
                locale = data.locale,
                calculationConfig = data.calculationConfig,
                overtimeAccount = overtimeAccount,
                vacationBalance = vacationBalance,
            ),
        )
    }

    /** Nextcloud-Ziel — Port von uploadNextcloudArchive (pdfArchiveTargets.ts). */
    private suspend fun uploadNextcloudArchive(filename: String, bytes: ByteArray): TargetResult {
        val creds = nextcloud?.getCredentials()
            ?: return TargetResult(false, "nextcloud", error = "Nextcloud nicht konfiguriert")
        return try {
            NextcloudClient.uploadBinaryToPath(
                creds.url, creds.user, creds.appPassword,
                listOf("eStundnzettl", "Archiv"), filename, bytes, "application/pdf",
            )
            TargetResult(true, "nextcloud")
        } catch (e: Exception) {
            Log.w(TAG, "Nextcloud PDF-Archiv fehlgeschlagen", e)
            TargetResult(false, "nextcloud", error = e.message)
        }
    }

    /** Google-Drive-Ziel — Port von uploadGDriveArchive (drive.file-Scope). */
    private suspend fun uploadGDriveArchive(filename: String, bytes: ByteArray): TargetResult {
        val drive = googleDrive
            ?: return TargetResult(false, "gdrive", error = "Google Drive nicht konfiguriert")
        return try {
            val token = drive.authorize(GoogleDriveManager.SCOPE_FILE)
            drive.uploadPdfArchive(token, filename, bytes)
            TargetResult(true, "gdrive")
        } catch (e: GoogleDriveManager.AuthRequiredException) {
            TargetResult(false, "gdrive", error = "Google Drive Anmeldung erforderlich")
        } catch (e: Exception) {
            Log.w(TAG, "GDrive PDF-Archiv fehlgeschlagen", e)
            TargetResult(false, "gdrive", error = describeGoogleDriveError(e).detail)
        }
    }

    // ─── Lokales Ziel (Port von writeLocalArchive) ──────────────────

    private suspend fun writeLocalArchive(filename: String, bytes: ByteArray): TargetResult {
        val folder = LocalBackupFolder(context, settings, archive = true)
        if (folder.treeUri() != null) {
            return try {
                if (folder.writeArchive(filename, bytes)) TargetResult(true, "local")
                else TargetResult(false, "local", error = "PDF-Ordner nicht beschreibbar")
            } catch (e: SecurityException) {
                TargetResult(false, "local", error = "Kein Zugriff auf den PDF-Ordner")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Stufe 1: Dokumente/eStundnzettl/Archiv/ (im Dateimanager sichtbar)
            try {
                writeViaMediaStore(filename, bytes, "Documents/eStundnzettl/Archiv/")
                return TargetResult(true, "local", note = "Dokumente/eStundnzettl/Archiv/")
            } catch (e: Exception) {
                Log.w(TAG, "Stufe 1 (Documents/eStundnzettl/Archiv) fehlgeschlagen", e)
            }

            // Stufe 2: Dokumente/ flach
            try {
                writeViaMediaStore(filename, bytes, "Documents/")
                return TargetResult(true, "local", note = "Dokumente/ (flach, ohne Unterordner)")
            } catch (e: Exception) {
                Log.w(TAG, "Stufe 2 (Documents/ flach) fehlgeschlagen", e)
            }
        }

        // Stufe 3: app-externer privater Storage (immer beschreibbar,
        // per USB/Dateimanager mit App-Zugriff erreichbar)
        return try {
            val dir = File(context.getExternalFilesDir(null), "Archiv").apply { mkdirs() }
            File(dir, filename).writeBytes(bytes)
            TargetResult(true, "local", note = "Android/data/${context.packageName}/files/Archiv/ (app-privat)")
        } catch (e: Exception) {
            Log.w(TAG, "Stufe 3 (External/Archiv) fehlgeschlagen", e)
            TargetResult(false, "local", error = "Alle Lokal-Pfade scheiterten. Letzter Fehler: ${e.message}")
        }
    }

    /**
     * Schreibt via MediaStore und aktualisiert eine vorhandene Datei
     * gleichen Namens statt Duplikate ("… (1).pdf") anzulegen — das
     * Archiv überschreibt denselben Monats-Export mehrmals täglich.
     */
    private fun writeViaMediaStore(filename: String, bytes: ByteArray, relativePath: String) {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val existingId = resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
            arrayOf(filename, relativePath),
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

        val uri = if (existingId != null) {
            ContentUris.withAppendedId(collection, existingId)
        } else {
            resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                },
            ) ?: throw IOException("MediaStore-Insert lieferte keine URI")
        }

        resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            ?: throw IOException("MediaStore-OutputStream nicht verfügbar")
    }

    // ─── Kompletter Lauf (Port von performRun) ──────────────────────

    private val Data.showOnCall: Boolean
        get() = userData?.simpleMode != true && getEffectivePdfDisplay(calculationConfig).showOnCall

    suspend fun performRun(data: Data, source: String, force: Boolean = false, rewrite: Boolean = false): RunOutcome {
        if (rewrite) runLock.lock() else if (!runLock.tryLock()) {
            Log.i(TAG, "performRun ($source) — bereits laufend, skip.")
            return RunOutcome(ok = false, reason = "already-running")
        }
        try {
            val values = archiveSettings()
            val targets = archiveTargets(values, data.userData?.simpleMode == false)
                ?: return RunOutcome(ok = false, reason = "disabled")
            if (data.userData == null) return RunOutcome(ok = false, reason = "no-data")

            val now = LocalDate.now()
            val currentYM = YearMonth.from(now)
            val hasEntries = hasEntries(data.entries, currentYM, data.showOnCall)
            val action = archiveAction(values[KEY_LAST_RUN] == now.toString(), force, rewrite,
                hasEntries, receipt(values, targets.key))
            if (action == ArchiveAction.SKIP_TODAY) {
                Log.i(TAG, "performRun ($source) — heute bereits gelaufen, skip.")
                return RunOutcome(ok = false, reason = "already-today")
            }

            isRunning.value = true
            val lastYM = values[KEY_LAST_MONTH].orEmpty()
            val results = ArrayList<MonthResult>()
            val updates = mutableMapOf(KEY_LAST_RUN to JsonPrimitive(now.toString()))

            // Monats-Übergang: Vormonat finalisieren
            if (lastYM.isNotEmpty() && lastYM != currentYM.toString()) {
                val parts = lastYM.split("-").mapNotNull { it.toIntOrNull() }
                if (parts.size == 2 && parts[0] > 0 && parts[1] in 1..12) {
                    Log.i(TAG, "Monats-Übergang erkannt: finalisiere $lastYM")
                    results.add(
                        runForMonth(data, parts[0], parts[1], targets, rewrite, updates)
                            ?: return RunOutcome(ok = false, reason = "targets-changed"),
                    )
                }
            }

            // Aktueller Monat
            val current = runForMonth(data, now.year, now.monthValue, targets, action == ArchiveAction.WRITE, updates)
                ?: return RunOutcome(ok = false, reason = "targets-changed")
            results.add(current)

            val outcome = RunOutcome(ok = true, results = results, reason = if (hasEntries) null else "no-entries")
            // Keep a failed month-end report due for the next run.
            if (results.size == 1 || results.first().errors.isEmpty()) {
                updates[KEY_LAST_MONTH] = JsonPrimitive(currentYM.toString())
            }
            if (outcome.anyFailure) {
                val count = values[KEY_FAIL_COUNT]?.toIntOrNull() ?: 0
                val msg = results.flatMap { r -> r.errors.map { "${it.target}: ${it.error}" } }
                    .joinToString(" · ")
                updates[KEY_FAIL_COUNT] = JsonPrimitive((count + 1).toString())
                updates[KEY_LAST_ERROR] = JsonPrimitive(msg)
            } else if (hasEntries && current.deliveredTo(targets.key)) {
                // A rollover upload or a no-op cannot certify the current report.
                updates[KEY_FAIL_COUNT] = JsonPrimitive("0")
                updates[KEY_LAST_ERROR] = JsonPrimitive("")
                updates[KEY_LAST_SUCCESS] = JsonPrimitive(Instant.now().toString())
                updates[KEY_SUCCESS_TARGETS] = JsonPrimitive(targets.key)
            }
            if (results.any { !it.skipped } && !stillSelected(targets)) {
                return RunOutcome(ok = false, reason = "targets-changed")
            }
            settings.setRawBatch(updates)
            return outcome
        } catch (e: Exception) {
            Log.e(TAG, "performRun fehlgeschlagen", e)
            val msg = e.message ?: e.toString()
            try {
                settings.setString(KEY_LAST_ERROR, msg)
            } catch (_: Exception) {
            }
            return RunOutcome(ok = false, error = msg)
        } finally {
            isRunning.value = false
            runLock.unlock()
        }
    }
}
