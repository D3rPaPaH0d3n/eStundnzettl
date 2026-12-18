package com.estundnzettl.app

import android.app.Application
import android.app.Activity
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import com.estundnzettl.app.data.sync.ENTRY_SYNC_DRIVE_EMAIL
import com.estundnzettl.app.data.sync.syncDriveLabel
import com.estundnzettl.app.data.sync.SyncHistoryItem
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.estundnzettl.app.data.AttachmentCompressor
import com.estundnzettl.app.data.AttachmentsRepository
import com.estundnzettl.app.data.MAX_IMAGE_INPUT_BYTES
import com.estundnzettl.app.data.MAX_PDF_BYTES
import com.estundnzettl.app.data.compressedImageFileName
import com.estundnzettl.app.data.AutoBackupManager
import com.estundnzettl.app.data.RestoreResult
import com.estundnzettl.app.data.BackupRepository
import com.estundnzettl.app.data.demoCount
import com.estundnzettl.app.data.db.refreshDemoReview
import com.estundnzettl.app.data.db.DemoReview
import com.estundnzettl.app.data.EntriesRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.data.toRow
import com.estundnzettl.app.data.EntryIdGenerator
import com.estundnzettl.app.data.GoogleDriveError
import com.estundnzettl.app.data.GoogleDriveErrorKind
import com.estundnzettl.app.data.GoogleDriveManager
import com.estundnzettl.app.data.LegacyDbImporter
import com.estundnzettl.app.data.LocalBackupFolder
import com.estundnzettl.app.data.NextcloudClient
import com.estundnzettl.app.data.NextcloudManager
import com.estundnzettl.app.data.PdfArchiveManager
import com.estundnzettl.app.data.SecretStore
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.UpdateCheck
import com.estundnzettl.app.data.WorkCodesRepository
import com.estundnzettl.app.data.describeGoogleDriveError
import com.estundnzettl.app.data.googleDriveFailureNeedsReconnect
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.Haptics
import com.estundnzettl.core.backup.BackupAnalysis
import com.estundnzettl.core.backup.BackupIntegrity
import com.estundnzettl.core.calc.AppData
import com.estundnzettl.core.calc.EntryFormInput
import com.estundnzettl.core.calc.OvertimeAccountMonth
import com.estundnzettl.core.calc.isOrdinaryWork
import com.estundnzettl.core.calc.SaveEntryResult
import com.estundnzettl.core.calc.WorkCodes
import com.estundnzettl.core.calc.WorkCodeDraftResult
import com.estundnzettl.core.calc.calculateOvertimeAccount
import com.estundnzettl.core.calc.deriveAppData
import com.estundnzettl.core.calc.getBlankCalculationConfig
import com.estundnzettl.core.calc.getDefaultCalculationConfig
import com.estundnzettl.core.calc.keepingOvertimeAccountOf
import com.estundnzettl.core.calc.getDefaultTimesForDate
import com.estundnzettl.core.calc.latestEligibleWorkEntry
import com.estundnzettl.core.calc.onCallPeriod
import com.estundnzettl.core.calc.prepareEntryToSave
import com.estundnzettl.core.calc.resolveDefaultWorkCode
import com.estundnzettl.core.calc.validateWorkCodeDraft
import com.estundnzettl.core.calc.withPayout
import com.estundnzettl.core.config.toJson
import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.locale.holidays.toDateString
import com.estundnzettl.core.model.Attachment
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.PauseInterval
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.OvertimeAccountConfig
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WORK_CODE_PRESETS
import com.estundnzettl.core.model.WorkCode
import com.estundnzettl.core.model.WorkScheduleChange
import com.estundnzettl.core.calc.daysAt
import com.estundnzettl.core.calc.withSchedule
import com.estundnzettl.core.calc.scheduledTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale as JavaLocale

private const val GOOGLE_DRIVE_TAG = "GoogleDriveFlow"

internal fun autoCheckoutDays(startDate: LocalDate, today: LocalDate): Int =
    ChronoUnit.DAYS.between(startDate, today).toInt().coerceAtLeast(1)

/** Pause already finished plus a pause that is still open at [until]. */
internal fun timerPauseMinutes(
    accumulatedPauseMs: Long,
    pauseStartedAt: Instant?,
    until: Instant,
): Int {
    val openPauseMs = if (pauseStartedAt == null) {
        0L
    } else {
        (until.toEpochMilli() - pauseStartedAt.toEpochMilli()).coerceAtLeast(0L)
    }
    val totalMs = accumulatedPauseMs.coerceAtLeast(0L) + openPauseMs
    return Math.round(totalMs / 1000.0 / 60.0).toInt().coerceAtLeast(0)
}

internal fun shouldResolveAutomaticWorkCode(form: FormUiState): Boolean =
    form.entryType == "work" && form.code != WorkCodes.ARRIVAL &&
        form.code != WorkCodes.DRIVE && form.codeIsAutomatic

/** Immediate repository snapshot update while Room's observable query catches up. */
internal fun withUpsertedEntry(entries: List<Entry>, saved: Entry): List<Entry> {
    var replaced = false
    val updated = entries.map { entry ->
        if (entry.id == saved.id) {
            replaced = true
            saved
        } else {
            entry
        }
    }
    return if (replaced) updated else listOf(saved) + updated
}

/** No original means insert only; no replacement means delete only. */
internal suspend fun AppDatabase.writeEntryIfUnchanged(original: Entry?, replacement: EntryRow?): Boolean {
    val id = replacement?.id ?: (original?.id as? EntryId.Numeric)?.value ?: return false
    return withTransaction {
        val entries = entryDao()
        // A held sync original is deliberately absent from getById(), but its ID is occupied.
        if (original == null) return@withTransaction replacement != null && entries.insertNew(replacement) != -1L
        if (entries.getById(id)?.toDomain() != original) return@withTransaction false
        if (replacement == null) entries.deleteWithAttachments(id) else entries.upsert(replacement)
        if (demoReviewDao().all().any { it.entryId == id }) refreshDemoReview()
        true
    }
}

internal enum class WhatsNewDecision { SHOW, MARK_CURRENT, NONE }

internal class AttachmentValidationException(val translationKey: String) : Exception()

internal fun decideWhatsNew(
    lastSeenVersionCode: Int?,
    currentVersionCode: Int,
    hasExistingProfile: Boolean,
    hasCurrentChangelog: Boolean,
): WhatsNewDecision = when {
    !hasCurrentChangelog -> WhatsNewDecision.MARK_CURRENT
    lastSeenVersionCode == null && hasExistingProfile -> WhatsNewDecision.SHOW
    lastSeenVersionCode == null -> WhatsNewDecision.MARK_CURRENT
    currentVersionCode > lastSeenVersionCode -> WhatsNewDecision.SHOW
    else -> WhatsNewDecision.NONE
}

/** Formular-Zustand — Port von useFormState. */
data class FormUiState(
    val entryType: String = "work",
    val formDate: String = LocalDate.now().toDateString(),
    val startTime: String = "06:00",
    val endTime: String = "16:30",
    val pauseDuration: Int = 30,
    val project: String = "",
    val code: Int = 1,
    /** True until the user explicitly chooses a code in this form. */
    val codeIsAutomatic: Boolean = true,
    val editingEntry: Entry? = null,
    val isLiveEntry: Boolean = false,
    val specialManualMode: Boolean = false,
    /** Nächtigung (nur Arbeit). */
    val overnight: Boolean = false,
    val pauseIntervals: List<PauseInterval> = emptyList(),
    val endDate: String? = null,
)

internal fun editForm(entry: Entry, defaultCode: () -> Int): FormUiState {
    val isDrive = entry.type == EntryType.WORK && entry.code == WorkCodes.DRIVE
    val isSpecial = entry.type == EntryType.VACATION || entry.type == EntryType.SICK ||
        entry.type == EntryType.TIME_COMP
    val specialManual = isSpecial && !entry.start.isNullOrEmpty() && !entry.end.isNullOrEmpty()

    var form = FormUiState(
        entryType = if (isDrive) "drive" else entry.type.wireName,
        formDate = entry.date,
        editingEntry = entry,
        specialManualMode = specialManual,
        code = entry.code ?: defaultCode(),
        codeIsAutomatic = false,
        overnight = entry.overnight,
    )
    form = when {
        entry.type == EntryType.WORK -> form.copy(
            startTime = entry.start ?: "06:00",
            endTime = entry.end ?: "16:30",
            pauseDuration = if (isDrive || entry.pauseIntervals.isNotEmpty()) 0 else entry.pause,
            pauseIntervals = entry.pauseIntervals,
            project = entry.project ?: "",
        )
        entry.type == EntryType.ON_CALL -> form.copy(
            startTime = entry.start ?: "06:00", endTime = entry.end ?: "16:30",
            endDate = entry.endDate, pauseDuration = 0,
        )
        specialManual -> form.copy(
            startTime = entry.start!!,
            endTime = entry.end!!,
            pauseDuration = 0,
            project = "",
        )
        else -> form.copy(pauseDuration = 0, project = "")
    }
    return form
}

internal fun FormUiState.asInput() = EntryFormInput(
    entryType = entryType,
    endDate = endDate,
    formDate = formDate,
    startTime = startTime,
    endTime = endTime,
    pauseDuration = pauseDuration,
    pauseIntervals = pauseIntervals,
    project = project,
    code = code,
    specialManualMode = specialManualMode,
    editingEntry = editingEntry,
    overnight = overnight,
)

/** Live-Timer-Zustand — Persistenz-Shape identisch zur TS-App. */
@Serializable
data class TimerUiState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val startTime: String? = null,        // ISO string
    val pauseStartTime: String? = null,   // ISO string
    val accumulatedPause: Long = 0,       // milliseconds
)

/**
 * Captured timer values kept until the entry is saved.
 * The timer bar itself is cleared, so the screen stays the same.
 */
@Serializable
internal data class PendingTimerCapture(
    val formDate: String,
    val startTime: String,
    val endTime: String,
    val pauseDuration: Int,
    val code: Int,
)

/** One-shot Toast-Nachricht (i18n-Key + Argumente, oder bereits übersetzter Text). */
enum class UiMessageTone { SUCCESS, INFO, WARNING, ERROR }

enum class UiMessageDuration { SHORT, LONG, UNTIL_DISMISSED }

data class UiMessage(
    val key: String,
    val args: List<Pair<String, Any?>> = emptyList(),
    /** true = `key` ist bereits der fertige Anzeigetext. */
    val raw: Boolean = false,
    val tone: UiMessageTone = toneForMessageKey(key),
    val duration: UiMessageDuration = when (tone) {
        UiMessageTone.ERROR, UiMessageTone.WARNING -> UiMessageDuration.LONG
        else -> UiMessageDuration.SHORT
    },
)

internal fun RestoreResult.messageOr(success: UiMessage): UiMessage =
    if (available == expected) success else UiMessage(
        "settings.toast.restoreDocumentsIncomplete",
        listOf("available" to available, "expected" to expected, "missing" to expected - available),
        tone = UiMessageTone.WARNING,
    )

/**
 * Übergang für vorhandene i18n-Aufrufe: Die Darstellungsart hängt nur vom
 * stabilen Übersetzungsschlüssel ab, niemals vom deutschen/englischen Text.
 * Neue Aufrufer sollen den Tone direkt am UiMessage angeben.
 */
internal fun toneForMessageKey(key: String): UiMessageTone = when (key) {
    "toasts.entry.startEqualsEnd", "toasts.entry.overlap",
    "settings.backup.toast.pollingTimeout", "settings.backup.toast.ncConnectFirst",
    "settings.backup.toast.gdriveCancelled", "onboarding.toast.nameRequired",
    "onboarding.toast.localeRequired", "onboarding.toast.backupNotFound",
    "onboarding.toast.ncRestoreNotFound", "onboarding.toast.restoreProfileNeeded" ->
        UiMessageTone.WARNING

    "toasts.entry.saved", "toasts.entry.updated", "toasts.entry.deleted",
    "toasts.timer.started", "toasts.timer.captured", "toasts.appReset",
    "settings.language.toast", "settings.toast.materialYouOn", "settings.toast.materialYouOff",
    "settings.toast.expertOn", "settings.toast.expertOff", "settings.toast.timeUpdated",
    "settings.toast.restoreSuccess",
    "settings.backup.toast.ncConnectedAs", "settings.backup.toast.ncDisconnected",
    "settings.backup.toast.ncTestOk", "settings.backup.toast.gdriveConnected" -> UiMessageTone.SUCCESS

    else -> when {
        key.endsWith("Failed", ignoreCase = true) ||
            key.endsWith("Error", ignoreCase = true) ||
            key.contains("invalid", ignoreCase = true) ||
            key.contains("integrityMismatch", ignoreCase = true) ||
            key.contains("folderAccessError", ignoreCase = true) ||
            key.contains("unavailable", ignoreCase = true) -> UiMessageTone.ERROR
        else -> UiMessageTone.INFO
    }
}

