package com.estundnzettl.app.ui.settings

import androidx.compose.material.icons.Icons

import com.estundnzettl.app.SetupChapter
import com.estundnzettl.app.R
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Email
import android.util.Base64
import android.util.Patterns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ContactMail
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.APP_PLAY_STORE_URL
import com.estundnzettl.app.BuildConfig
import com.estundnzettl.app.buildAppRecommendationText
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.ShareHandoffStore
import com.estundnzettl.app.ShareTemplateRenderer
import com.estundnzettl.app.ShareTargetCapabilities
import com.estundnzettl.app.ShareTargetOption
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.AppCard
import com.estundnzettl.app.ui.AppConfirmDialog
import com.estundnzettl.app.ui.ChangelogSheet
import com.estundnzettl.app.ui.DurationWheelDialog
import com.estundnzettl.app.ui.Haptics
import com.estundnzettl.app.ui.HelpSheet
import com.estundnzettl.app.ui.LocalTourTargets
import com.estundnzettl.app.ui.tourTarget
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette
import android.app.DatePickerDialog
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.estundnzettl.core.calc.daysAt
import com.estundnzettl.core.calc.changeAt
import com.estundnzettl.core.model.WorkScheduleChange
import com.estundnzettl.core.model.WORK_MODELS
import com.estundnzettl.core.model.UserData
import java.io.ByteArrayOutputStream