data class MainUiState(
    val demo: DemoSession? = null,
    val loading: Boolean = true,
    val view: String = "dashboard",
    val currentMonth: YearMonth = YearMonth.now(),
    val appData: AppData? = null,
    /** Unadjusted rows from the same snapshot as [appData], not a live lookup by ID. */
    val dashboardOriginals: List<Entry> = emptyList(),
    val userData: UserData? = null,
    val workCodes: List<WorkCode> = emptyList(),
    val locale: AppLocale = getLocale(null),
    val calculationConfig: CalculationConfig? = null,
    val theme: String = "system",
    val language: String = I18n.DEFAULT_LANGUAGE,
    val form: FormUiState = FormUiState(),
    val timer: TimerUiState = TimerUiState(),
    /** Entry, dessen Löschung gerade bestätigt werden soll. */
    val deleteTarget: Entry? = null,
    val materialYouEnabled: Boolean = false,
    /** Backup-Analyse, die auf die Import-Entscheidung (ALL/ENTRIES_ONLY) wartet. */
    val pendingImport: BackupAnalysis? = null,
    val setupProgress: SetupProgress? = null,
    val onboarding: OnboardingUiState = OnboardingUiState(),
    /** Alle Anhänge (Metadaten) — Pendant zum useAttachments-State. */
    val attachments: List<Attachment> = emptyList(),
    /** MRU-Label-Vorschläge für neue Anhänge. */
    val labelSuggestions: List<String> = emptyList(),
    /** Entry, dessen Anhänge gerade verwaltet werden (AttachmentManager offen). */
    val attachmentEntry: Entry? = null,
    /** App-Tour sichtbar (einmalig nach dem Onboarding). */
    val showTour: Boolean = false,
    /** Einmaliges Signal für Googles unveränderten nativen In-App-Review-Dialog. */
    val requestInAppReview: Boolean = false,
    /** Nextcloud-Verbindungszustand für Backup-/Archiv-UI. */
    val nextcloud: NextcloudUiState = NextcloudUiState(),
    /** Google-Drive-Verbindungszustand (Backup + PDF-Archiv getrennt). */
    val googleDrive: GoogleDriveUiState = GoogleDriveUiState(),
    /** Persistierter Zustand der letzten Google-Drive-Backupversuche. */
    val backupHealth: BackupHealthUiState = BackupHealthUiState(),
    /** Neueres GitHub-Release (nur Sideload-Installationen). */
    val updateAvailable: UpdateCheck.Release? = null,
    /** Einmaliges Willkommens-Popup nach der Migration von der Capacitor-App. */
    val showNativeWelcome: Boolean = false,
    /** Nach einem Update einmalig sichtbares Änderungsprotokoll. */
    val showWhatsNew: Boolean = false,
    val whatsNewVersion: String? = null,
    /** Hinweis aufs ZA-Konto weggeklickt (bis zum Laden: true, damit nichts aufblitzt). */
    val overtimeAccountHintDismissed: Boolean = true,
    val dashboardOldestFirst: Boolean = false,
    /** Hinweis auf Tage ohne Eintrag (Einstellung; bis zum Laden aus, damit nichts aufblitzt). */
    val missingDaysHintEnabled: Boolean = false,
    /** Bis zu diesem Tag sind Tage ohne Eintrag schon ausgeblendet. */
    val missingDaysAcknowledgedThrough: LocalDate? = null,
)

internal fun MainUiState.dashboardEntryAction(action: (Entry) -> Unit): (Entry) -> Unit = { shown ->
    dashboardOriginals.firstOrNull { it.id == shown.id }?.let(action)
}

data class NextcloudUiState(
    val needsHttps: Boolean = false,
    val connected: Boolean = false,
    val user: String = "",
    val connecting: Boolean = false,
)

data class GoogleDriveUiState(
    val syncAccountEmail: String = "",
    val backupConnected: Boolean = false,
    val backupEmail: String = "",
    val backupReconnectRequired: Boolean = false,
    val pdfConnected: Boolean = false,
    val pdfEmail: String = "",
    val pdfReconnectRequired: Boolean = false,
    val playServices: GooglePlayServicesStatus = GooglePlayServicesStatus.CHECKING,
)

data class BackupHealthUiState(
    val googleDriveFailureCount: Int = 0,
    /** Technisches Detail des letzten Fehlers (z. B. "Play Services 10 (DEVELOPER_ERROR)"). */
    val googleDriveLastError: String = "",
    val googleDriveLastErrorKind: GoogleDriveErrorKind? = null,
    val googleDriveLastSuccess: String = "",
)

enum class GooglePlayServicesStatus {
    CHECKING, AVAILABLE, MISSING, UPDATE_REQUIRED, DISABLED, INVALID, UNAVAILABLE,
}

internal fun googlePlayServicesStatus(errorCode: Int): GooglePlayServicesStatus = when (errorCode) {
    0 -> GooglePlayServicesStatus.AVAILABLE
    1 -> GooglePlayServicesStatus.MISSING
    2 -> GooglePlayServicesStatus.UPDATE_REQUIRED
    3 -> GooglePlayServicesStatus.DISABLED
    9 -> GooglePlayServicesStatus.INVALID
    else -> GooglePlayServicesStatus.UNAVAILABLE
}

internal fun shouldShowGoogleDriveBackupWarning(
    failureCount: Int,
    reconnectRequired: Boolean,
    alreadyShown: Boolean,
): Boolean = !alreadyShown && (reconnectRequired || failureCount >= 3)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    // internal: die Diagnose der Beta-Variante liest darüber (src/beta)
    internal val db = (application as EStundnzettlApp).database
    private val sync = (application as EStundnzettlApp).entrySync
    // Cold Room flows. The normal dashboard never collects legacy example rows.
    val legacyEntriesAvailable = db.demoReviewDao().observeAvailable()
    val legacyEntryDetails = sync.demoItems
    fun reviewDemo(items: List<DemoReview>, real: Boolean) {
        viewModelScope.launch {
            try {
                sync.reviewDemo(items, real)
                refreshAttachments()
                scheduleDataProtection()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (_: Exception) { emit(UiMessage("demo.reviewFailed", tone = UiMessageTone.WARNING)) }
        }
    }
    val entrySyncProvider = sync.provider
    val entrySyncStatus = sync.status
    val entrySyncLastSuccess = sync.lastSuccess
    val entrySyncHistory: StateFlow<List<SyncHistoryItem>> = sync.history
        // Accepting an overlap can move existing local attachments to the chosen entry.
        .onEach { refreshAttachments() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun enableEntrySync(provider: String) { viewModelScope.launch { sync.enable(provider) } }
    fun disableEntrySync() { viewModelScope.launch { sync.disable() } }
    fun requestEntrySync() { sync.request() }
    fun readEntrySyncHistory() { viewModelScope.launch { sync.markRead() } }
    fun resolveEntrySync(entryId: Long, version: String) { viewModelScope.launch { sync.resolve(entryId, version) } }
    suspend fun getPreSyncCopy() = sync.safetyCopyText()
    internal suspend fun preSyncFingerprints() = sync.preSyncFingerprints()

    private val entriesRepo = EntriesRepository(db)
    private val workCodesRepo = WorkCodesRepository(db)
    private val attachmentsRepo = AttachmentsRepository(db)
    val settings = SettingsRepository(db.settingsDao())
    internal val pdfDelivery = (application as EStundnzettlApp).pdfDelivery
    internal val secrets = SecretStore(application)
    private val nextcloudManager = NextcloudManager(settings, secrets)
    internal val googleDrive = GoogleDriveManager(application, settings)
    private val pdfArchive =
        PdfArchiveManager(application, settings, nextcloudManager, googleDrive)

    private val timerJson = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private var allEntries: List<Entry> = emptyList()
    private var persistedLastCode: Int? = null

    init {
        viewModelScope.launch {
            // Einmaliges Willkommens-Popup für Umsteiger von der
            // Capacitor-Version (Migration gelaufen, Popup noch nie gezeigt)
            if (settings.getString(LegacyDbImporter.MIGRATION_MARKER_KEY) != null &&
                settings.getString(KEY_NATIVE_WELCOME_SEEN) != "1"
            ) {
                _state.update { it.copy(showNativeWelcome = true) }
            }
            val hintDismissed = settings.getString(KEY_OVERTIME_ACCOUNT_HINT_DISMISSED) == "1"
            val missingDaysHintEnabled = !settings.getBoolean(KEY_MISSING_DAYS_HINT_DISABLED)
            val missingDaysAck = settings.getString(KEY_MISSING_DAYS_ACK)
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            _state.update {
                it.copy(
                    overtimeAccountHintDismissed = hintDismissed,
                    missingDaysHintEnabled = missingDaysHintEnabled,
                    missingDaysAcknowledgedThrough = missingDaysAck,
                )
            }

            // GitHub-Update-Check (nur Sideload; Debug-Builds prüfen nie)
            launch {
                val release = UpdateCheck.check(
                    getApplication(),
                    settings,
                    currentVersion = BuildConfig.VERSION_NAME,
                    isDebugBuild = BuildConfig.DEBUG,
                )
                if (release != null) {
                    _state.update { it.copy(updateAvailable = release) }
                }
            }
            pdfDelivery.snapshot()
            loadSettings()
            launch {
                pdfDelivery.state.drop(1).collect { scheduleAutoBackup() }
            }
            sync.scheduleAtOpen() // isolate legacy examples before any totals, defaults or reports
            // Timer-/Formular-Defaults brauchen Historie bereits vor dem Flow-Collect.
            allEntries = entriesRepo.getAll()
            reconcileMigratedGoogleAuthorization()
            restoreTimer()
            // A name is optional. Do not send existing or restored records back through setup.
            if (_state.value.userData == null && allEntries.isEmpty() && !db.demoReviewDao().available()) {
                _state.update { it.copy(onboarding = OnboardingUiState(active = true)) }
            }
            prepareWhatsNew()
            refreshAttachments()
            refreshNextcloudState(connecting = false)
            refreshGoogleState()
            refreshBackupHealth()
            // Startup-Check des PDF-Archivs (verzögert wie in der TS-App,
            // damit DB-/Settings-Loads abgeschlossen sind)
            viewModelScope.launch {
                kotlinx.coroutines.delay(3000)
                autoPdfArchiveRun("startup")
                maybeRequestInAppReview()
            }
            entriesRepo.observeAll().collect { entries ->
                allEntries = entries
                recompute()
                _state.update { it.copy(loading = false) }
                // Debounced Auto-Save wie useAutoBackup (2 s nach Änderung)
                scheduleDataProtection()
            }
        }
    }

    private suspend fun loadSettings() {
        val userData = settings.getUserData()
        val setup = SetupProgress.decode(settings.getString(SetupProgress.KEY))
        val localeId = settings.getLocaleId()
        val locale = getLocale(localeId)
        val days = userData.daysAt(LocalDate.now().toString(), locale)
        val config = settings.getCalculationConfig(days).copy(weeklyTargetMinutes = days.sum())
        val theme = settings.getTheme()
        val language = settings.getString(SettingsRepository.Keys.LANGUAGE)
            ?: I18n.resolveSystemLanguage(JavaLocale.getDefault().language)
        val codes = workCodesRepo.getAll()
        val dashboardOldestFirst = settings.getBoolean(KEY_DASHBOARD_OLDEST_FIRST)
        val materialYou = settings.getBoolean("material_you_enabled")
        persistedLastCode = settings.getInt("last_code")
        _state.update {
            it.copy(
                userData = userData,
                setupProgress = setup,
                locale = locale,
                calculationConfig = config,
                theme = theme,
                language = language,
                workCodes = codes,
                dashboardOldestFirst = dashboardOldestFirst,
                materialYouEnabled = materialYou,
            )
        }
    }

    private fun recompute() {
        val s = _state.value
        val month = s.currentMonth
        val monthEntries = allEntries.filter { entry ->
            entry.date.startsWith("%04d-%02d".format(month.year, month.monthValue))
        }
        val appData = deriveAppData(
            entries = monthEntries,
            userData = s.userData,
            viewYear = month.year,
            viewMonth1Based = month.monthValue,
            allEntries = allEntries,
            today = LocalDate.now(),
            locale = s.locale,
            config = s.calculationConfig,
        )
        val originals = monthEntries.filterNot { it.type == EntryType.ON_CALL } + appData.onCallPeriods.map { it.entry }
        _state.update { it.copy(appData = appData, dashboardOriginals = originals) }
    }

    // ─── Navigation & Monat ──────────────────────────────────

    fun setView(view: String) {
        val leavingCapturedEntry = _state.value.view == "add" && view != "add"
        _state.update { it.copy(view = view) }
        if (view == "dashboard") {
            _state.update {
                it.copy(
                    form = it.form.copy(editingEntry = null)
                )
            }
        }
        if (leavingCapturedEntry) clearPendingTimerCapture()
    }

    fun changeMonth(delta: Long) {
        _state.update { it.copy(currentMonth = it.currentMonth.plusMonths(delta)) }
        recompute()
    }

    fun setMonth(month: YearMonth) {
        _state.update { it.copy(currentMonth = month) }
        recompute()
    }

    // ─── Bericht (PDF) ───────────────────────────────────────

    /** Rohliste aller Einträge (unkorrigiert) — für den PDF-Bericht. */
    fun rawAllEntries(): List<Entry> = allEntries

    /** Aktueller ZA-Kontostand (heute), unabhängig vom angezeigten Monat. */
    fun currentOvertimeAccount(): OvertimeAccountMonth? {
        val s = _state.value
        return calculateOvertimeAccount(
            allEntries, s.userData, YearMonth.now(), LocalDate.now(), s.locale, s.calculationConfig,
        )
    }

    // ─── Automatisches PDF-Archiv ────────────────────────────

    private suspend fun pdfArchiveData(): PdfArchiveManager.Data {
        // A sync or restore can change visibility just before Room delivers its UI flow.
        val (entries, attachments) = db.withTransaction { entriesRepo.getAll() to attachmentsRepo.getAll() }
        return PdfArchiveManager.Data(
            entries = entries,
            userData = _state.value.userData,
            workCodes = _state.value.workCodes,
            locale = _state.value.locale,
            calculationConfig = _state.value.calculationConfig,
            attachments = attachments,
            attachmentFiles = attachments.associate { it.id to attachmentFile(it) },
        )
    }

    private suspend fun archiveBookedEntries(source: String, force: Boolean = false, rewrite: Boolean = false): PdfArchiveManager.RunOutcome {
        return pdfArchive.performRun(pdfArchiveData(), source, force = force, rewrite = rewrite)
    }

    /** Auto-Trigger (Startup/Resume) — Fehler landen nur im Log/Setting. */
    fun autoPdfArchiveRun(source: String) {
        // Nie mit halb geladenen Daten laufen: Ein leerer Entry-Stand
        // würde sonst Hash + Archiv-PDF mit leerem Monat überschreiben.
        if (_state.value.loading) return
        viewModelScope.launch { archiveBookedEntries(source) }
    }

    /** Manueller "Jetzt ausführen"-Lauf aus den Einstellungen. */
    suspend fun runPdfArchiveNow(): PdfArchiveManager.RunOutcome =
        archiveBookedEntries(source = "manual", force = true)

    /** App kam aus dem Hintergrund zurück (Port des appStateChange-Listeners). */
    fun onAppResume() {
        sync.request()
        autoPdfArchiveRun("resume")
        viewModelScope.launch { refreshBackupHealth(notifyUser = true) }
    }

    /** UI sammelt Meldungen; jetzt darf ein ausstehender Backup-Hinweis erscheinen. */
    fun onUiReady() {
        viewModelScope.launch { refreshBackupHealth(notifyUser = true) }
    }

    // ─── Formular ────────────────────────────────────────────

    fun updateForm(transform: (FormUiState) -> FormUiState) {
        _state.update { it.copy(form = transform(it.form)) }
    }

    private fun defaultCode(date: String = LocalDate.now().toDateString()): Int =
        resolveDefaultWorkCode(
            entries = allEntries,
            targetDate = runCatching { LocalDate.parse(date) }.getOrDefault(LocalDate.now()),
            configuredCodes = _state.value.workCodes,
            persistedLastCode = persistedLastCode,
        )

    private fun contextualLastEntry(date: String): Entry? =
        if (_state.value.userData?.simpleMode == true) {
            allEntries.asSequence().filter { it.isOrdinaryWork() && it.date <= date }
                .maxWithOrNull(compareBy({ it.date }, { it.start.orEmpty() }, { it.end.orEmpty() }))
        } else latestEligibleWorkEntry(
            entries = allEntries,
            targetDate = runCatching { LocalDate.parse(date) }.getOrDefault(LocalDate.now()),
            configuredCodes = _state.value.workCodes,
        )

    /** Port von startNewEntry (useEntryActions). */
    fun startNewEntry() = startNewEntryFor(LocalDate.now())

    /** Neuer Eintrag für [date] — etwa zum Nachtragen eines Tages ohne Eintrag. */
    fun startNewEntryFor(date: LocalDate) {
        val formDate = date.toDateString()
        val (start, end) = getDefaultTimesForDate(allEntries, formDate)
        _state.update {
            it.copy(
                form = FormUiState(
                    entryType = "work",
                    formDate = formDate,
                    startTime = start,
                    endTime = end,
                    pauseDuration = if (it.userData?.simpleMode == true) 0 else 30,
                    project = "",
                    code = defaultCode(formDate),
                    codeIsAutomatic = true,
                ),
                view = "add",
            )
        }
        clearPendingTimerCapture()
    }

    /** Port von startEdit (useEntryActions). */
    fun startEdit(entry: Entry) {
        if (_state.value.userData?.simpleMode == true && !entry.isOrdinaryWork()) return
        val form = editForm(entry) { defaultCode(entry.date) }
        _state.update { it.copy(form = form, view = "add") }
        clearPendingTimerCapture()
    }

    /** Neues Datum im Formular → Default-Zeiten anpassen (EntryForm-Effekt). */
    fun onFormDateChanged(date: String) {
        val s = _state.value
        var form = s.form.copy(formDate = date)
        val isWorkLike = form.entryType == "work" || form.entryType == "drive"
        if (form.editingEntry == null) {
            if (!form.isLiveEntry && isWorkLike) {
                val (start, end) = getDefaultTimesForDate(allEntries, date)
                form = form.copy(startTime = start, endTime = end)
            }
            if (shouldResolveAutomaticWorkCode(form)) {
                form = form.copy(code = defaultCode(date))
            }
        }
        _state.update { it.copy(form = form) }
    }

    fun selectWorkType() {
        val form = _state.value.form
        updateForm {
            it.copy(
                entryType = "work",
                code = defaultCode(form.formDate),
                codeIsAutomatic = true,
            )
        }
    }

    fun selectWorkCode(code: Int) {
        updateForm { it.copy(code = code, codeIsAutomatic = false) }
    }

    fun applyContextualLastEntry() {
        val last = contextualLastEntry(_state.value.form.formDate) ?: return
        updateForm {
            it.copy(
                startTime = last.start ?: "06:00",
                endTime = last.end ?: "16:30",
                pauseDuration = if (last.pauseIntervals.isEmpty()) last.pause else 0,
                pauseIntervals = last.pauseIntervals,
                project = last.project ?: "",
                code = last.code ?: it.code,
                codeIsAutomatic = false,
            )
        }
    }

    fun hasContextualLastEntry(): Boolean = contextualLastEntry(_state.value.form.formDate) != null

    /** Port von handleSaveEntry — Validierung/Ableitung liegt im Core. */
    fun saveEntry() {
        val s = _state.value
        val form = s.form
        val result = prepareEntryToSave(
            form = form.asInput(),
            entries = allEntries,
            userData = s.userData,
            workCodes = s.workCodes,
            newEntryId = EntryIdGenerator.next(),
            locale = s.locale,
            config = s.calculationConfig,
        )

        when (result) {
            SaveEntryResult.RequiresProMode -> emit(UiMessage("toasts.entry.requiresProMode"))
            is SaveEntryResult.StartEqualsEnd -> emit(UiMessage("toasts.entry.startEqualsEnd"))
            is SaveEntryResult.InvalidPause -> emit(UiMessage("entryForm.invalidPause"))
            SaveEntryResult.InvalidOnCallRange -> emit(UiMessage("toasts.entry.invalidOnCallRange"))
            SaveEntryResult.OnCallOverlap -> emit(UiMessage("toasts.entry.onCallOverlap"))
            is SaveEntryResult.Overlap -> emit(UiMessage("toasts.entry.overlap"))
            is SaveEntryResult.Success -> viewModelScope.launch {
                val editing = form.editingEntry != null
                val saved: Entry
                try {
                    val row = result.entry.toRow()
                    if (!db.writeEntryIfUnchanged(form.editingEntry, row)) {
                        emit(UiMessage("entrySync.changedWhileEditing", tone = UiMessageTone.WARNING))
                        return@launch
                    }
                    // Same representation as a Room read, including empty project -> null.
                    saved = row.toDomain()
                    sync.request(afterEdit = true)
                } catch (_: Exception) {
                    emit(UiMessage(if (editing) "toasts.entry.updateFailed" else "toasts.entry.saveFailed"))
                    return@launch
                }
                // Do not wait for Room's Flow: immediate reopen must see the
                // entry just saved when resolving activity/project defaults.
                allEntries = withUpsertedEntry(allEntries, saved)
                result.lastCodeToSave?.let { code ->
                    persistedLastCode = code
                    runCatching { settings.setRaw("last_code", JsonPrimitive(code)) }
                }
                val period = saved.onCallPeriod()
                val month = s.currentMonth
                if (s.userData?.simpleMode == true ||
                    (period != null && period.clip(month.atDay(1), month.atEndOfMonth()) == null)
                ) {
                    setMonth(YearMonth.from(LocalDate.parse(saved.date)))
                } else recompute()
                runCatching { settings.delete(KEY_PENDING_TIMER_CAPTURE) }
                emit(UiMessage(if (editing) "toasts.entry.updated" else "toasts.entry.saved"))
                _state.update {
                    it.copy(
                        form = it.form.copy(
                            editingEntry = null, project = "", entryType = "work",
                            specialManualMode = false, isLiveEntry = false,
                        ),
                        view = "dashboard",
                    )
                }
            }
        }
    }

    // ─── Löschen ─────────────────────────────────────────────

    fun requestDeleteEntry(entry: Entry) {
        _state.update { it.copy(deleteTarget = entry) }
    }

    fun cancelDelete() {
        _state.update { it.copy(deleteTarget = null) }
    }

    fun confirmDelete() {
        val target = _state.value.deleteTarget ?: return
        _state.update { it.copy(deleteTarget = null) }
        viewModelScope.launch {
            try {
                // Dateien der zugehörigen Anhänge merken; die Metadaten
                // löscht deleteWithAttachments atomar mit dem Entry.
                val orphanedFiles = _state.value.attachments
                    .filter { it.entryId == target.id }
                    .map { it.storagePath }
                if (!db.writeEntryIfUnchanged(target, replacement = null)) {
                    emit(UiMessage("entrySync.changedWhileEditing", tone = UiMessageTone.WARNING))
                    return@launch
                }
                sync.request(afterEdit = true)
                orphanedFiles.forEach { deleteAttachmentFile(it) }
                refreshAttachments()
                emit(UiMessage("toasts.entry.deleted"))
            } catch (_: Exception) {
                emit(UiMessage("toasts.entry.deleteFailed"))
            }
        }
    }

    // ─── Live-Timer (Port von useLiveTimer + useTimerActions) ──

    private suspend fun restoreTimer() {
        val raw = runCatching { settings.getRaw("live_timer") }.getOrNull()
        val timer = raw?.let {
            runCatching {
                timerJson.decodeFromString(TimerUiState.serializer(), it.toString())
            }.getOrNull()
        }
        if (timer != null) {
            _state.update { it.copy(timer = timer) }
            val startInstant = timer.startTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (timer.isRunning && startInstant != null) {
                val zone = ZoneId.systemDefault()
                val start = LocalDateTime.ofInstant(startInstant, zone)
                val today = LocalDate.now()
                if (start.toLocalDate() != today) {
                    val daysMissed = autoCheckoutDays(start.toLocalDate(), today)
                    val capturedEnd = start.toLocalDate().atTime(23, 59).atZone(zone).toInstant()
                    val pauseStarted = if (timer.isPaused) {
                        timer.pauseStartTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    } else {
                        null
                    }
                    val capture = PendingTimerCapture(
                        formDate = start.toLocalDate().toDateString(),
                        startTime = "%02d:%02d".format(start.hour, start.minute),
                        endTime = "23:59",
                        pauseDuration = timerPauseMinutes(timer.accumulatedPause, pauseStarted, capturedEnd),
                        code = defaultCode(start.toLocalDate().toDateString()),
                    )
                    persistTimer(TimerUiState(), capture)
                    showCapturedTimer(capture)
                    Haptics.heavy(getApplication())
                    emit(
                        UiMessage(
                            key = "toasts.autoCheckout",
                            args = listOf("count" to daysMissed),
                            tone = UiMessageTone.WARNING,
                        )
                    )
                    return
                }
            }
        }
        if (_state.value.timer.isRunning) return
        restorePendingTimerCapture()
    }

    private suspend fun restorePendingTimerCapture() {
        val raw = runCatching { settings.getRaw(KEY_PENDING_TIMER_CAPTURE) }.getOrNull() ?: return
        val pending = runCatching {
            timerJson.decodeFromString(PendingTimerCapture.serializer(), raw.toString())
        }.getOrNull() ?: return
        showCapturedTimer(pending)
    }

    private fun showCapturedTimer(capture: PendingTimerCapture) {
        _state.update {
            it.copy(
                timer = TimerUiState(),
                form = FormUiState(
                    entryType = "work",
                    formDate = capture.formDate,
                    startTime = capture.startTime,
                    endTime = capture.endTime,
                    pauseDuration = capture.pauseDuration,
                    project = "",
                    code = capture.code,
                    codeIsAutomatic = true,
                    isLiveEntry = true,
                ),
                view = "add",
            )
        }
    }

    private fun persistTimer(timer: TimerUiState, pending: PendingTimerCapture? = null) {
        _state.update { it.copy(timer = timer) }
        viewModelScope.launch {
            runCatching {
                if (pending != null) {
                    settings.setRaw(
                        KEY_PENDING_TIMER_CAPTURE,
                        Json.parseToJsonElement(
                            timerJson.encodeToString(PendingTimerCapture.serializer(), pending),
                        ),
                    )
                }
                settings.setRaw(
                    "live_timer",
                    Json.parseToJsonElement(timerJson.encodeToString(TimerUiState.serializer(), timer)),
                )
            }
        }
    }

    private fun clearPendingTimerCapture() {
        viewModelScope.launch {
            runCatching { settings.delete(KEY_PENDING_TIMER_CAPTURE) }
        }
    }

    fun startTimer() {
        clearPendingTimerCapture()
        persistTimer(
            TimerUiState(
                isRunning = true,
                isPaused = false,
                startTime = Instant.now().toString(),
            )
        )
        emit(UiMessage("toasts.timer.started"))
    }

    fun pauseTimer() {
        val timer = _state.value.timer
        if (!timer.isRunning || timer.isPaused) return
        persistTimer(timer.copy(isPaused = true, pauseStartTime = Instant.now().toString()))
    }

    fun resumeTimer() {
        val timer = _state.value.timer
        if (!timer.isPaused || timer.pauseStartTime == null) return
        val pauseMs = Instant.now().toEpochMilli() - Instant.parse(timer.pauseStartTime).toEpochMilli()
        persistTimer(
            timer.copy(
                isPaused = false,
                pauseStartTime = null,
                accumulatedPause = timer.accumulatedPause + pauseMs,
            )
        )
    }

    /** Stop → Formular vorbefüllen und in die Eingabe wechseln. */
    fun stopTimer() {
        val timer = _state.value.timer
        val startIso = timer.startTime ?: return
        val startInstant = runCatching { Instant.parse(startIso) }.getOrNull() ?: return
        val now = Instant.now()
        val pauseStarted = if (timer.isPaused) {
            timer.pauseStartTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
        } else {
            null
        }
        val zone = ZoneId.systemDefault()
        val start = LocalDateTime.ofInstant(startInstant, zone)
        val end = LocalDateTime.ofInstant(now, zone)
        val capture = PendingTimerCapture(
            formDate = start.toLocalDate().toDateString(),
            startTime = "%02d:%02d".format(start.hour, start.minute),
            endTime = "%02d:%02d".format(end.hour, end.minute),
            pauseDuration = timerPauseMinutes(timer.accumulatedPause, pauseStarted, now),
            code = defaultCode(start.toLocalDate().toDateString()),
        )
        persistTimer(TimerUiState(), capture)
        showCapturedTimer(capture)
        emit(UiMessage("toasts.timer.captured"))
    }

    // ─── Work Codes ──────────────────────────────────────────

    /** Neuen Tätigkeitscode mit expliziter betrieblicher Nummer anlegen. */
    fun addWorkCode(number: String, name: String): WorkCodeDraftResult {
        val currentCodes = _state.value.workCodes
        val result = validateWorkCodeDraft(number, name, currentCodes)
        val code = result.code ?: return result
        _state.update { state ->
            state.copy(
                workCodes = (currentCodes + code).sortedBy { it.id },
            )
        }
        viewModelScope.launch {
            try {
                workCodesRepo.upsert(code)
                scheduleDataProtection()
            } catch (_: Exception) {
                val latest = _state.value.workCodes
                if (latest.any { it == code }) {
                    _state.update { state ->
                        state.copy(
                            workCodes = latest.filterNot { it == code },
                        )
                    }
                }
                emit(UiMessage("workCodes.errors.saveFailed"))
            }
        }
        return result
    }

    // ─── Settings-Aktionen (Port der Settings/*-Sektionen) ────

    /**
     * Profil still speichern (Entwurf beim Tippen): State + Datenbank, aber
     * ohne Neuberechnung und ohne Backup-/Archiv-Planung — die folgt erst
     * beim abschließenden [setUserData]. Schon geplante Läufe werden
     * verschoben, damit kein halbfertiger Entwurf hochgeladen wird.
     */
    fun saveUserDataQuietly(transform: (UserData) -> UserData) {
        val next = transform(_state.value.userData ?: UserData())
        _state.update { it.copy(userData = next) }
        autoBackupJob?.cancel()
        pdfArchiveRefreshJob?.cancel()
        viewModelScope.launch { settings.setUserData(next) }
    }

    /** Profilfelder ändern, ohne den Arbeitszeitverlauf umzuschreiben. */
    fun setUserData(transform: (UserData) -> UserData) {
        val current = _state.value.userData ?: UserData()
        val next = transform(current)
        _state.update { it.copy(userData = next) }
        viewModelScope.launch {
            settings.setUserData(next)
            recompute()
            scheduleDataProtection()
        }
    }

    fun setTheme(theme: String) {
        _state.update { it.copy(theme = theme) }
        viewModelScope.launch {
            settings.setTheme(theme)
            scheduleDataProtection()
        }
    }

    fun setLanguage(language: String) {
        _state.update { it.copy(language = language) }
        viewModelScope.launch {
            settings.setString(SettingsRepository.Keys.LANGUAGE, language)
            scheduleDataProtection()
        }
        emit(UiMessage("settings.language.toast"))
    }

    fun setMaterialYou(enabled: Boolean) {
        _state.update { it.copy(materialYouEnabled = enabled) }
        viewModelScope.launch { settings.setBoolean("material_you_enabled", enabled) }
        emit(UiMessage(if (enabled) "settings.toast.materialYouOn" else "settings.toast.materialYouOff"))
    }

    /**
     * Locale wechseln; optional die Berechnungsregeln auf die neuen
     * Locale-Defaults zurücksetzen (resetCalculationConfigToLocale).
     */
    fun setLocaleId(localeId: String, resetConfig: Boolean) {
        val s = _state.value
        val locale = getLocale(localeId)
        val user = s.userData
        // For a legacy implicit schedule, a new region must not rewrite earlier weekdays.
        val today = LocalDate.now().toString()
        val next = if (user != null && user.workDays == null && s.locale.defaultWorkDays != locale.defaultWorkDays &&
            user.workScheduleChanges.isEmpty() && !user.simpleMode) {
            user.withSchedule(WorkScheduleChange(today, locale.defaultWorkDays), s.locale)
        } else user
        val config = if (resetConfig) getDefaultCalculationConfig(locale, next.daysAt(today, locale))
            .keepingOvertimeAccountOf(s.calculationConfig).copy(vacationOpening = s.calculationConfig?.vacationOpening) else s.calculationConfig
        persistSchedule(next, config, locale)
    }

    fun patchCalculationConfig(transform: (CalculationConfig) -> CalculationConfig) {
        val current = _state.value.calculationConfig ?: return
        val next = transform(current)
        _state.update { it.copy(calculationConfig = next) }
        viewModelScope.launch {
            settings.setCalculationConfig(next)
            recompute()
            scheduleDataProtection()
        }
    }

    /** ZA-Konto über den Dashboard-Hinweis einschalten; ein Anfangsstand bleibt erhalten. */
    fun enableOvertimeAccount(startMonth: YearMonth) {
        patchCalculationConfig { cfg ->
            val account = cfg.overtimeAccount ?: OvertimeAccountConfig()
            cfg.copy(overtimeAccount = account.copy(enabled = true, startMonth = startMonth.toString()))
        }
        emit(UiMessage("dashboard.overtimeHint.enabled", tone = UiMessageTone.SUCCESS))
    }

    fun dismissOvertimeAccountHint() {
        _state.update { it.copy(overtimeAccountHintDismissed = true) }
        viewModelScope.launch { settings.setString(KEY_OVERTIME_ACCOUNT_HINT_DISMISSED, "1") }
    }

    fun setDashboardOldestFirst(oldestFirst: Boolean) {
        _state.update { it.copy(dashboardOldestFirst = oldestFirst) }
        viewModelScope.launch { settings.setBoolean(KEY_DASHBOARD_OLDEST_FIRST, oldestFirst) }
    }

    fun setMissingDaysHintEnabled(enabled: Boolean) {
        _state.update { it.copy(missingDaysHintEnabled = enabled) }
        viewModelScope.launch { settings.setBoolean(KEY_MISSING_DAYS_HINT_DISABLED, !enabled) }
    }

    /** Tage ohne Eintrag bis [through] ausblenden — erst ein neuer Tag zeigt den Hinweis wieder. */
    fun dismissMissingDaysHint(through: LocalDate) {
        val current = _state.value.missingDaysAcknowledgedThrough
        val next = if (current != null && current.isAfter(through)) current else through
        _state.update { it.copy(missingDaysAcknowledgedThrough = next) }
        viewModelScope.launch { settings.setString(KEY_MISSING_DAYS_ACK, next.toString()) }
    }

    /** Auszahlung für [month] buchen; 0 entfernt sie. */
    fun bookOvertimePayout(month: YearMonth, minutes: Int) {
        if (_state.value.calculationConfig?.overtimeAccount == null) return
        patchCalculationConfig { cfg ->
            cfg.overtimeAccount?.let { cfg.copy(overtimeAccount = it.withPayout(month, minutes)) } ?: cfg
        }
        emit(
            UiMessage(
                if (minutes > 0) "dashboard.payout.booked" else "dashboard.payout.removed",
                tone = UiMessageTone.SUCCESS,
            ),
        )
    }

    /** Aufzeichnungsart wechseln — Port von RecordingModeSettings.setSimpleMode. */
    fun setSimpleMode(nextSimpleMode: Boolean) {
        val s = _state.value
        val userData = s.userData ?: UserData()
        if (nextSimpleMode == userData.simpleMode) return

        // A mode change is a view/entry policy, not a migration or a model reset.
        setUserData { it.copy(simpleMode = nextSimpleMode) }
        emit(UiMessage(
            if (nextSimpleMode) "settings.recordingMode.toastSimple"
            else "settings.recordingMode.toastCalculated"
        ))
    }

    fun setExpertMode(enabled: Boolean) {
        setUserData { it.copy(expertMode = enabled) }
        emit(UiMessage(if (enabled) "settings.toast.expertOn" else "settings.toast.expertOff"))
    }

    fun saveSchedule(change: WorkScheduleChange, baseline: Boolean) {
        val s = _state.value
        val user = s.userData ?: UserData()
        val next = if (baseline) user.copy(workDays = change.days, workModelId = change.modelId, implicitWorkDaysOrigin = false)
            else user.withSchedule(change, s.locale)
        persistSchedule(next, s.calculationConfig)
    }

    /** Stored durations are never rewritten. Only flag discrepancies on affected days. */
    fun scheduleDiscrepancies(change: WorkScheduleChange, baseline: Boolean): Int {
        val s = _state.value
        val user = s.userData ?: UserData()
        val next = if (baseline) user.copy(workDays = change.days) else user.withSchedule(change, s.locale)
        return allEntries.count { entry ->
            if (entry.type !in setOf(EntryType.VACATION, EntryType.SICK, EntryType.PUBLIC_HOLIDAY, EntryType.TIME_COMP)) false
            else {
                val target = scheduledTarget(entry.date, next, s.locale, s.calculationConfig)
                target != entry.netDuration && target != scheduledTarget(entry.date, user, s.locale, s.calculationConfig)
            }
        }
    }

    private fun persistSchedule(user: UserData?, config: CalculationConfig?, newLocale: AppLocale? = null) {
        val locale = newLocale ?: _state.value.locale
        val current = config?.copy(weeklyTargetMinutes = user.daysAt(LocalDate.now().toString(), locale).sum())
        _state.update { it.copy(userData = user, calculationConfig = current, locale = locale) }
        viewModelScope.launch {
            settings.setRawBatch(buildMap {
                user?.let { put(SettingsRepository.Keys.USER, it.toJson()) }
                newLocale?.let { put(SettingsRepository.Keys.LOCALE, JsonPrimitive(it.id)) }
                current?.let { put(SettingsRepository.Keys.CALCULATION_CONFIG, it.toJson()) }
            })
            recompute()
            scheduleDataProtection()
        }
    }

    // ─── Work Codes ──────────────────────────────────────────

    private fun refreshWorkCodes() {
        viewModelScope.launch {
            val codes = workCodesRepo.getAll()
            _state.update { it.copy(workCodes = codes) }
        }
    }

    fun updateWorkCode(id: Int, name: String): WorkCodeDraftResult {
        val currentCodes = _state.value.workCodes
        val result = validateWorkCodeDraft(
            number = id.toString(),
            name = name,
            existingCodes = currentCodes,
            editingId = id,
        )
        val code = result.code ?: return result
        val previousCode = currentCodes.firstOrNull { it.id == id }
        _state.update { state ->
            state.copy(
                workCodes = currentCodes.map { if (it.id == id) code else it }.sortedBy { it.id },
            )
        }
        viewModelScope.launch {
            try {
                workCodesRepo.upsert(code)
                scheduleDataProtection()
            } catch (_: Exception) {
                val latest = _state.value.workCodes
                if (previousCode != null && latest.any { it == code }) {
                    _state.update { state ->
                        state.copy(
                            workCodes = latest.map { if (it == code) previousCode else it }.sortedBy { it.id },
                        )
                    }
                }
                emit(UiMessage("workCodes.errors.saveFailed"))
            }
        }
        return result
    }

    fun deleteWorkCode(id: Int) {
        viewModelScope.launch {
            workCodesRepo.delete(id)
            refreshWorkCodes()
            scheduleDataProtection()
        }
    }

    fun loadWorkCodePreset(presetId: String): Boolean {
        val preset = WORK_CODE_PRESETS.firstOrNull { it.id == presetId }
            ?: return false
        viewModelScope.launch {
            workCodesRepo.replaceAll(preset.codes)
            refreshWorkCodes()
            scheduleDataProtection()
        }
        return true
    }

    fun clearAllWorkCodes() {
        viewModelScope.launch {
            workCodesRepo.replaceAll(emptyList())
            refreshWorkCodes()
            scheduleDataProtection()
        }
    }

    // ─── Neuberechnung & Danger Zone ─────────────────────────

    fun recalculateAllEntries() {
        val s = _state.value
        viewModelScope.launch {
            try {
                val result = db.withTransaction { entriesRepo.recalculateAll(s.userData, s.locale, s.calculationConfig) }
                if (result.fixed > 0) sync.request(afterEdit = true)
                emit(
                    if (result.fixed > 0) UiMessage(
                        "settings.calc.toast.recalcFixed",
                        listOf("fixed" to result.fixed, "total" to result.total),
                    ) else UiMessage(
                        "settings.calc.toast.recalcAllCorrect",
                        listOf("total" to result.total),
                    )
                )
            } catch (_: Exception) {
                emit(UiMessage("settings.calc.toast.recalcError"))
            }
        }
    }

    /** Alles löschen: Einträge + Attachments + Profil-Reset (deleteAllMessage). */
    fun deleteAllData() {
        viewModelScope.launch {
            try {
                // Sicherheits-Backup vor dem Löschen in den App-Cache
                // (Port des pre_delete_backup der Web-App — best-effort)
                runCatching {
                    val file = java.io.File(
                        getApplication<Application>().cacheDir,
                        "estundnzettl_pre_delete_backup.json",
                    )
                    file.writeText(createBackupFileContent(), Charsets.UTF_8)
                }

                sync.replaceLocalData(eraseCopy = true) { entriesRepo.deleteAll() }
                runCatching { attachmentsDir().deleteRecursively() }
                val resetUser = UserData()
                settings.delete(SettingsRepository.Keys.USER)
                settings.delete(SetupProgress.KEY)
                runCatching { db.settingsDao().delete("last_code") }
                refreshAttachments()
                reloadAfterImport()

                // Zurück in den Einrichtungs-Assistenten (wie die Web-App,
                // deren Router bei leerem Profilnamen den Wizard zeigt)
                _state.update {
                    it.copy(
                        userData = resetUser,
                        view = "dashboard",
                        onboarding = OnboardingUiState(active = true),
                    )
                }
                emit(UiMessage("toasts.appReset"))
            } catch (_: Exception) {
                emit(UiMessage("toasts.entry.deleteAllFailed"))
            }
        }
    }

    // ─── Backup Export / Import ──────────────────────────────

    private val backupRepo by lazy { BackupRepository(db, settings, getApplication<Application>().filesDir, pdfDelivery) }

    /** Datei-Inhalt für den manuellen Export (checksummter v7-Payload). */
    suspend fun createBackupFileContent(): String =
        backupRepo.toFileContent(backupRepo.createBackupPayload())

    /** Import: analysieren; mit Settings → Konflikt-Dialog, sonst direkt anwenden. */
    fun importBackupText(text: String) {
        val analysis = backupRepo.analyze(text)
        if (!analysis.valid) {
            emit(UiMessage("settings.toast.invalidBackup"))
            return
        }
        if (analysis.integrity == BackupIntegrity.MISMATCH) {
            emit(UiMessage("settings.toast.integrityMismatch"))
        }
        viewModelScope.launch {
            if (analysis.hasRestorableSettings || analysis.demoCount > 0 || db.demoReviewDao().available()) {
                _state.update { it.copy(pendingImport = analysis) }
            } else {
                val result = sync.restoreBackup(hasEntries = analysis.entries.isNotEmpty()) { backupRepo.apply(analysis, "ALL") }
                if (result != null) {
                    reloadAfterImport()
                    emit(result.messageOr(UiMessage(
                        "settings.toast.entriesImported",
                        listOf("count" to analysis.entryCount),
                    )))
                } else {
                    emit(UiMessage("settings.toast.restoreError"))
                }
            }
        }
    }

    fun confirmImport(mode: String) {
        val pending = _state.value.pendingImport ?: return
        _state.update { it.copy(pendingImport = null) }
        viewModelScope.launch {
            val result = sync.restoreBackup(hasEntries = pending.entries.isNotEmpty()) { backupRepo.apply(pending, mode) }
            if (result != null) {
                reloadAfterImport()
                emit(result.messageOr(UiMessage("settings.toast.restoreSuccess")))
            } else {
                emit(UiMessage("settings.toast.restoreError"))
            }
        }
    }

    fun cancelImport() {
        _state.update { it.copy(pendingImport = null) }
    }

    private suspend fun reloadAfterImport() {
        // Große Schreiboperation (Restore/Import/Reset) sofort in
        // die Hauptdatei checkpointen — nicht nur im WAL lassen
        db.checkpoint()
        loadSettings()
        allEntries = entriesRepo.getAll()
        recompute()
        refreshAttachments()
    }

    // ─── Anhänge (Port von useAttachments.ts) ────────────────

    companion object {
        /**
         * Obergrenze für die Restore-Auswahl. Jeder Kandidat wird geladen
         * und geparst — der App-Ordner enthält normalerweise ein bis zwei
         * Dateien, die Grenze schützt nur vor Ausreißern.
         */
        private const val MAX_RESTORE_CANDIDATES = 10
        private const val KEY_NATIVE_WELCOME_SEEN = "estundnzettl_native_welcome_seen_v1"
        private const val KEY_OVERTIME_ACCOUNT_HINT_DISMISSED = "estundnzettl_overtime_account_hint_dismissed_v1"
        private const val KEY_DASHBOARD_OLDEST_FIRST = "dashboard_oldest_first"
        /** Negativ benannt, damit der Hinweis ohne gespeicherten Wert an ist. */
        private const val KEY_MISSING_DAYS_HINT_DISABLED = "estundnzettl_missing_days_hint_disabled_v1"
        private const val KEY_MISSING_DAYS_ACK = "estundnzettl_missing_days_ack_v1"
        private const val KEY_CHANGELOG_VERSION_CODE = "last_seen_changelog_version_code"
        private const val KEY_CHANGELOG_VERSION_NAME = "last_seen_changelog_version_name"
        private const val KEY_REVIEW_FIRST_ELIGIBLE = "estundnzettl_review_first_eligible_v2"
        private const val KEY_REVIEW_REPORT_EXPORTED = "estundnzettl_review_report_exported_v2"
        private const val KEY_REVIEW_LAST_REQUESTED = "estundnzettl_review_last_requested_v2"
        private const val KEY_REVIEW_REQUEST_COUNT = "estundnzettl_review_request_count_v2"
        private const val LEGACY_SUPPORT_FIRST_ELIGIBLE = "estundnzettl_support_prompt_first_eligible_v1"
        private const val ATTACHMENTS_DIR = "attachments"
        private const val KEY_PENDING_TIMER_CAPTURE = "pending_timer_capture"
        private val ALLOWED_ATTACHMENT_TYPES = setOf(
            "application/pdf", "image/jpeg", "image/png", "image/webp",
        )
        private const val TOUR_SEEN_KEY = "estundnzettl_tour_seen"
    }

    private fun attachmentsDir(): java.io.File =
        java.io.File(getApplication<Application>().filesDir, ATTACHMENTS_DIR).apply { mkdirs() }

    private suspend fun refreshAttachments() {
        runCatching {
            val all = attachmentsRepo.getAll()
                .sortedByDescending { it.createdAt }
            val labels = attachmentsRepo.getLabelSuggestions()
            _state.update { it.copy(attachments = all, labelSuggestions = labels) }
        }
    }

    fun openAttachments(entry: Entry) {
        _state.update { it.copy(attachmentEntry = entry) }
    }

    fun closeAttachments() {
        _state.update { it.copy(attachmentEntry = null) }
    }

    /**
     * Anhang anlegen: Datei aus der SAF-Uri in den App-Speicher kopieren,
     * Metadaten in SQLite, Label in die MRU-Liste. Fotos werden dabei
     * verkleinert und als JPEG gespeichert ([AttachmentCompressor]), PDFs
     * sind auf [MAX_PDF_BYTES] begrenzt. Wirft bei Fehlern mit anzeigbarer
     * Meldung.
     */
    suspend fun addAttachment(entryId: EntryId, uri: android.net.Uri, label: String) {
        val context = getApplication<Application>()
        val trimmedLabel = label.trim()
        if (trimmedLabel.isEmpty()) {
            throw AttachmentValidationException("attachments.toast.labelRequired")
        }

        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        if (mimeType !in ALLOWED_ATTACHMENT_TYPES) {
            throw AttachmentValidationException("attachments.toast.invalidType")
        }

        var displayName = "dokument"
        var size = -1L
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (nameIdx >= 0) cursor.getString(nameIdx)?.let { displayName = it }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }

        val isImage = mimeType.startsWith("image/")
        val maxInput = if (isImage) MAX_IMAGE_INPUT_BYTES else MAX_PDF_BYTES
        if (size > maxInput) {
            throw AttachmentValidationException(
                if (isImage) "attachments.toast.imageTooLarge" else "attachments.toast.fileTooLarge",
            )
        }
        val original = withContext(Dispatchers.IO) {
            resolver.openInputStream(uri)?.use { it.readBytes() }
        } ?: throw AttachmentValidationException("attachments.toast.readError")
        if (original.size > maxInput) {
            throw AttachmentValidationException(
                if (isImage) "attachments.toast.imageTooLarge" else "attachments.toast.fileTooLarge",
            )
        }
        val bytes = if (isImage) {
            withContext(Dispatchers.Default) { AttachmentCompressor.compressImage(original) }
                ?: throw AttachmentValidationException("attachments.toast.readError")
        } else {
            original
        }
        size = bytes.size.toLong()
        val storedMimeType = if (isImage) "image/jpeg" else mimeType
        val storedName = if (isImage) compressedImageFileName(displayName) else displayName

        val id = "att_${System.currentTimeMillis()}_${(1..6).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")}"
        val extension = storedName.substringAfterLast('.', "bin").lowercase()
        val fileName = storedName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "dokument" }
        val storagePath = "$ATTACHMENTS_DIR/$id.$extension"

        val file = java.io.File(attachmentsDir(), "$id.$extension")
        file.writeBytes(bytes)

        val attachment = Attachment(
            id = id,
            entryId = entryId,
            label = trimmedLabel,
            fileName = fileName,
            mimeType = storedMimeType,
            storagePath = storagePath,
            fileSize = size,
            createdAt = java.time.Instant.now().toString(),
        )

        try {
            attachmentsRepo.upsert(attachment)
        } catch (_: Exception) {
            runCatching { file.delete() }
            throw AttachmentValidationException("attachments.toast.addError")
        }
        attachmentsRepo.pushLabelSuggestion(trimmedLabel)
        refreshAttachments()
        scheduleDataProtection()
    }

    suspend fun removeAttachment(attachmentId: String) {
        val removed = _state.value.attachments.firstOrNull { it.id == attachmentId } ?: return
        attachmentsRepo.delete(attachmentId)
        deleteAttachmentFile(removed.storagePath)
        refreshAttachments()
        scheduleDataProtection()
    }

    /** Datei-Inhalt eines Anhangs (für Teilen/Report-Bundle). */
    fun attachmentFile(attachment: Attachment): java.io.File =
        resolveAttachmentFile(attachment.storagePath) ?: java.io.File(attachmentsDir(), ".invalid")

    private fun deleteAttachmentFile(storagePath: String) {
        runCatching { resolveAttachmentFile(storagePath)?.delete() }
    }

    /** Imported backup paths stay inside the attachments directory. */
    private fun resolveAttachmentFile(storagePath: String): java.io.File? {
        if (storagePath.isBlank()) return null
        val root = attachmentsDir().canonicalFile
        val file = java.io.File(getApplication<Application>().filesDir, storagePath).canonicalFile
        val rootPath = root.path + java.io.File.separator
        return file.takeIf { it.path == root.path || it.path.startsWith(rootPath) }
    }

    // The guest session has no repository, file handle, credentials or background work.
    // Keep the entire real screen (including onboarding) intact underneath it.
    fun openDemo() {
        if (_state.value.demo != null) return
        val session = DemoSession()
        _state.update { it.copy(demo = session) }
    }

    fun leaveDemo() { _state.update { it.copy(demo = null) } }

    // ─── App-Tour (Port von useAppState-Tour-Handling) ───────

    fun closeTour() {
        _state.update { it.copy(showTour = false) }
        viewModelScope.launch { settings.setString(TOUR_SEEN_KEY, "1") }
    }

    // ─── Google Play In-App Review ───────────────────────────

    private suspend fun maybeRequestInAppReview() {
        val hasProfile = !_state.value.userData?.name.isNullOrBlank()
        if (!hasProfile || allEntries.size < ReviewPromptPolicy.MIN_ENTRY_COUNT) return

        val now = System.currentTimeMillis()
        val firstEligibleAt = settings.getString(KEY_REVIEW_FIRST_ELIGIBLE)?.toLongOrNull()
            ?: settings.getString(LEGACY_SUPPORT_FIRST_ELIGIBLE)?.toLongOrNull()
        if (firstEligibleAt == null) {
            settings.setString(KEY_REVIEW_FIRST_ELIGIBLE, now.toString())
            return
        }

        val snapshot = ReviewPromptSnapshot(
            hasProfile = hasProfile,
            entryCount = allEntries.size,
            reportExportedAt = settings.getString(KEY_REVIEW_REPORT_EXPORTED)?.toLongOrNull(),
            firstEligibleAt = firstEligibleAt,
            lastRequestedAt = settings.getString(KEY_REVIEW_LAST_REQUESTED)?.toLongOrNull(),
            requestCount = settings.getString(KEY_REVIEW_REQUEST_COUNT)?.toIntOrNull() ?: 0,
        )
        if (ReviewPromptPolicy.shouldRequest(now, snapshot) && !_state.value.onboarding.active) {
            _state.update { it.copy(requestInAppReview = true) }
        }
    }

    fun onReportExported() {
        viewModelScope.launch {
            if (settings.getString(KEY_REVIEW_REPORT_EXPORTED).isNullOrBlank()) {
                settings.setString(KEY_REVIEW_REPORT_EXPORTED, System.currentTimeMillis().toString())
            }
        }
    }

    fun markInAppReviewRequested() {
        _state.update { it.copy(requestInAppReview = false) }
        viewModelScope.launch {
            val count = settings.getString(KEY_REVIEW_REQUEST_COUNT)?.toIntOrNull() ?: 0
            settings.setString(KEY_REVIEW_REQUEST_COUNT, (count + 1).toString())
            settings.setString(KEY_REVIEW_LAST_REQUESTED, System.currentTimeMillis().toString())
        }
    }

    // ─── Nextcloud (Port von useNextcloudBackup) ─────────────

    private val localBackupFolder by lazy {
        LocalBackupFolder(getApplication(), settings)
    }

    /** Gemeinsam mit [com.estundnzettl.app.data.CloudBackupWorker]. */
    private val autoBackup get() = getApplication<EStundnzettlApp>().autoBackup
    val backupRunning get() = autoBackup.running
    val backupQueued get() = autoBackup.queued
    val archiveRunning get() = pdfArchive.running

    private val localPdfFolder by lazy { LocalBackupFolder(getApplication(), settings, archive = true) }

    suspend fun adoptLocalPdfFolder(uri: android.net.Uri): Boolean {
        if (!localPdfFolder.persist(uri)) return false
        settings.setBoolean(PdfArchiveManager.KEY_LOCAL, true)
        onPdfArchiveTargetsChanged()
        return true
    }

    suspend fun reuseFolder(forPdf: Boolean): Boolean {
        val other = if (forPdf) localBackupFolder else localPdfFolder
        if (!other.hasPersistedTree()) return false
        val uri = other.treeUri()?.let(android.net.Uri::parse) ?: return false
        return if (forPdf) adoptLocalPdfFolder(uri) else adoptLocalBackupFolder(uri)
    }

    suspend fun setEasyAutomaticBackup(enabled: Boolean) {
        settings.setBoolean(AutoBackupManager.KEY_EASY_AUTO, enabled)
        if (enabled) scheduleDataProtection()
    }

    suspend fun chosenFolderLabel(forPdf: Boolean, t: I18n): String? =
        (if (forPdf) localPdfFolder else localBackupFolder).displayLabel(
            t.t("folderDisplay.internal"), t.t("folderDisplay.documents"), t.t("folderDisplay.selected"),
        )

    suspend fun hasLocalBackupFolder(): Boolean = localBackupFolder.hasPersistedTree()

    /** Stores the folder from the system picker and turns local backup on. */
    suspend fun adoptLocalBackupFolder(uri: android.net.Uri): Boolean {
        if (!localBackupFolder.persist(uri)) return false
        settings.setBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED, true)
        scheduleDataProtection()
        return true
    }

    suspend fun clearLocalBackupFolder() {
        localBackupFolder.clear()
        settings.setBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED, false)
    }

    /** Reads a backup from a folder the user just picked. Does not keep the grant. */
    fun restoreLocalBackupTree(uri: android.net.Uri) {
        viewModelScope.launch {
            updateOnboarding { it.copy(restoreLoading = true) }
            try {
                val text = localBackupFolder.readBackup(uri)
                if (text.isNullOrBlank()) {
                    emit(UiMessage("onboarding.toast.backupNotFound"))
                } else {
                    applyRestoreContent(
                        text,
                        invalidKey = "onboarding.toast.backupInvalidShort",
                        loadedKey = "onboarding.toast.backupLoaded",
                    )
                }
            } catch (_: Exception) {
                emit(UiMessage("onboarding.toast.folderAccessError"))
            } finally {
                updateOnboarding { it.copy(restoreLoading = false) }
            }
        }
    }

    /** Willkommens-Popup nach der Capacitor-Migration bestätigt. */
    fun dismissNativeWelcome() {
        _state.update { it.copy(showNativeWelcome = false) }
        viewModelScope.launch { settings.setString(KEY_NATIVE_WELCOME_SEEN, "1") }
    }

    /** Automatisches Änderungsprotokoll bestätigt; manuell bleibt es in den Einstellungen erreichbar. */
    fun dismissWhatsNew() {
        _state.update { it.copy(showWhatsNew = false) }
        viewModelScope.launch { markCurrentChangelogSeen() }
    }

    private suspend fun prepareWhatsNew() {
        val currentCode = BuildConfig.VERSION_CODE
        val currentName = BuildConfig.VERSION_NAME
        val lastSeenCode = settings.getString(KEY_CHANGELOG_VERSION_CODE)?.toIntOrNull()
        val hasEntry = runCatching {
            val raw = getApplication<Application>().assets
                .open("changelog/changelog.de.json")
                .bufferedReader().use { it.readText() }
            Json.parseToJsonElement(raw).jsonArray.any { item ->
                item.jsonObject["version"]?.jsonPrimitive?.content == currentName
            }
        }.getOrDefault(false)

        when (
            decideWhatsNew(
                lastSeenVersionCode = lastSeenCode,
                currentVersionCode = currentCode,
                hasExistingProfile = !_state.value.userData?.name.isNullOrBlank(),
                hasCurrentChangelog = hasEntry,
            )
        ) {
            WhatsNewDecision.SHOW -> _state.update {
                it.copy(
                    showWhatsNew = true,
                    whatsNewVersion = currentName,
                )
            }
            WhatsNewDecision.MARK_CURRENT -> markCurrentChangelogSeen()
            WhatsNewDecision.NONE -> Unit
        }
    }

    private suspend fun markCurrentChangelogSeen() {
        settings.setString(KEY_CHANGELOG_VERSION_CODE, BuildConfig.VERSION_CODE.toString())
        settings.setString(KEY_CHANGELOG_VERSION_NAME, BuildConfig.VERSION_NAME)
    }

    /** Update-Banner für genau diese Version wegklicken. */
    fun dismissUpdateBanner() {
        val tag = _state.value.updateAvailable?.tag ?: return
        _state.update { it.copy(updateAvailable = null) }
        viewModelScope.launch {
            settings.setString(UpdateCheck.KEY_DISMISSED, tag)
        }
    }

    private var autoBackupJob: kotlinx.coroutines.Job? = null
    private var pdfArchiveRefreshJob: kotlinx.coroutines.Job? = null
    private var nextcloudPollJob: kotlinx.coroutines.Job? = null

    private suspend fun refreshNextcloudState(connecting: Boolean = _state.value.nextcloud.connecting) {
        val creds = runCatching { nextcloudManager.getCredentials() }.getOrNull()
        val enabled = settings.getBoolean(SettingsRepository.Keys.NEXTCLOUD_ENABLED)
        val needsHttps = creds != null && runCatching { com.estundnzettl.app.data.nextcloudHttps(creds.url) }.isFailure
        _state.update {
            it.copy(
                nextcloud = NextcloudUiState(
                    needsHttps = needsHttps,
                    connected = creds != null && enabled && !needsHttps,
                    user = creds?.user ?: "",
                    connecting = connecting,
                ),
            )
        }
    }

    /** Startet Login Flow v2; liefert die Browser-URL. Wirft bei Fehlern. */
    suspend fun nextcloudInitiate(serverUrl: String, syncOnly: Boolean = false): String {
        val flow = NextcloudClient.initiateLoginFlow(serverUrl)
        _state.update { it.copy(nextcloud = it.nextcloud.copy(connecting = true)) }
        startNextcloudPolling(flow.pollEndpoint, flow.token, syncOnly)
        return flow.loginUrl
    }

    /** Poll-Loop (3 s, max. 100 Versuche) — Port von startPolling. */
    private fun startNextcloudPolling(pollEndpoint: String, token: String, syncOnly: Boolean) {
        nextcloudPollJob?.cancel()
        nextcloudPollJob = viewModelScope.launch {
            repeat(100) {
                kotlinx.coroutines.delay(3000)
                try {
                    when (val result = NextcloudClient.pollLoginResult(pollEndpoint, token)) {
                        is NextcloudClient.PollResult.Pending -> {}
                        is NextcloudClient.PollResult.Complete -> {
                            if (!nextcloudManager.persistLogin(result.server, result.loginName, result.appPassword, enableBackup = !syncOnly)) {
                                refreshNextcloudState(connecting = false)
                                emit(UiMessage("settings.backup.toast.nextcloudLoginFailed"))
                                return@launch
                            }
                            if (syncOnly) {
                                refreshNextcloudState(connecting = false)
                                return@launch // No backup folder, upload, or automatic opt-in.
                            }
                            runCatching {
                                NextcloudClient.testConnection(result.server, result.loginName, result.appPassword)
                                NextcloudClient.ensureFolderPath(result.server, result.loginName, result.appPassword,
                                        listOf(NextcloudClient.BACKUP_FOLDER))
                            }
                            refreshNextcloudState(connecting = false)
                            scheduleDataProtection()
                            emit(UiMessage("settings.backup.toast.ncConnectedAs", listOf("loginName" to result.loginName)))
                            return@launch
                        }
                    }
                } catch (e: Exception) {
                    refreshNextcloudState(connecting = false)
                    emit(UiMessage("settings.backup.toast.nextcloudLoginFailed"))
                    return@launch
                }
            }
            refreshNextcloudState(connecting = false)
            emit(UiMessage("settings.backup.toast.pollingTimeout"))
        }
    }

    fun cancelNextcloudConnect() {
        nextcloudPollJob?.cancel()
        viewModelScope.launch { refreshNextcloudState(connecting = false) }
    }

    fun disconnectNextcloud() {
        nextcloudPollJob?.cancel()
        viewModelScope.launch {
            nextcloudManager.disconnect()
            refreshNextcloudState(connecting = false)
            emit(UiMessage("settings.backup.toast.ncDisconnected"))
        }
    }

    fun testNextcloud() {
        viewModelScope.launch {
            val creds = nextcloudManager.getCredentials()
            if (creds == null) {
                emit(UiMessage("settings.backup.toast.ncConnectFirst"))
                return@launch
            }
            val result = NextcloudClient.testConnection(creds.url, creds.user, creds.appPassword)
            if (result.isSuccess) {
                emit(UiMessage("settings.backup.toast.ncTestOk"))
            } else {
                emit(UiMessage("settings.backup.toast.ncTestFailed"))
            }
        }
    }

    // ─── Auto-Backup (Port von useAutoBackup) ────────────────

    /** Debounced Auto-Save 2 s nach Datenänderung. */
    private fun scheduleAutoBackup() {
        autoBackupJob?.cancel()
        autoBackupJob = viewModelScope.launch {
            kotlinx.coroutines.delay(2000)
            val outcome = autoBackup.performBackup(AutoBackupManager.Source.AUTO)
            refreshBackupStateAfter(outcome, notifyUser = true)
        }
    }

    /**
     * App ging in den Hintergrund → lokal sofort sichern, die Cloud über
     * WorkManager (ins Netz darf die App ab jetzt nicht mehr).
     */
    fun onAppBackground() {
        // Ein noch wartendes Auto-Backup liefe jetzt ohne Netz — den Stand
        // übernimmt backupOnLeave bzw. der Worker.
        autoBackupJob?.cancel()
        viewModelScope.launch {
            // WAL in die Hauptdatei schreiben, bevor das System den
            // Prozess killen darf (schützt vor Datenverlust bei Updates)
            runCatching { pdfDelivery.snapshot() }
            db.checkpoint()
            val outcome = autoBackup.backupOnLeave()
            refreshBackupStateAfter(outcome, notifyUser = false)
        }
    }

    /** "Jetzt sichern" aus den Einstellungen. */
    suspend fun manualBackup(): AutoBackupManager.Outcome {
        val outcome = autoBackup.performBackup(AutoBackupManager.Source.MANUAL)
        refreshBackupStateAfter(outcome, notifyUser = false)
        return outcome
    }

    private suspend fun refreshBackupStateAfter(
        outcome: AutoBackupManager.Outcome,
        notifyUser: Boolean,
    ) {
        if (
            AutoBackupManager.Target.GOOGLE_DRIVE in outcome.failedTargets ||
            AutoBackupManager.Target.GOOGLE_DRIVE in outcome.succeededTargets
        ) {
            refreshGoogleState()
        }
        refreshBackupHealth(
            notifyUser = notifyUser &&
                AutoBackupManager.Target.GOOGLE_DRIVE in outcome.failedTargets,
        )
    }

    /** Toggle für das tägliche lokale Backup. */
    fun setLocalBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setBoolean(SettingsRepository.Keys.LOCAL_BACKUP_ENABLED, enabled)
            if (enabled) scheduleDataProtection()
        }
    }

    /** Ein neu aktiviertes PDF-Ziel braucht sofort eine eigene aktuelle Datei. */
    fun onPdfArchiveTargetsChanged() {
        viewModelScope.launch {
            if (allEntries.isEmpty()) return@launch
            archiveBookedEntries(source = "target-change", force = true, rewrite = true)
        }
    }

    // ─── Google Drive (Port des GoogleDriveBackupPlugin-Flows) ──

    /** Consent-PendingIntents, die die Activity per IntentSender startet. */
    private val _googleAuthIntents =
        MutableSharedFlow<android.app.PendingIntent>(extraBufferCapacity = 2)
    val googleAuthIntents: SharedFlow<android.app.PendingIntent> = _googleAuthIntents.asSharedFlow()

    private var pendingGoogleScope: String? = null
    private var pendingSyncOnly = false

    /** true → der nächste Consent-Callback gehört zum Onboarding-Restore. */
    private var pendingGoogleRestore = false

    /**
     * The web build stored Google account labels outside SQLite. Re-check both
     * enabled scopes silently after migration so a valid existing grant is
     * repaired without asking the user to connect again. A required consent
     * flow is persisted as an explicit reconnect state instead of pretending
     * the backup is still connected.
     */
    private suspend fun reconcileMigratedGoogleAuthorization() {
        val playServicesAvailable = runCatching {
            com.google.android.gms.common.GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(getApplication()) == 0
        }.getOrDefault(false)
        if (!playServicesAvailable) return

        suspend fun reconcileScope(enabled: Boolean, scope: String, emailKey: String, reconnectKey: String) {
            if (!enabled) {
                settings.setBoolean(reconnectKey, false)
                return
            }
            try {
                val token = googleDrive.authorize(scope)
                val storedLabel = settings.getString(emailKey).orEmpty()
                val label = googleDrive.fetchAccountEmail(token).ifEmpty {
                    storedLabel.ifEmpty { "Google" }
                }
                settings.setRawBatch(
                    mapOf(
                        emailKey to JsonPrimitive(label),
                        reconnectKey to JsonPrimitive(false),
                    )
                )
            } catch (_: GoogleDriveManager.AuthRequiredException) {
                settings.setBoolean(reconnectKey, true)
            } catch (exception: Exception) {
                // A transient network/Play-services error must not erase a
                // previously valid account label or block app startup.
                Log.w(GOOGLE_DRIVE_TAG, "Silent migrated Google state check failed", exception)
            }
        }

        reconcileScope(
            enabled = settings.getBoolean(SettingsRepository.Keys.CLOUD_SYNC_ENABLED),
            scope = GoogleDriveManager.SCOPE_APPDATA,
            emailKey = GoogleDriveManager.KEY_ACCOUNT_EMAIL,
            reconnectKey = GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED,
        )
        reconcileScope(
            enabled = settings.getBoolean(PdfArchiveManager.KEY_GDRIVE),
            scope = GoogleDriveManager.SCOPE_FILE,
            emailKey = GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL,
            reconnectKey = GoogleDriveManager.KEY_PDF_RECONNECT_REQUIRED,
        )
    }

    private suspend fun refreshGoogleState() {
        val syncEmail = settings.syncDriveLabel().orEmpty()
        val backupEmail = settings.getString(GoogleDriveManager.KEY_ACCOUNT_EMAIL) ?: ""
        val pdfEmail = settings.getString(GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL) ?: ""
        val backupReconnect = settings.getBoolean(
            GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED,
        )
        val pdfReconnect = settings.getBoolean(
            GoogleDriveManager.KEY_PDF_RECONNECT_REQUIRED,
        )
        val playServices = runCatching {
            googlePlayServicesStatus(
                com.google.android.gms.common.GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(getApplication()),
            )
        }.getOrDefault(GooglePlayServicesStatus.UNAVAILABLE)
        _state.update {
            it.copy(
                googleDrive = GoogleDriveUiState(
                    syncAccountEmail = syncEmail,
                    backupConnected = backupEmail.isNotEmpty() && !backupReconnect,
                    backupEmail = backupEmail,
                    backupReconnectRequired = backupReconnect,
                    pdfConnected = pdfEmail.isNotEmpty() && !pdfReconnect,
                    pdfEmail = pdfEmail,
                    pdfReconnectRequired = pdfReconnect,
                    playServices = playServices,
                ),
            )
        }
    }

    private suspend fun refreshBackupHealth(notifyUser: Boolean = false) {
        val failureCount = settings
            .getString(AutoBackupManager.KEY_CLOUD_FAIL_COUNT)
            ?.toIntOrNull()
            ?: 0
        val lastError = settings
            .getString(AutoBackupManager.KEY_CLOUD_LAST_ERROR)
            .orEmpty()
        val lastErrorKind = GoogleDriveErrorKind.fromName(
            settings.getString(AutoBackupManager.KEY_CLOUD_LAST_ERROR_KIND),
        )
        val lastSuccess = settings
            .getString(AutoBackupManager.KEY_CLOUD_LAST_SUCCESS)
            .orEmpty()
        val warningShown = settings
            .getBoolean(AutoBackupManager.KEY_CLOUD_WARNING_SHOWN)
        val reconnectRequired = settings.getBoolean(
            GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED,
        )

        _state.update {
            it.copy(
                backupHealth = BackupHealthUiState(
                    googleDriveFailureCount = failureCount,
                    googleDriveLastError = lastError,
                    googleDriveLastErrorKind = lastErrorKind,
                    googleDriveLastSuccess = lastSuccess,
                ),
            )
        }

        if (
            notifyUser && shouldShowGoogleDriveBackupWarning(
                failureCount = failureCount,
                reconnectRequired = reconnectRequired,
                alreadyShown = warningShown,
            )
        ) {
            settings.setBoolean(
                AutoBackupManager.KEY_CLOUD_WARNING_SHOWN,
                true,
            )
            emit(
                UiMessage(
                    key = if (reconnectRequired) {
                        "settings.backup.toast.gdriveReconnectNeeded"
                    } else {
                        "toasts.autoBackup.driveNeedsAttention"
                    },
                    tone = UiMessageTone.WARNING,
                    duration = UiMessageDuration.LONG,
                )
            )
        }
    }

    /** Bündelt alle Änderungen, die Backup oder Monats-PDF beeinflussen. */
    private fun scheduleDataProtection() {
        scheduleAutoBackup()
        pdfArchiveRefreshJob?.cancel()
        pdfArchiveRefreshJob = viewModelScope.launch {
            kotlinx.coroutines.delay(2500)
            if (!_state.value.loading) {
                // force umgeht nur die Einmal-pro-Tag-Sperre; der Monats-Hash
                // verhindert weiterhin unnötige PDF-Neuschreibvorgänge.
                archiveBookedEntries(source = "data-change", force = true)
            }
        }
    }

    /** Beim Öffnen der Backup-Karte erneut prüfen, falls Dienste aktiviert/aktualisiert wurden. */
    fun refreshGooglePlayServices() {
        viewModelScope.launch {
            refreshGoogleState()
            refreshBackupHealth()
        }
    }

    /** Prüft Autorisierung und Schreibzugriff mit einem echten aktuellen Drive-Backup. */
    suspend fun testGoogleDriveBackup(): Boolean {
        if (_state.value.googleDrive.playServices != GooglePlayServicesStatus.AVAILABLE) {
            emit(UiMessage("settings.backup.toast.gdriveUnavailable"))
            return false
        }

        return try {
            val sections = backupRepo.collectSections()
            if (sections.entries.isEmpty()) {
                emit(UiMessage("toasts.autoBackup.noData", tone = UiMessageTone.WARNING))
                return false
            }
            val token = googleDrive.authorize(GoogleDriveManager.SCOPE_APPDATA)
            val payload = backupRepo.createBackupPayload(note = "eStundnzettl Drive-Check", sections = sections)
            val content = backupRepo.toFileContent(payload)
            googleDrive.uploadOrUpdateBackup(
                token,
                NextcloudClient.BACKUP_FILENAME,
                content,
            )
            val completedAt = Instant.now().toString()
            settings.setString(AutoBackupManager.KEY_CLOUD_LAST_SUCCESS, completedAt)
            settings.setString(AutoBackupManager.KEY_LAST_BACKUP, completedAt)
            autoBackup.clearGoogleDriveErrorState()
            refreshGoogleState()
            refreshBackupHealth()
            emit(
                UiMessage(
                    key = "settings.backup.toast.gdriveTestOk",
                    tone = UiMessageTone.SUCCESS,
                )
            )
            true
        } catch (error: Exception) {
            val reconnect = googleDriveFailureNeedsReconnect(error)
            val described = describeGoogleDriveError(error)
            Log.w(GOOGLE_DRIVE_TAG, "Drive-Test fehlgeschlagen: ${described.kind} – ${described.detail}", error)
            autoBackup.registerGoogleDriveFailure(
                message = described.detail,
                requiresReconnect = reconnect,
                kind = described.kind,
            )
            if (reconnect) {
                settings.setBoolean(
                    AutoBackupManager.KEY_CLOUD_WARNING_SHOWN,
                    true,
                )
            }
            refreshGoogleState()
            refreshBackupHealth()
            emit(
                UiMessage(
                    key = if (reconnect) {
                        "settings.backup.toast.gdriveReconnectNeeded"
                    } else {
                        described.kind.messageKey
                    },
                    tone = if (reconnect) UiMessageTone.WARNING else UiMessageTone.ERROR,
                )
            )
            false
        }
    }

    fun connectGoogleDrive(forPdfArchive: Boolean = false, syncOnly: Boolean = false) {
        if (_state.value.googleDrive.playServices != GooglePlayServicesStatus.AVAILABLE) {
            emit(UiMessage("settings.backup.toast.gdriveUnavailable"))
            return
        }
        val scope = if (forPdfArchive) {
            GoogleDriveManager.SCOPE_FILE
        } else {
            GoogleDriveManager.SCOPE_APPDATA
        }
        viewModelScope.launch {
            try {
                Log.i(GOOGLE_DRIVE_TAG, "Autorisierung gestartet (scope=${googleScopeLabel(scope)})")
                val token = googleDrive.authorize(scope)
                Log.i(GOOGLE_DRIVE_TAG, "Autorisierung ohne Dialog erfolgreich (scope=${googleScopeLabel(scope)})")
                if (syncOnly) onSyncDriveAuthorized(token) else onGoogleConnected(scope, token)
            } catch (e: GoogleDriveManager.AuthRequiredException) {
                val intent = e.pendingIntent
                if (intent != null) {
                    pendingGoogleScope = scope
                    pendingSyncOnly = syncOnly
                    Log.i(GOOGLE_DRIVE_TAG, "Zustimmung erforderlich (scope=${googleScopeLabel(scope)})")
                    _googleAuthIntents.tryEmit(intent)
                } else {
                    Log.e(GOOGLE_DRIVE_TAG, "Zustimmung erforderlich, aber PendingIntent fehlt")
                    emit(UiMessage("settings.backup.toast.gdriveUnavailable"))
                }
            } catch (e: Exception) {
                Log.e(GOOGLE_DRIVE_TAG, "Google-Drive-Autorisierung fehlgeschlagen", e)
                reportGoogleAuthFailure(scope, describeGoogleDriveError(e))
            }
        }
    }

    /**
     * Fehlgeschlagene Anmeldung mit konkreter Ursache melden. Fürs Backup
     * zusätzlich festhalten, damit Einstellungen und Diagnose sie zeigen.
     */
    private suspend fun reportGoogleAuthFailure(scope: String, error: GoogleDriveError) {
        Log.w(GOOGLE_DRIVE_TAG, "Google-Anmeldung fehlgeschlagen: ${error.kind} – ${error.detail}")
        if (scope == GoogleDriveManager.SCOPE_APPDATA) {
            autoBackup.recordGoogleDriveError(error)
            refreshBackupHealth()
        }
        emit(UiMessage(error.kind.messageKey, tone = UiMessageTone.ERROR))
    }

    /** Ergebnis des Consent-Dialogs (von der Activity durchgereicht). */
    fun onGoogleAuthResult(resultCode: Int, intent: android.content.Intent?) {
        val scope = pendingGoogleScope
        if (scope == null) {
            Log.w(GOOGLE_DRIVE_TAG, "OAuth-Ergebnis ohne ausstehenden Scope empfangen")
            return
        }
        pendingGoogleScope = null
        val forSyncOnly = pendingSyncOnly
        pendingSyncOnly = false
        val forRestore = pendingGoogleRestore
        pendingGoogleRestore = false

        if (resultCode != Activity.RESULT_OK) {
            if (forRestore) updateOnboarding { it.copy(restoreLoading = false) }
            // Auch ein nicht registrierter OAuth-Client endet hier — der
            // Status im Intent trennt ihn vom echten Abbrechen.
            val failure = googleDrive.failureFromResultIntent(intent)?.let(::describeGoogleDriveError)
            if (failure == null || failure.kind == GoogleDriveErrorKind.CANCELLED) {
                Log.i(GOOGLE_DRIVE_TAG, "OAuth-Dialog abgebrochen (resultCode=$resultCode)")
                emit(UiMessage("settings.backup.toast.gdriveCancelled"))
            } else {
                viewModelScope.launch { reportGoogleAuthFailure(scope, failure) }
            }
            return
        }

        viewModelScope.launch {
            try {
                val token = googleDrive.tokenFromResultIntent(intent)
                if (token == null) {
                    Log.e(GOOGLE_DRIVE_TAG, "OAuth-Dialog war erfolgreich, lieferte aber keinen Access-Token")
                    if (forRestore) updateOnboarding { it.copy(restoreLoading = false) }
                    emit(UiMessage("settings.backup.toast.gdriveFailed"))
                    return@launch
                }

                Log.i(GOOGLE_DRIVE_TAG, "OAuth-Token übernommen (scope=${googleScopeLabel(scope)}, restore=$forRestore)")
                if (forRestore) {
                    finishGoogleDriveRestore(token)
                } else if (forSyncOnly) {
                    onSyncDriveAuthorized(token)
                } else {
                    onGoogleConnected(scope, token)
                }
            } catch (e: Exception) {
                Log.e(GOOGLE_DRIVE_TAG, "OAuth-Ergebnis konnte nicht abgeschlossen werden", e)
                if (forRestore) updateOnboarding { it.copy(restoreLoading = false) }
                reportGoogleAuthFailure(scope, describeGoogleDriveError(e))
            }
        }
    }

    private suspend fun onSyncDriveAuthorized(token: String) {
        val email = googleDrive.fetchAccountEmail(token)
        if (email.isBlank()) { emit(UiMessage("settings.backup.toast.gdriveFailed")); return }
        settings.setString(ENTRY_SYNC_DRIVE_EMAIL, email)
        refreshGoogleState() // connect only; user still confirms the account before enabling device sync
    }

    private suspend fun onGoogleConnected(scope: String, token: String) {
        val email = googleDrive.fetchAccountEmail(token)
        val accountLabel = email.ifEmpty { "Google" }
        val activatePdf = scope == GoogleDriveManager.SCOPE_FILE && settings.getUserData()?.simpleMode == true
        if (scope == GoogleDriveManager.SCOPE_APPDATA) {
            // Konto und Aktivierungsflag gehören logisch zusammen. Ein
            // einzelner Batch verhindert den zuvor beobachteten Halbzustand
            // (Konto gespeichert, Cloud-Backup aber nicht aktiviert).
            settings.setRawBatch(
                mapOf(
                    GoogleDriveManager.KEY_ACCOUNT_EMAIL to JsonPrimitive(accountLabel),
                    SettingsRepository.Keys.CLOUD_SYNC_ENABLED to JsonPrimitive(true),
                    GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED to JsonPrimitive(false),
                    // Neues Konto: der zuletzt hochgeladene Stand gilt dort nicht
                    AutoBackupManager.KEY_CLOUD_UPLOADED_HASH to JsonPrimitive(""),
                    AutoBackupManager.KEY_CLOUD_LAST_SUCCESS to JsonPrimitive(""),
                ),
            )
            autoBackup.clearGoogleDriveErrorState()
        } else {
            settings.setRawBatch(
                buildMap {
                    put(GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL, JsonPrimitive(accountLabel))
                    put(PdfArchiveManager.KEY_LAST_SUCCESS, JsonPrimitive(""))
                    put(GoogleDriveManager.KEY_PDF_RECONNECT_REQUIRED, JsonPrimitive(false))
                    if (activatePdf) put(PdfArchiveManager.KEY_GDRIVE, JsonPrimitive(true))
                },
            )
        }

        // Erst UI und Erfolgsmeldung abschließen. Der ohnehin verzögerte
        // Backup-/PDF-Lauf darf die sichtbare Verbindung nicht beeinflussen.
        refreshGoogleState()
        refreshBackupHealth()
        emit(UiMessage("settings.backup.toast.gdriveConnected", listOf("label" to accountLabel)))
        Log.i(GOOGLE_DRIVE_TAG, "Google Drive verbunden (scope=${googleScopeLabel(scope)}, account=$accountLabel)")
        if (scope == GoogleDriveManager.SCOPE_APPDATA) {
            scheduleDataProtection()
        } else if (activatePdf) {
            onPdfArchiveTargetsChanged()
        }
    }

    private fun googleScopeLabel(scope: String): String = when (scope) {
        GoogleDriveManager.SCOPE_APPDATA -> "backup"
        GoogleDriveManager.SCOPE_FILE -> "pdf"
        else -> "unknown"
    }

    fun disconnectGoogleDrive(forPdfArchive: Boolean = false) {
        viewModelScope.launch {
            if (forPdfArchive) {
                settings.setString(GoogleDriveManager.KEY_PDF_ACCOUNT_EMAIL, "")
                settings.setBoolean(GoogleDriveManager.KEY_PDF_RECONNECT_REQUIRED, false)
                settings.setBoolean(PdfArchiveManager.KEY_GDRIVE, false)
            } else {
                settings.setString(GoogleDriveManager.KEY_ACCOUNT_EMAIL, "")
                settings.setBoolean(GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED, false)
                settings.setBoolean(SettingsRepository.Keys.CLOUD_SYNC_ENABLED, false)
                settings.setString(AutoBackupManager.KEY_CLOUD_FAIL_COUNT, "0")
                settings.setString(AutoBackupManager.KEY_CLOUD_LAST_ERROR, "")
                settings.setString(AutoBackupManager.KEY_CLOUD_LAST_ERROR_KIND, "")
                settings.setString(AutoBackupManager.KEY_CLOUD_BACKOFF_UNTIL, "")
                settings.setString(AutoBackupManager.KEY_CLOUD_LAST_SUCCESS, "")
                settings.setString(AutoBackupManager.KEY_CLOUD_UPLOADED_HASH, "")
                settings.setBoolean(AutoBackupManager.KEY_CLOUD_WARNING_SHOWN, false)
            }
            refreshGoogleState()
            refreshBackupHealth()
        }
    }

    // ─── Onboarding (Port von useOnboardingFlow.ts) ──────────

    private fun updateOnboarding(transform: (OnboardingUiState) -> OnboardingUiState) {
        _state.update { it.copy(onboarding = transform(it.onboarding)) }
    }

    fun onboardingStartSimple() = startRecordingMode(easy = true)
    fun onboardingStartNew() = startRecordingMode(easy = false)

    private var startingRecordingMode = false
    private fun startRecordingMode(easy: Boolean) {
        if (startingRecordingMode || !_state.value.onboarding.active) return
        startingRecordingMode = true
        viewModelScope.launch {
            try {
                val days = List(7) { 0 }
                val user = UserData(simpleMode = easy, workDays = days)
                // No proposed weekly hours, inferred region, cloud consent or holiday allowance.
                val values = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
                    SettingsRepository.Keys.USER to user.toJson(),
                    SettingsRepository.Keys.LOCALE to JsonPrimitive("neutral"),
                    SettingsRepository.Keys.CALCULATION_CONFIG to getBlankCalculationConfig(days)
                        .copy(vacationAllowanceDays = 0).toJson(),
                )
                if (!easy) values[SetupProgress.KEY] = JsonPrimitive(SetupProgress().encode())
                settings.setRawBatch(values)
                loadSettings()
                recompute()
                if (easy) startNewEntry()
                _state.update { it.copy(onboarding = OnboardingUiState(), view = if (easy) "add" else "setup") }
            } catch (e: java.io.IOException) {
                emit(UiMessage("setup.saveError"))
            } catch (e: android.database.SQLException) {
                emit(UiMessage("setup.saveError"))
            } finally {
                startingRecordingMode = false
            }
        }
    }

    fun openSetup() {
        if (_state.value.userData?.simpleMode == true) return
        val progress = _state.value.setupProgress?.takeUnless { it.finished } ?: SetupProgress()
        saveSetup(progress, "setup")
    }

    fun advanceSetup(confirm: Boolean) {
        if (_state.value.view != "setup") return
        val (progress, leave) = (_state.value.setupProgress ?: SetupProgress()).advance(confirm)
        saveSetup(progress, if (leave) "dashboard" else "setup")
    }

    fun backFromSetup() {
        val progress = _state.value.setupProgress ?: SetupProgress()
        val previous = SetupChapter.entries.getOrNull(progress.chapter.ordinal - 1)
        if (previous == null) setView("dashboard") else saveSetup(progress.copy(chapter = previous), "setup")
    }

    private fun saveSetup(progress: SetupProgress, view: String) {
        _state.update { it.copy(setupProgress = progress, view = view) }
        viewModelScope.launch { settings.setString(SetupProgress.KEY, progress.encode()) }
    }

    fun onboardingStartRestore() {
        updateOnboarding { it.copy(step = 6, restoreChoices = emptyList()) }
    }

    fun onboardingBack() {
        updateOnboarding { it.copy(step = if (it.step == 7) 6 else 0, restoreData = null) }
    }

    /**
     * Backup-Inhalt analysieren und in den Flow übernehmen — gemeinsamer
     * Kern der Restore-Quellen (Toast-Keys wie useOnboardingRestore.ts).
     */
    private fun applyRestoreContent(content: String, invalidKey: String, loadedKey: String): Boolean {
        val analysis = backupRepo.analyze(content)
        if (!analysis.valid) {
            emit(UiMessage(invalidKey))
            return false
        }
        if (analysis.integrity == BackupIntegrity.MISMATCH) {
            emit(UiMessage("onboarding.toast.integrityMismatch"))
        }
        emit(UiMessage(loadedKey))
        updateOnboarding { it.copy(restoreData = analysis, restoreChoices = emptyList(), step = 7) }
        return true
    }

    /** Restore-Datei geladen — Port von handleLocalFileRestore. */
    fun onboardingRestoreFromText(text: String) {
        applyRestoreContent(
            text,
            invalidKey = "onboarding.toast.backupInvalidFormat",
            loadedKey = "onboarding.toast.backupLoaded",
        )
    }

    /** Backup aus Google Drive laden — Port von handleGoogleDriveRestore. */
    fun onboardingGoogleDriveRestore() {
        viewModelScope.launch {
            updateOnboarding { it.copy(restoreLoading = true) }
            try {
                val token = googleDrive.authorize(GoogleDriveManager.SCOPE_APPDATA)
                finishGoogleDriveRestore(token)
            } catch (e: GoogleDriveManager.AuthRequiredException) {
                val intent = e.pendingIntent
                if (intent != null) {
                    // Consent nötig — restoreLoading bleibt aktiv, bis der
                    // Callback (onGoogleAuthResult) den Restore fortsetzt.
                    pendingGoogleScope = GoogleDriveManager.SCOPE_APPDATA
                    pendingGoogleRestore = true
                    pendingSyncOnly = false
                    _googleAuthIntents.tryEmit(intent)
                } else {
                    updateOnboarding { it.copy(restoreLoading = false) }
                    emit(UiMessage("settings.backup.toast.gdriveUnavailable"))
                }
            } catch (e: Exception) {
                Log.w(GOOGLE_DRIVE_TAG, "Drive-Wiederherstellung fehlgeschlagen", e)
                updateOnboarding { it.copy(restoreLoading = false) }
                emit(UiMessage(describeGoogleDriveError(e).kind.messageKey, tone = UiMessageTone.ERROR))
            }
        }
    }

    /**
     * Autorisiert: Drive-Backups sichten und wiederherstellen.
     *
     * Bewusst NICHT mehr blind das erstbeste Backup: Liegt im App-Ordner
     * mehr als ein brauchbares Backup (etwa zusätzlich das alte
     * kogler_backup.json von vor dem Rebranding), entscheidet der Nutzer
     * anhand von Zeitstempel und Inhalt. Vorher konnte ein uralter
     * Legacy-Stand still als "Backup geladen" durchgehen.
     */
    private suspend fun finishGoogleDriveRestore(token: String) {
        try {
            // Konto wie im Original nach dem Sign-in merken (Anzeige-Status;
            // die Sync-Flags kommen aus dem Backup selbst).
            val email = googleDrive.fetchAccountEmail(token)
            settings.setString(
                GoogleDriveManager.KEY_ACCOUNT_EMAIL,
                email.ifEmpty { "Google" },
            )
            refreshGoogleState()

            val candidates = collectDriveRestoreCandidates(token)
            when {
                candidates.isEmpty() -> emit(UiMessage("onboarding.toast.backupNotFound"))
                candidates.size == 1 -> acceptRestoreCandidate(candidates.single())
                else -> updateOnboarding { it.copy(restoreChoices = candidates) }
            }
        } catch (e: Exception) {
            Log.w(GOOGLE_DRIVE_TAG, "Drive-Backups konnten nicht gelesen werden", e)
            emit(UiMessage(describeGoogleDriveError(e).kind.messageKey, tone = UiMessageTone.ERROR))
        } finally {
            updateOnboarding { it.copy(restoreLoading = false) }
        }
    }

    /**
     * Lädt und analysiert die Backup-Dateien aus dem Drive-App-Ordner
     * (neueste zuerst). Unbrauchbare Dateien fallen still heraus; eine
     * einzelne kaputte Datei darf die Auswahl nicht sprengen.
     */
    private suspend fun collectDriveRestoreCandidates(
        token: String,
    ): List<RestoreCandidate> {
        val files = googleDrive.listAppDataFiles(token)
            .filter { it.name.endsWith(".json", ignoreCase = true) }
            .take(MAX_RESTORE_CANDIDATES)

        return files.mapNotNull { file ->
            val content = runCatching { googleDrive.downloadFileContent(token, file.id) }.getOrNull()
                ?: return@mapNotNull null
            val analysis = backupRepo.analyze(content)
            if (!analysis.valid) return@mapNotNull null
            RestoreCandidate(
                fileId = file.id,
                fileName = file.name,
                modifiedTime = file.modifiedTime,
                isLegacyName = file.name
                    .equals(GoogleDriveManager.LEGACY_BACKUP_FILENAME, ignoreCase = true),
                analysis = analysis,
            )
        }
    }

    /** Ein Backup aus der Auswahl übernehmen (Nutzer-Tipp auf einen Eintrag). */
    fun onboardingPickRestore(candidate: RestoreCandidate) {
        acceptRestoreCandidate(candidate)
    }

    /** Auswahl verwerfen und zurück zu den Restore-Quellen. */
    fun onboardingDismissRestoreChoices() {
        updateOnboarding { it.copy(restoreChoices = emptyList()) }
    }

    private fun acceptRestoreCandidate(candidate: RestoreCandidate) {
        if (candidate.analysis.integrity == BackupIntegrity.MISMATCH) {
            emit(UiMessage("onboarding.toast.integrityMismatch"))
        }
        emit(UiMessage("onboarding.toast.backupLoaded"))
        updateOnboarding {
            it.copy(restoreData = candidate.analysis, restoreChoices = emptyList(), step = 7)
        }
    }

    /** Nach erfolgreichem NC-Login im Restore-Flow: Backup vom Server laden. */
    fun onboardingNextcloudRestore() {
        viewModelScope.launch {
            updateOnboarding { it.copy(restoreLoading = true) }
            try {
                val creds = nextcloudManager.getCredentials()
                if (creds == null) {
                    emit(UiMessage("onboarding.toast.ncLoginFailed"))
                    return@launch
                }
                val content = NextcloudClient.downloadBackup(creds.url, creds.user, creds.appPassword)
                if (content == null) {
                    emit(UiMessage("onboarding.toast.ncRestoreNotFound"))
                    return@launch
                }
                applyRestoreContent(
                    content,
                    invalidKey = "onboarding.toast.ncRestoreInvalid",
                    loadedKey = "onboarding.toast.ncRestoreLoaded",
                )
            } catch (e: Exception) {
                emit(UiMessage("onboarding.toast.ncLoginFailed"))
            } finally {
                updateOnboarding { it.copy(restoreLoading = false) }
            }
        }
    }

    fun onboardingFinish() {
        val backup = _state.value.onboarding.restoreData ?: return
        viewModelScope.launch {
            val result = sync.restoreBackup(hasEntries = backup.entries.isNotEmpty()) { backupRepo.apply(backup, "ALL") }
            if (result == null) {
                emit(UiMessage("onboarding.toast.restoreError"))
                return@launch
            }
            // A blank name is valid, including backups made by an Easy user.
            if (settings.getUserData() == null) settings.setUserData(UserData())
            reloadAfterImport()
            _state.update { it.copy(onboarding = OnboardingUiState(), view = "dashboard") }
            emit(result.messageOr(UiMessage("onboarding.toast.restoreSuccess")))
            scheduleDataProtection()
        }
    }

    /** Bereits übersetzten Text als Toast anzeigen (für UI-lokale Meldungen). */
    fun showRawMessage(
        text: String,
        tone: UiMessageTone = UiMessageTone.INFO,
        duration: UiMessageDuration = when (tone) {
            UiMessageTone.ERROR, UiMessageTone.WARNING -> UiMessageDuration.LONG
            else -> UiMessageDuration.SHORT
        },
    ) {
        _messages.tryEmit(UiMessage(text, raw = true, tone = tone, duration = duration))
    }

    private fun emit(message: UiMessage) {
        _messages.tryEmit(message)
    }
}