/**
 * Einstellungen — Port von Settings.tsx mit den Kern-Sektionen:
 * Profil, Aufzeichnungsart, Arbeitszeitmodell, Tätigkeiten,
 * Stundenberechnung (inkl. Locale im Hausmasta-Modus), Backup & Export,
 * Darstellung (Sprache/Theme/Material You), Hausmasta, App-Info.
 * Cloud-Ziele (Google Drive/Nextcloud) und PDF-Archiv folgen in Phase 5.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    chapter: SetupChapter? = null,
) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val userData = state.userData ?: UserData()
    val expertMode = userData.expertMode
    val classic = chapter == null
    val pro = !userData.simpleMode
    fun show(part: SetupChapter) = classic || chapter == part

    // Tour-Ziele + Scroll-Hook für die Einstellungen-Tour (Spotlight
    // scrollt die jeweilige Sektion mittig ins Bild)
    val scrollState = androidx.compose.runtime.key(chapter) { rememberScrollState() }
    val tourTargets = LocalTourTargets.current
    androidx.compose.runtime.DisposableEffect(scrollState) {
        tourTargets.settingsScroll = { delta -> scrollState.animateScrollBy(delta) }
        onDispose { tourTargets.settingsScroll = null }
    }
    fun Modifier.tourSection(key: String) = tourTarget(tourTargets, "settings:$key")

    val wizardShape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(if (classic) 16.dp else 12.dp)) {
        Column(Modifier.fillMaxWidth().then(if (classic) Modifier else Modifier
            .shadow(16.dp, wizardShape).clip(wizardShape).background(colors.surface))) {
            if (chapter != null) ChapterProgress(chapter)
            Column(Modifier.fillMaxWidth().padding(if (classic) 0.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (classic) 12.dp else 16.dp)) {
                if (chapter != null) ChapterHeading(chapter)
                if (show(SetupChapter.PROFILE)) Box(Modifier.tourSection("profile")) { ProfileSection(viewModel, expandedInitially = !classic) }
                if (classic) Box(Modifier.tourSection("recording")) { RecordingModeSection(viewModel) }
                if (classic && pro && state.setupProgress?.finished == false) {
                    ActionButton(label = t.t("setup.resume"), tint = colors.accent, outlined = true) { viewModel.openSetup() }
                }
                if (pro && show(SetupChapter.WEEK)) WorkScheduleSection(viewModel, expandedInitially = !classic)
                if (chapter == SetupChapter.WEEK) LocaleSection(viewModel)
                if (pro && show(SetupChapter.CODES)) Box(Modifier.tourSection("codes")) { WorkCodesSection(viewModel, showPreview = !classic) }

                // Stundenberechnung (Locale im Hausmasta-Modus + Berechnungsregeln)
                if (pro && show(SetupChapter.RULES)) Box(Modifier.tourSection("calculation")) {
                    CollapsibleSettingsCard(
                        title = t.t("settings.locale.header"),
                        subtitle = t.t("settings.locale.subtitle"),
                        icon = { ZettlBadge(R.drawable.zettl_calculation) },
                        defaultExpanded = !classic,
                    ) {
                        if (expertMode && classic) {
                            LocaleSection(viewModel)
                        }
                        state.calculationConfig?.let { config ->
                            val overtimeAccountPreview = remember(config, state.appData, state.userData, state.locale) {
                                viewModel.currentOvertimeAccount()
                            }
                            CalculationSection(
                                config = config.copy(weeklyTargetMinutes = state.userData.daysAt(LocalDate.now().toString(), state.locale).sum()),
                                language = state.language,
                                simpleMode = state.userData?.simpleMode == true,
                                overtimeAccountPreview = overtimeAccountPreview,
                                onPatch = viewModel::patchCalculationConfig,
                                onRecalculate = viewModel::recalculateAllEntries,
                                onMessage = { viewModel.showRawMessage(it) },
                            )
                        }
                    }
                }

                if (show(SetupChapter.BACKUP)) Box(Modifier.tourSection("backup")) {
                    BackupSection(viewModel, t, colors.accent, onExportBackup, onImportBackup, expandedInitially = !classic)
                }
                if (classic) EntrySyncSection(viewModel)
                if (pro && show(SetupChapter.PDF)) CompanyBrandingSection(viewModel)
                if (show(SetupChapter.PDF)) PdfArchiveSection(viewModel)
                if (pro && show(SetupChapter.PDF)) PreferredShareTargetSection()
                if (show(SetupChapter.OTHER)) Box(Modifier.tourSection("appearanceHelp")) { AppearanceSection(viewModel, expandedInitially = !classic) }
                if (pro && show(SetupChapter.OTHER)) ExpertModeSection(viewModel)
                if (pro && show(SetupChapter.OTHER)) DiagnosticsSection(viewModel)
                // Column statt Box: AppInfoSection besteht aus mehreren Karten +
                // Footer — eine Box würde sie übereinander stapeln.
                if (show(SetupChapter.OTHER)) Column(
                    modifier = Modifier.tourSection("help-card"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppInfoSection(viewModel)
                }

                if (chapter == null) Spacer(Modifier.height(24.dp)) else {
                    ChapterActions(chapter, onBack = viewModel::backFromSetup, onNext = { viewModel.advanceSetup(true) },
                        onSkip = { viewModel.advanceSetup(false) }, onPause = { viewModel.setView("dashboard") })
                }
            }
        }
    }
}

// ─── 1. Profil ───────────────────────────────────────────────

@Composable
private fun ProfileSection(viewModel: MainViewModel, expandedInitially: Boolean = false) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val context = LocalContext.current
    val userData = state.userData ?: UserData()
    var expanded by rememberSaveable { mutableStateOf(expandedInitially) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val dataUrl = uriToJpegDataUrl(context, uri)
                viewModel.setUserData { it.copy(photo = dataUrl) }
                viewModel.showRawMessage(t.t("settings.profile.toastPhotoUpdated"))
            }.onFailure {
                viewModel.showRawMessage(t.t("settings.profile.toastPhotoError"))
            }
        }
    }

    AppCard {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(if (userData.photo == null) colors.accent.copy(alpha = 0.12f) else colors.surfaceVariant)
                        .border(1.dp, colors.accent.copy(alpha = 0.22f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (userData.photo != null) {
                        val bitmap = remember(userData.photo) { dataUrlToBitmap(userData.photo!!) }
                        if (bitmap != null) {
                            androidx.compose.foundation.Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = t.t("settings.profile.photoAlt"),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        Icon(
                            ImageVector.vectorResource(R.drawable.zettl_person), contentDescription = t.t("settings.profile.photoHint"),
                            tint = colors.accent, modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        userData.name.ifBlank { t.t("settings.profile.namePlaceholder") },
                        color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    )
                    Text(
                        userData.company?.takeIf { it.isNotBlank() }
                            ?: t.t("settings.profile.companyPlaceholder"),
                        color = colors.textSecondary, fontSize = 14.sp,
                    )
                    Text(
                        userData.position.ifBlank { t.t("settings.profile.positionPlaceholder") },
                        color = colors.textMuted, fontSize = 13.sp,
                    )
                    Text(
                        t.t("settings.profile.editHint"),
                        color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                val chevronRotation by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    label = "profileChevron",
                )
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.textFaint,
                    modifier = Modifier.size(22.dp).rotate(chevronRotation),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            t.t("settings.profile.photoHint"),
                            color = colors.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                                .padding(vertical = 8.dp),
                        )
                        if (userData.photo != null) {
                            Text(
                                "✕ " + t.t("common.delete"),
                                color = colors.danger,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        viewModel.setUserData { it.copy(photo = null) }
                                        viewModel.showRawMessage(t.t("settings.profile.toastPhotoRemoved"))
                                    }
                                    .padding(vertical = 8.dp),
                            )
                        }
                    }
                    ProfileTextField(t.t("settings.profile.nameLabel"), userData.name, t.t("settings.profile.namePlaceholder")) { value ->
                        viewModel.setUserData { it.copy(name = value) }
                    }
                    ProfileTextField(t.t("settings.profile.companyLabel"), userData.company ?: "", t.t("settings.profile.companyPlaceholder")) { value ->
                        viewModel.setUserData { it.copy(company = value.ifEmpty { null }) }
                    }
                    ProfileTextField(t.t("settings.profile.positionLabel"), userData.position, t.t("settings.profile.positionPlaceholder")) { value ->
                        viewModel.setUserData { it.copy(position = value) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileTextField(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsFieldLabel(label)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; onChange(it) },
            placeholder = { Text(placeholder) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ─── 2. Aufzeichnungsart ─────────────────────────────────────

@Composable
private fun RecordingModeSection(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val simpleMode = state.userData?.simpleMode == true
    CollapsibleSettingsCard(
        title = t.t("settings.recordingMode.title"),
        subtitle = if (simpleMode) t.t("settings.recordingMode.subtitleSimple")
        else t.t("settings.recordingMode.subtitleCalculated"),
        icon = { ZettlBadge(R.drawable.zettl_recording) },
        defaultExpanded = false,
    ) {
        ModeCard(
            title = t.t("settings.recordingMode.simpleTitle"),
            description = t.t("settings.recordingMode.simpleDescription"),
            selected = simpleMode,
            tint = colors.accent,
            icon = ImageVector.vectorResource(R.drawable.zettl_codes),
        ) { viewModel.setSimpleMode(true) }
        ModeCard(
            title = t.t("settings.recordingMode.calculatedTitle"),
            description = t.t("settings.recordingMode.calculatedDescription"),
            selected = !simpleMode,
            tint = colors.accent,
            icon = ImageVector.vectorResource(R.drawable.zettl_calculation),
        ) { viewModel.setSimpleMode(false) }

        if (!simpleMode && state.setupProgress?.finished != false) {
            ActionButton(label = t.t("setup.start"), tint = colors.accent) {
                viewModel.openSetup()
            }
        }

        Text(t.t("settings.recordingMode.noDataLossHint"), color = colors.textFaint, fontSize = 11.sp)
    }
}

@Composable
private fun ModeCard(
    title: String,
    description: String,
    selected: Boolean,
    tint: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) tint.copy(alpha = 0.08f) else Color.Transparent)
            .border(2.dp, if (selected) tint else colors.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = if (selected) 0.18f else 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
            Text(title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(description, color = colors.textMuted, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

// ─── 3. Arbeitszeitmodell ────────────────────────────────────

@Composable
private fun WorkScheduleSection(viewModel: MainViewModel, expandedInitially: Boolean) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val userData = state.userData ?: UserData()
    val today = LocalDate.now().toString()
    val ctx = LocalContext.current
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(java.util.Locale.forLanguageTag(state.language))
    fun display(date: String) = LocalDate.parse(date).format(formatter)
    fun duration(minutes: Int) = "%d:%02d h".format(minutes / 60, minutes % 60)
    fun hours(days: List<Int>) = formatHoursLocalized(days.sum(), state.language)
    fun label(key: String, vararg args: Pair<String, Any?>) = t.t("settings.data.schedule.$key", *args)
    val active = userData.daysAt(today, state.locale)
    val history = userData.workScheduleChanges
    val base = userData.workDays?.takeIf { it.size == 7 } ?: state.locale.defaultWorkDays
    val weekdays = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    val weekOrder = listOf(1, 2, 3, 4, 5, 6, 0)
    var editing by rememberSaveable { mutableStateOf(false) }
    var baseline by rememberSaveable { mutableStateOf(false) }
    var date by rememberSaveable { mutableStateOf(today) }
    var draft by rememberSaveable { mutableStateOf(active.toIntArray()) }
    var modelId by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf(false) }
    fun begin(start: String, initial: Boolean = false) {
        date = start
        baseline = initial
        draft = (if (initial) base else userData.daysAt(start, state.locale)).map { it.coerceIn(0, 1440) }.toIntArray()
        modelId = if (initial) userData.workModelId else userData.changeAt(start)?.modelId ?: userData.workModelId
        editing = true
    }
    CollapsibleSettingsCard(
        title = t.t("settings.data.cardTitle"),
        subtitle = t.t("settings.data.cardSubtitle"),
        icon = { ZettlBadge(R.drawable.zettl_clock) },
        defaultExpanded = expandedInitially,
    ) {
        if (userData.simpleMode) {
            Text(t.t("settings.data.simpleWorkScheduleHint"), color = colors.textSecondary)
            return@CollapsibleSettingsCard
        }
        if (!editing) {
            val activeId = userData.changeAt(today)?.modelId ?: userData.workModelId
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(t.t("settings.data.workModel.heading"), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(WORK_MODELS.find { it.id == activeId }?.label ?: t.t("settings.data.workModel.defaultLabel"),
                        color = colors.textMuted, fontSize = 12.sp)
                }
                TextButton(onClick = { begin(today) }) { Text(label("edit"), color = colors.accent) }
            }
            Text(label("current", "hours" to hours(active)), color = colors.accent, fontSize = 12.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally)
                    .background(colors.accent.copy(alpha = 0.12f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp))
            WeekGrid(active)
            if (history.isNotEmpty()) {
                for ((key, changes) in listOf("planned" to history.filter { it.abDatum > today },
                    "history" to history.filter { it.abDatum <= today }.asReversed())) {
                    if (changes.isNotEmpty() || key == "history") Text(label(key), color = colors.textSecondary)
                    changes.forEach { ch ->
                        TextButton(onClick = { begin(ch.abDatum) }) { Text("${display(ch.abDatum)} · ${hours(ch.days)}") }
                    }
                    if (key == "history") Text(label("original", "hours" to hours(base)), color = colors.textSecondary)
                }
            }
            TextButton(onClick = { begin(today, initial = true) }) { Text(label("editOriginal")) }
            return@CollapsibleSettingsCard
        }
        val before = if (baseline) base else userData.daysAt(date, state.locale)
        val change = WorkScheduleChange(date, draft.toList(), modelId)
        val next = history.firstOrNull { baseline || it.abDatum > date }
        val range = label("range", "start" to if (baseline) label("beginning") else display(date),
            "end" to (next?.let { display(LocalDate.parse(it.abDatum).minusDays(1).toString()) } ?: label("open")))
        if (baseline) Text(label("originalHint"), color = colors.textPrimary)
        else TextButton(onClick = {
            val d = LocalDate.parse(date)
            DatePickerDialog(ctx, { _, y, m, n ->
                val newDate = LocalDate.of(y, m + 1, n).toString()
                if (draft.toList() == before) begin(newDate) else date = newDate
            }, d.year, d.monthValue - 1, d.dayOfMonth).show()
        }) { Text(label("from", "date" to display(date))) }
        ActionButton(t.t("settings.data.workModel.templatesButton"), colors.accent, outlined = true) { picker = true }
        if (picker) OptionDialog(t.t("settings.data.workModel.templatesButton"), WORK_MODELS.map { it.id to it.label },
            selected = modelId ?: "custom", onSelect = { id ->
                WORK_MODELS.firstOrNull { it.id == id && id != "custom" }?.let { draft = it.days.toIntArray() }
                modelId = id
                picker = false
            }, onDismiss = { picker = false })
        WeekGrid(draft.toList(), onDay = { day = it })
        day?.let { i -> DayDurationDialog(t.t("settings.weekdays.${weekdays[i]}"), draft[i], { minutes ->
            draft = draft.copyOf().also { it[i] = minutes }; modelId = "custom"; day = null
        }, { day = null }) }
        val discrepancies = remember(change, baseline, state.appData, userData, state.calculationConfig) {
            viewModel.scheduleDiscrepancies(change, baseline)
        }
        Column(Modifier.fillMaxWidth().background(colors.accent.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(t.t("reports.preview"), color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(label("preview", "before" to hours(before), "after" to hours(change.days)),
                color = colors.textPrimary, fontWeight = FontWeight.Bold)
            Text(range, color = colors.textSecondary, fontSize = 13.sp)
            weekOrder.filter { before[it] != draft[it] }.forEach { i ->
                Text("${t.t("settings.weekdays.${weekdays[i]}")}: ${duration(before[i])} → ${duration(draft[i])}",
                    color = colors.textSecondary, fontSize = 13.sp)
            }
            if (discrepancies > 0) Text(label("discrepancies", "count" to discrepancies), color = colors.textPrimary, fontSize = 13.sp)
        }
        fun save() { viewModel.saveSchedule(change, baseline); confirm = false; editing = false }
        ActionButton(label("save"), colors.accent, filled = true, enabled = before != change.days || (!baseline && history.none { it.abDatum == date })) {
            if (baseline || date < today) confirm = true else save()
        }
        TextButton(onClick = { editing = false }) { Text(t.t("common.cancel")) }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(label("confirm")) },
            text = { Text(range + "\n" + label("effect")) },
            confirmButton = { TextButton(onClick = { save() }) { Text(label("confirmSave")) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(t.t("common.cancel")) } })
    }
}

/** The classic Monday–Sunday strip doubles as the dated editor's day picker. */
@Composable
private fun WeekGrid(days: List<Int>, onDay: ((Int) -> Unit)? = null) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val keys = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in listOf(1, 2, 3, 4, 5, 6, 0)) {
            val minutes = days.getOrElse(i) { 0 }
            val shape = RoundedCornerShape(8.dp)
            Column(Modifier.weight(1f).clip(shape).then(if (onDay == null) Modifier else Modifier
                .background(colors.surfaceVariant).clickable(onClickLabel = t.t("settings.editDay", "weekday" to t.t("settings.weekdays.${keys[i]}"))) { onDay(i) })
                .heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(t.t("settings.weekdays.${keys[i]}"), color = if (i == 6 || i == 0) Palette.Red400 else colors.textMuted,
                    fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(if (minutes == 0) "–" else "%d:%02d".format(minutes / 60, minutes % 60),
                    color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
    }
}

/** DecimalDurationPicker-Ersatz: Stunden als Dezimalzahl eingeben. */
@Composable
private fun DayDurationDialog(
    title: String,
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    // Dauer-Wheel im Original-Stil (Port von DecimalDurationPicker)
    DurationWheelDialog(
        title = title,
        initialMinutes = initialMinutes,
        maxHours = 24,
        onConfirm = { minutes -> onConfirm(minutes.coerceIn(0, 24 * 60)) },
        onDismiss = onDismiss,
    )
}

// ─── 4. Tätigkeitscodes ─────────────────────────────────────

@Composable
private fun WorkCodesSection(viewModel: MainViewModel, showPreview: Boolean) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val workCodesTint = if (colors.isMaterialYou) colors.accent else Palette.Blue500
    var managerOpen by remember { mutableStateOf(false) }

    if (managerOpen) {
        WorkCodeManagerDialog(
            workCodes = state.workCodes,
            onAdd = viewModel::addWorkCode,
            onUpdate = viewModel::updateWorkCode,
            onDelete = viewModel::deleteWorkCode,
            onLoadPreset = viewModel::loadWorkCodePreset,
            onClearAll = viewModel::clearAllWorkCodes,
            onDismiss = { managerOpen = false },
        )
    }

    AppCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                ZettlBadge(R.drawable.zettl_codes)
                Column {
                    Text(t.t("settings.workCodesCard.title"), color = colors.textPrimary,
                        fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (showPreview && state.workCodes.isNotEmpty()) {
                        Text(state.workCodes.joinToString(limit = 3, truncated = "…") { it.label },
                            color = colors.textMuted, fontSize = 12.sp)
                    }
                }
            }
            Text(
                t.t("settings.workCodesCard.manageButton"),
                color = workCodesTint, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(workCodesTint.copy(alpha = 0.12f))
                    .clickable { managerOpen = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

// ─── 6. Backup & Export ──────────────────────────────────────

@Composable
private fun BackupSection(
    viewModel: MainViewModel,
    t: I18n,
    accent: Color,
    onExport: () -> Unit,
    onImport: () -> Unit,
    expandedInitially: Boolean,
) {
    val colors = LocalAppColors.current
    val state by viewModel.state.collectAsState()
    val backupNeedsAttention = state.googleDrive.backupReconnectRequired ||
        state.backupHealth.googleDriveFailureCount > 0
    CollapsibleSettingsCard(
        title = t.t(if (state.userData?.simpleMode == true) "setup.backup" else "settings.backup.header"),
        subtitle = t.t(if (state.userData?.simpleMode == true) "setup.backupHint" else "settings.backup.subtitle"),
        icon = {
            ZettlBadge(if (backupNeedsAttention) R.drawable.zettl_warning else R.drawable.zettl_backup)
        },
        defaultExpanded = expandedInitially,
    ) {
        CloudBackupContent(viewModel)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                ActionButton(label = t.t("settings.backup.export"), tint = accent) { onExport() }
            }
            Box(modifier = Modifier.weight(1f)) {
                ActionButton(label = t.t("settings.backup.import"), tint = colors.info) { onImport() }
            }
        }
    }
}

// ─── 7. Darstellung ──────────────────────────────────────────

@Composable
private fun PreferredShareTargetSection() {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val storedPreferredComponent = remember {
        ShareHandoffStore.preferredComponent(context)
    }
    val initialPreferredComponent = remember(storedPreferredComponent) {
        storedPreferredComponent?.takeIf {
            ShareTargetCapabilities.isCommunicationTarget(context, it)
        }
    }
    var preferredComponent by remember {
        mutableStateOf(initialPreferredComponent)
    }
    var enabled by rememberSaveable {
        mutableStateOf(
            initialPreferredComponent != null && ShareHandoffStore.usePreferredTarget(context),
        )
    }
    var preferredLabel by remember {
        mutableStateOf(
            if (initialPreferredComponent != null) {
                ShareHandoffStore.preferredTargetLabel(context)
            } else {
                null
            },
        )
    }
    LaunchedEffect(storedPreferredComponent, initialPreferredComponent) {
        if (storedPreferredComponent != null && initialPreferredComponent == null) {
            ShareHandoffStore.clearPreferredTarget(context)
            ShareHandoffStore.setUsePreferredTarget(context, false)
        }
    }
    var appPickerOpen by remember { mutableStateOf(false) }
    var availableTargets by remember { mutableStateOf(emptyList<ShareTargetOption>()) }
    val preferredIsEmail = preferredComponent?.let {
        ShareTargetCapabilities.isEmailTarget(context, it)
    } == true
    val fieldVisibility = shareFieldVisibility(
        hasPreferredTarget = preferredComponent != null,
        isEmailTarget = preferredIsEmail,
    )
    val defaultMessageTemplate = t.t("reports.shareMessage.body")
    val defaultSubjectTemplate = t.t("reports.shareMessage.subject")
    val periodToken = t.t("reports.shareMessage.periodToken")
    val nameToken = t.t("reports.shareMessage.nameToken")

    var messageTemplate by remember(t.language) {
        mutableStateOf(
            ShareTemplateRenderer.friendly(
                ShareHandoffStore.customMessageTemplate(context) ?: defaultMessageTemplate,
                periodToken,
                nameToken,
            ),
        )
    }
    var hasCustomMessage by remember(t.language) {
        mutableStateOf(ShareHandoffStore.customMessageTemplate(context) != null)
    }
    var subjectTemplate by remember(t.language) {
        mutableStateOf(
            ShareTemplateRenderer.friendly(
                ShareHandoffStore.customSubjectTemplate(context) ?: defaultSubjectTemplate,
                periodToken,
                nameToken,
            ),
        )
    }
    var hasCustomSubject by remember(t.language) {
        mutableStateOf(ShareHandoffStore.customSubjectTemplate(context) != null)
    }
    var emailRecipient by remember {
        mutableStateOf(ShareHandoffStore.emailRecipient(context))
    }
    val emailContactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val contactUri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && contactUri != null) {
            val address = runCatching {
                context.contentResolver.query(
                    contactUri,
                    arrayOf(Email.ADDRESS),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val column = cursor.getColumnIndex(Email.ADDRESS)
                    if (column >= 0) cursor.getString(column) else null
                }
            }.getOrNull()?.trim().orEmpty()
            if (address.isNotBlank()) {
                emailRecipient = address
                ShareHandoffStore.setEmailRecipient(context, address)
            }
        }
    }
    val emailInvalid = emailRecipient.isNotBlank() &&
        !Patterns.EMAIL_ADDRESS.matcher(emailRecipient.trim()).matches()

    fun updateSubjectTemplate(template: String) {
        subjectTemplate = template
        if (template == defaultSubjectTemplate) {
            ShareHandoffStore.resetCustomSubjectTemplate(context)
            hasCustomSubject = false
        } else {
            ShareHandoffStore.setCustomSubjectTemplate(
                context,
                ShareTemplateRenderer.canonicalize(template),
            )
            hasCustomSubject = true
        }
    }

    fun updateMessageTemplate(template: String) {
        messageTemplate = template
        if (template == defaultMessageTemplate) {
            ShareHandoffStore.resetCustomMessageTemplate(context)
            hasCustomMessage = false
        } else {
            ShareHandoffStore.setCustomMessageTemplate(
                context,
                ShareTemplateRenderer.canonicalize(template),
            )
            hasCustomMessage = true
        }
    }

    fun openAppPicker() {
        availableTargets = ShareTargetCapabilities.installedPdfTargets(context)
        appPickerOpen = true
    }

    if (appPickerOpen) {
        ShareAppPickerDialog(
            targets = availableTargets,
            selectedPackage = preferredComponent?.packageName,
            onSelect = { target ->
                ShareHandoffStore.setPreferredTarget(context, target.component)
                preferredComponent = target.component
                preferredLabel = target.label
                enabled = true
                appPickerOpen = false
            },
            onDismiss = { appPickerOpen = false },
        )
    }

    CollapsibleSettingsCard(
        title = t.t("settings.shareTarget.title"),
        subtitle = preferredLabel?.let {
            t.t("settings.shareTarget.current", "app" to it)
        } ?: t.t("settings.shareTarget.subtitle"),
        icon = { ZettlBadge(R.drawable.zettl_send) },
        defaultExpanded = false,
    ) {
        ActionButton(
            label = preferredLabel?.let {
                t.t("settings.shareTarget.changeApp", "app" to it)
            } ?: t.t("settings.shareTarget.chooseApp"),
            tint = colors.accent,
            onClick = ::openAppPicker,
        )
        if (preferredComponent != null) {
            SettingsToggleRow(
                title = t.t("settings.shareTarget.directTitle"),
                subtitle = if (preferredIsEmail) {
                    t.t("settings.shareTarget.directEmailDescription")
                } else {
                    t.t("settings.shareTarget.directMessageDescription")
                },
                checked = enabled,
                accent = colors.accent,
                onToggle = { usePreferred ->
                    enabled = usePreferred
                    ShareHandoffStore.setUsePreferredTarget(context, usePreferred)
                },
            )
            TextButton(
                onClick = {
                    ShareHandoffStore.clearPreferredTarget(context)
                    ShareHandoffStore.setUsePreferredTarget(context, false)
                    preferredComponent = null
                    preferredLabel = null
                    enabled = false
                },
            ) {
                Text(t.t("settings.shareTarget.reset"), color = colors.accent)
            }
        }
        Text(
            text = t.t(
                when {
                    preferredComponent == null -> "settings.shareTarget.chooseHint"
                    preferredIsEmail -> "settings.shareTarget.emailContactHint"
                    else -> "settings.shareTarget.messagingContactHint"
                }
            ),
            color = colors.textFaint,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        if (fieldVisibility.showMessage) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fieldVisibility.showEmail) {
            Text(
                text = t.t("settings.shareTarget.emailTitle"),
                color = colors.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                text = t.t("settings.shareTarget.emailDescription"),
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            OutlinedTextField(
                value = emailRecipient,
                onValueChange = { recipient ->
                    emailRecipient = recipient
                    ShareHandoffStore.setEmailRecipient(context, recipient)
                },
                label = { Text(t.t("settings.shareTarget.emailRecipientLabel")) },
                supportingText = {
                    Text(
                        t.t(
                            if (emailInvalid) "settings.shareTarget.emailRecipientInvalid"
                            else "settings.shareTarget.emailRecipientHint"
                        )
                    )
                },
                isError = emailInvalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                trailingIcon = {
                    IconButton(
                        onClick = {
                            emailContactPicker.launch(
                                Intent(Intent.ACTION_PICK).apply {
                                    type = Email.CONTENT_TYPE
                                }
                            )
                        },
                    ) {
                        Icon(
                            Icons.Filled.ContactMail,
                            contentDescription = t.t("settings.shareTarget.chooseEmailContact"),
                            tint = colors.accent,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = subjectTemplate,
                onValueChange = ::updateSubjectTemplate,
                label = { Text(t.t("settings.shareTarget.subjectInputLabel")) },
                supportingText = { Text(t.t("settings.shareTarget.autoFillHint")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FriendlyPlaceholderChips(
                periodLabel = t.t("settings.shareTarget.insertPeriod"),
                nameLabel = t.t("settings.shareTarget.insertName"),
                onPeriod = {
                    updateSubjectTemplate(appendTemplateToken(subjectTemplate, periodToken))
                },
                onName = {
                    updateSubjectTemplate(appendTemplateToken(subjectTemplate, nameToken))
                },
            )
            if (hasCustomSubject) {
                TextButton(
                    onClick = {
                        ShareHandoffStore.resetCustomSubjectTemplate(context)
                        subjectTemplate = defaultSubjectTemplate
                        hasCustomSubject = false
                    },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(t.t("settings.shareTarget.resetSubject"), color = colors.accent)
                }
                }
            }
            Text(
                text = t.t("settings.shareTarget.messageTitle"),
                color = colors.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                text = t.t("settings.shareTarget.messageDescription"),
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            OutlinedTextField(
                value = messageTemplate,
                onValueChange = ::updateMessageTemplate,
                label = { Text(t.t("settings.shareTarget.messageInputLabel")) },
                supportingText = { Text(t.t("settings.shareTarget.autoFillHint")) },
                minLines = 5,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
            FriendlyPlaceholderChips(
                periodLabel = t.t("settings.shareTarget.insertPeriod"),
                nameLabel = t.t("settings.shareTarget.insertName"),
                onPeriod = {
                    updateMessageTemplate(appendTemplateToken(messageTemplate, periodToken))
                },
                onName = {
                    updateMessageTemplate(appendTemplateToken(messageTemplate, nameToken))
                },
            )
            if (hasCustomMessage) {
                TextButton(
                    onClick = {
                        ShareHandoffStore.resetCustomMessageTemplate(context)
                        messageTemplate = defaultMessageTemplate
                        hasCustomMessage = false
                    },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(t.t("settings.shareTarget.resetMessage"), color = colors.accent)
                }
            }
            }
        }
    }
}

internal data class ShareFieldVisibility(
    val showEmail: Boolean,
    val showMessage: Boolean,
)

internal fun shareFieldVisibility(
    hasPreferredTarget: Boolean,
    isEmailTarget: Boolean,
): ShareFieldVisibility = ShareFieldVisibility(
    showEmail = hasPreferredTarget && isEmailTarget,
    showMessage = hasPreferredTarget,
)

@Composable
private fun ShareAppPickerDialog(
    targets: List<ShareTargetOption>,
    selectedPackage: String?,
    onSelect: (ShareTargetOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(Icons.Filled.Apps, contentDescription = null, tint = colors.accent)
        },
        title = { Text(t.t("settings.shareTarget.chooseAppTitle")) },
        text = {
            if (targets.isEmpty()) {
                Text(
                    t.t("settings.shareTarget.noApps"),
                    color = colors.textMuted,
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(
                        items = targets,
                        key = { it.component.flattenToString() },
                    ) { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(target) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ZettlBadge(if (target.isEmail) R.drawable.zettl_mail else R.drawable.zettl_send)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    target.label,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    t.t(
                                        if (target.isEmail) "settings.shareTarget.emailApp"
                                        else "settings.shareTarget.messagingApp"
                                    ),
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                )
                            }
                            if (target.component.packageName == selectedPackage) {
                                Text("✓", color = colors.accent, fontWeight = FontWeight.Bold)
                            }
                        }
                        HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(t.t("common.cancel"), color = colors.textMuted)
            }
        },
    )
}

private fun appendTemplateToken(template: String, token: String): String = when {
    template.isEmpty() -> token
    template.last().isWhitespace() -> template + token
    else -> "$template $token"
}

@Composable
private fun FriendlyPlaceholderChips(
    periodLabel: String,
    nameLabel: String,
    onPeriod: () -> Unit,
    onName: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlaceholderInsertChip(label = periodLabel, onClick = onPeriod)
        PlaceholderInsertChip(label = nameLabel, onClick = onName)
    }
}

@Composable
private fun PlaceholderInsertChip(label: String, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Text(
        text = "+  $label",
        color = colors.accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.accent.copy(alpha = 0.09f))
            .border(1.dp, colors.accent.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun AppearanceSection(viewModel: MainViewModel, expandedInitially: Boolean) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current

    CollapsibleSettingsCard(
        title = t.t("settings.appearance.title"),
        subtitle = t.t("settings.appearance.subtitle"),
        icon = {
            ZettlBadge(R.drawable.zettl_appearance)
        },
        defaultExpanded = expandedInitially,
    ) {
        // Sprache
        SettingsFieldLabel(t.t("settings.language.header"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("de", "en").forEach { lang ->
                val selected = state.language == lang
                Text(
                    t.t("settings.language.$lang"),
                    color = if (selected) colors.accent else colors.textSecondary,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) colors.accent.copy(alpha = 0.1f) else colors.surfaceVariant)
                        .border(
                            1.dp,
                            if (selected) colors.accent else colors.border,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { viewModel.setLanguage(lang) }
                        .padding(vertical = 10.dp),
                )
            }
        }

        // Theme
        SettingsFieldLabel(t.t("settings.theme.title"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("light", "dark", "system").forEach { mode ->
                val selected = state.theme == mode
                Text(
                    t.t("settings.theme.$mode"),
                    color = if (selected) colors.accent else colors.textSecondary,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) colors.accent.copy(alpha = 0.1f) else colors.surfaceVariant)
                        .border(
                            1.dp,
                            if (selected) colors.accent else colors.border,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { viewModel.setTheme(mode) }
                        .padding(vertical = 10.dp),
                )
            }
        }

        SettingsToggleRow(
            title = t.t("settings.materialYou.title"),
            checked = state.materialYouEnabled,
            accent = colors.accent,
            onToggle = { viewModel.setMaterialYou(it) },
        )

        // Ohne Soll (einfacher Modus) gibt es keine vergessenen Arbeitstage
        if (state.userData?.simpleMode != true) {
            SettingsToggleRow(
                title = t.t("settings.missingDaysHint.title"),
                subtitle = t.t("settings.missingDaysHint.subtitle"),
                checked = state.missingDaysHintEnabled,
                accent = colors.accent,
                onToggle = { viewModel.setMissingDaysHintEnabled(it) },
            )
        }
    }
}

// ─── 8. Hausmasta ────────────────────────────────────────────

@Composable
private fun ExpertModeSection(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val expertTint = if (colors.isMaterialYou) colors.special else Palette.Amber600
    val context = LocalContext.current
    val expertMode = state.userData?.expertMode == true
    var showRecalcWarning by remember { mutableStateOf(false) }
    var showDemoWarning by remember { mutableStateOf(false) }

    if (showDemoWarning) {
        AppConfirmDialog(
            title = t.t("settings.data.demoWarning.title"),
            message = t.t(
                "settings.data.demoWarning.messageTemplate",
                "hint" to t.t("settings.data.demoWarning.withBackupHint"),
            ),
            confirmLabel = t.t("settings.data.demoWarning.confirm"),
            dismissLabel = t.t("common.cancel"),
            destructive = true,
            onDismiss = { showDemoWarning = false },
            onConfirm = {
                showDemoWarning = false
                Haptics.medium(context)
                viewModel.loadDemoData()
            },
        )
    }

    if (showRecalcWarning) {
        AppConfirmDialog(
            title = t.t("settings.appInfo.recalcModalTitle"),
            message = t.t("settings.appInfo.recalcModalMessage"),
            confirmLabel = t.t("settings.appInfo.recalc"),
            dismissLabel = t.t("common.cancel"),
            onDismiss = { showRecalcWarning = false },
            onConfirm = {
                showRecalcWarning = false
                viewModel.recalculateAllEntries()
            },
        )
    }

    AppCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsToggleRow(
                title = t.t("settings.expertMode.title"),
                subtitle = if (expertMode) t.t("settings.expertMode.on") else t.t("settings.expertMode.off"),
                checked = expertMode,
                accent = expertTint,
                icon = {
                    ZettlBadge(R.drawable.zettl_expert)
                },
                onToggle = { viewModel.setExpertMode(it) },
            )
            AnimatedVisibility(visible = expertMode) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        t.t("settings.expertMode.description"),
                        color = expertTint, fontSize = 12.sp,
                    )
                    ActionButton(label = t.t("settings.appInfo.recalc"), tint = expertTint) {
                        showRecalcWarning = true
                    }
                    ActionButton(label = t.t("settings.appInfo.demoData"), tint = expertTint) {
                        showDemoWarning = true
                    }
                }
            }
        }
    }
}

// ─── 9. App-Info & Danger Zone ───────────────────────────────

@Composable
private fun AppInfoSection(viewModel: MainViewModel) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    var showDeleteAll by remember { mutableStateOf(false) }
    var dangerExpanded by rememberSaveable { mutableStateOf(false) }

    if (showDeleteAll) {
        AppConfirmDialog(
            title = t.t("app.deleteAllTitle"),
            message = t.t("app.deleteAllMessage"),
            confirmLabel = t.t("common.delete"),
            dismissLabel = t.t("common.cancel"),
            onConfirm = { showDeleteAll = false; viewModel.deleteAllData() },
            onDismiss = { showDeleteAll = false },
            destructive = true,
        )
    }

    var showHelp by remember { mutableStateOf(false) }
    var showChangelog by remember { mutableStateOf(false) }
    if (showHelp) HelpSheet(onDismiss = { showHelp = false })
    if (showChangelog) ChangelogSheet(onDismiss = { showChangelog = false })

    val context = LocalContext.current
    fun openLink(url: String) {
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure { viewModel.showRawMessage(t.t("settings.appInfo.linkError")) }
    }
    fun openMail(email: String) {
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, Uri.parse("mailto:$email")))
        }.onFailure { viewModel.showRawMessage(t.t("settings.appInfo.mailError")) }
    }
    fun recommendApp() {
        val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "eStundnzettl")
            putExtra(
                android.content.Intent.EXTRA_TEXT,
                buildAppRecommendationText(t.t("settings.appInfo.recommendText")),
            )
        }
        runCatching {
            context.startActivity(
                android.content.Intent.createChooser(
                    sendIntent,
                    t.t("settings.appInfo.recommendChooser"),
                ),
            )
        }.onFailure { viewModel.showRawMessage(t.t("settings.appInfo.shareError")) }
    }

    // App & Informationen — Port von AppInfoSettings.tsx
    AppCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ZettlBadge(R.drawable.zettl_help)
                Text(t.t("settings.appInfo.sectionInfoTitle"), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            ActionButton(label = t.t("settings.appInfo.playStore"), tint = colors.accentStrong) {
                openLink(APP_PLAY_STORE_URL)
            }
            ActionButton(label = t.t("settings.appInfo.recommend"), tint = colors.positive) {
                recommendApp()
            }
            ActionButton(label = t.t("settings.appInfo.help"), tint = colors.info) {
                showHelp = true
            }
            ActionButton(label = t.t("settings.appInfo.changelog"), tint = colors.info, outlined = true) {
                showChangelog = true
            }
        }
    }

    // Über — Datenschutz, Website, GitHub, Rechtliches, Spenden
    AppCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ZettlBadge(R.drawable.zettl_web)
                Text(t.t("settings.appInfo.sectionAboutTitle"), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            ActionButton(label = t.t("settings.appInfo.privacy"), tint = colors.textSecondary, outlined = true) {
                openLink("https://d3rpapah0d3n.github.io/eStundnzettl/privacy.html")
            }
            ActionButton(label = t.t("settings.appInfo.website"), tint = colors.textSecondary, outlined = true) {
                openLink("https://kainer.co.at/projekte/estundnzettl/")
            }
            ActionButton(label = t.t("settings.appInfo.sourceCode"), tint = colors.textSecondary, outlined = true) {
                openLink("https://github.com/D3rPaPaH0d3n/eStundnzettl")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    ActionButton(label = t.t("settings.appInfo.imprint"), tint = colors.textMuted, outlined = true, small = true) {
                        openLink("https://d3rpapah0d3n.github.io/eStundnzettl/impressum.html")
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    ActionButton(label = t.t("settings.appInfo.license"), tint = colors.textMuted, outlined = true, small = true) {
                        openLink("https://github.com/D3rPaPaH0d3n/eStundnzettl/blob/main/LICENSE")
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    ActionButton(label = t.t("settings.appInfo.contact"), tint = colors.textMuted, outlined = true, small = true) {
                        openMail("project@kainer.co.at")
                    }
                }
            }
            ActionButton(label = "☕ " + t.t("settings.appInfo.donate"), tint = Palette.Amber600) {
                openLink("https://revolut.me/mkainer/pocket/QAt1Q0Ntsb")
            }
        }
    }

    // Gefahrenzone: bewusst kompakt und standardmäßig geschlossen. Die
    // destruktive Aktion wird erst nach dem Aufklappen angeboten.
    AppCard(
        containerColor = colors.danger.copy(alpha = if (colors.isDark) 0.075f else 0.025f),
        borderColor = colors.danger.copy(alpha = if (dangerExpanded) 0.26f else 0.16f),
        shadowElevation = 0.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { dangerExpanded = !dangerExpanded }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZettlBadge(R.drawable.zettl_warning)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        t.t("settings.appInfo.dangerTitle"),
                        color = colors.danger,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                    Text(
                        t.t("settings.appInfo.dangerHint"),
                        color = colors.textMuted,
                        fontSize = 11.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.danger.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.danger,
                        modifier = Modifier
                            .size(21.dp)
                            .rotate(if (dangerExpanded) 180f else 0f),
                    )
                }
            }
            AnimatedVisibility(visible = dangerExpanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        t.t("settings.appInfo.dangerBody"),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                    ActionButton(label = t.t("settings.appInfo.deleteAll"), tint = colors.danger) {
                        showDeleteAll = true
                    }
                }
            }
        }
    }

    // Footer: Version + Credits
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            t.t(
                "settings.appInfo.versionLabel",
                "version" to BuildConfig.VERSION_NAME,
            ),
            color = colors.textFaint, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        )
        Text(
            t.t("settings.appInfo.credits"),
            color = colors.textFaint.copy(alpha = 0.7f), fontSize = 10.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ─── Foto-Helfer (Port von processImage: max 1024px, JPEG 90 %) ──

internal fun uriToJpegDataUrl(context: android.content.Context, uri: Uri): String {
    val original: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        @Suppress("DEPRECATION")
        android.provider.MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
    }

    val maxDim = 1024
    val scale = minOf(
        maxDim.toFloat() / original.width,
        maxDim.toFloat() / original.height,
        1f,
    )
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            original,
            (original.width * scale).toInt(),
            (original.height * scale).toInt(),
            true,
        )
    } else original

    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
    val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    return "data:image/jpeg;base64,$base64"
}

internal fun dataUrlToBitmap(dataUrl: String): Bitmap? {
    val base64 = dataUrl.substringAfter("base64,", "")
    if (base64.isEmpty()) return null
    return runCatching {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}
