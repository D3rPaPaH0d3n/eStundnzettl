package com.estundnzettl.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.FormUiState
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette
import com.estundnzettl.core.calc.intervalPauseMinutes
import com.estundnzettl.core.model.PauseInterval
import com.estundnzettl.core.calc.WorkCodes
import com.estundnzettl.core.calc.WorkCodeDraftResult
import com.estundnzettl.core.calc.isOvernightShift
import com.estundnzettl.core.calc.nextAvailableWorkCodeId
import com.estundnzettl.core.locale.holidays.toDateString
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale as JavaLocale

/** Eintragsformular für Arbeit, Fahrt, Abwesenheiten und Bereitschaft. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryFormScreen(
    form: FormUiState,
    userData: UserData?,
    workCodes: List<WorkCode>,
    uniqueProjects: List<String>,
    hasLastWorkEntry: Boolean,
    language: String,
    onUpdateForm: ((FormUiState) -> FormUiState) -> Unit,
    onSelectWorkType: () -> Unit,
    onSelectWorkCode: (Int) -> Unit,
    onUseLastEntry: () -> Unit,
    onDateChanged: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onAddWorkCode: (String, String) -> WorkCodeDraftResult,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val javaLocale = if (language == "en") JavaLocale.ENGLISH else JavaLocale.GERMAN

    val isSpecialType = form.entryType in listOf("vacation", "sick", "time_comp")
    val simpleMode = userData?.simpleMode == true
    val isOnCall = !simpleMode && form.entryType == EntryType.ON_CALL.wireName
    val showTimeInputs = form.entryType == "work" || form.entryType == "drive" ||
        (isSpecialType && form.specialManualMode)
    val isArrival = form.entryType == "work" && form.code == WorkCodes.ARRIVAL

    var activeDateField by remember { mutableStateOf<FormBoundary?>(null) }
    var activeTimeField by remember { mutableStateOf<FormBoundary?>(null) }
    var showPausePicker by remember { mutableStateOf(false) }
    var showCodeDialog by remember { mutableStateOf(false) }
    var quickAddOpen by remember { mutableStateOf(false) }
    var showSuggestions by remember { mutableStateOf(false) }
    var projectFocused by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val scrollAnchors = remember { ScrollAnchors() }
    val projectTopMarginPx = with(LocalDensity.current) { 8.dp.roundToPx() }

    // Projektfeld aktiv: Block ganz nach oben, damit die Vorschläge über
    // der Tastatur stehen. adjustResize verkleinert den Scrollbereich erst
    // mit der Tastatur-Animation — vorher reicht der Scrollweg nicht.
    LaunchedEffect(projectFocused) {
        if (!projectFocused) return@LaunchedEffect
        val content = scrollAnchors.content ?: return@LaunchedEffect
        val block = scrollAnchors.target ?: return@LaunchedEffect
        if (!content.isAttached || !block.isAttached) return@LaunchedEffect
        val top = (content.localPositionOf(block, Offset.Zero).y.toInt() - projectTopMarginPx).coerceAtLeast(0)
        withTimeoutOrNull(800) { snapshotFlow { scrollState.maxValue }.first { it >= top } }
        scrollState.animateScrollTo(top.coerceAtMost(scrollState.maxValue))
    }

    val currentCodeLabel = workCodes.firstOrNull { it.id == form.code }?.label
        ?: t.t("entryForm.codePlaceholder")

    val formDate = runCatching { LocalDate.parse(form.formDate) }.getOrDefault(LocalDate.now())
    val endDate = if (isOnCall) {
        runCatching { LocalDate.parse(form.endDate ?: form.formDate) }.getOrDefault(formDate)
    } else formDate

    // ─── Picker-Dialoge ──────────────────────────────────────

    activeDateField?.let { field ->
        WeekendDatePickerDialog(
            initialDate = if (field == FormBoundary.END) endDate else formDate,
            locale = javaLocale,
            onConfirm = { date ->
                if (field == FormBoundary.END) onUpdateForm { it.copy(endDate = date.toDateString()) }
                else onDateChanged(date.toDateString())
                activeDateField = null
            },
            onDismiss = { activeDateField = null },
        )
    }

    activeTimeField?.let { field ->
        val isStart = field == FormBoundary.START
        // Material3-Uhr wie die Original-App (Material3TimePickerActivity)
        AppTimePickerDialog(
            title = if (isStart) t.t("entryForm.startTime") else t.t("entryForm.endTime"),
            initial = if (isStart) form.startTime else form.endTime,
            onConfirm = { value ->
                onUpdateForm { f ->
                    if (isStart) f.copy(startTime = value) else f.copy(endTime = value)
                }
                activeTimeField = null
            },
            onDismiss = { activeTimeField = null },
        )
    }

    if (showPausePicker) {
        // Pausendauer als HH:MM in der M3-Uhr mit orangem Akzent (wie Original)
        val pauseMinutes = (intervalPauseMinutes(form.startTime, form.endTime, form.pauseIntervals)
            ?.takeIf { it > 0 } ?: form.pauseDuration.takeIf { it > 0 } ?: 30)
        AppTimePickerDialog(
            title = t.t("entryForm.pause"),
            initial = "%02d:%02d".format(pauseMinutes / 60, pauseMinutes % 60),
            orangeAccent = true,
            onConfirm = { value ->
                val (h, m) = value.split(":").map { it.toInt() }
                onUpdateForm { it.copy(pauseDuration = h * 60 + m, pauseIntervals = emptyList()) }
                showPausePicker = false
            },
            onDismiss = { showPausePicker = false },
        )
    }

    if (showCodeDialog) {
        WorkCodeSelectionDialog(
            workCodes = workCodes,
            selectedId = form.code,
            onSelect = { id ->
                onSelectWorkCode(id)
                showCodeDialog = false
            },
            onDismiss = { showCodeDialog = false },
        )
    }

    if (quickAddOpen) {
        WorkCodeEditorDialog(
            title = t.t("workCodes.addTitle"),
            initialNumber = nextAvailableWorkCodeId(workCodes).toString(),
            numberEditable = true,
            onSave = onAddWorkCode,
            onSaved = { code ->
                onSelectWorkCode(code.id)
                quickAddOpen = false
            },
            onDismiss = { quickAddOpen = false },
        )
    }

    // ─── Formular ────────────────────────────────────────────

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .onGloballyPositioned { scrollAnchors.content = it }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, if (isOnCall) Alignment.CenterVertically else Alignment.Bottom),
    ) {
        // Datums-Header
        if (!isOnCall) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = formDate.dayOfWeek.getDisplayName(TextStyle.FULL, javaLocale)
                    .replaceFirstChar { it.uppercase(javaLocale) },
                color = colors.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                text = "%02d. %s %d".format(
                    formDate.dayOfMonth,
                    formDate.month.getDisplayName(TextStyle.FULL_STANDALONE, javaLocale),
                    formDate.year,
                ),
                color = colors.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        AppCard {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Kopfzeile: Label + "Wie zuletzt"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, t.t("header.backToOverview"),
                            tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        if (form.editingEntry != null) FieldLabel(t.t("header.editEntryTitle"))
                        FieldLabel(t.t(if (simpleMode) "entryForm.types.work" else "entryForm.entryTypeLabel"))
                    }
                    if (form.entryType == "work" && !isArrival && hasLastWorkEntry) {
                        Text(
                            text = "✨ " + t.t("entryForm.asLast"),
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.accent.copy(alpha = 0.1f))
                                .clickable(onClick = onUseLastEntry)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                // Easy has a single entry type; keep the familiar time and pause fields.
                if (!simpleMode) EntryTypePicker(
                    type = if (isArrival) "drive" else form.entryType,
                    allowOnCall = !form.isLiveEntry,
                    onWork = onSelectWorkType,
                    onDrive = {
                        onUpdateForm { it.copy(entryType = "drive", code = WorkCodes.DRIVE, pauseDuration = 0, pauseIntervals = emptyList()) }
                    },
                    onOther = { type -> onUpdateForm { it.copy(entryType = type.wireName) } },
                )

                // Frei: kein Zeitausgleich, nur "bewusst nicht gearbeitet"
                if (form.entryType == "day_off") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceVariant.copy(alpha = 0.6f))
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(12.dp),
                    ) {
                        Text(
                            t.t("entryForm.dayOff.title"),
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                        Text(t.t("entryForm.dayOff.message"), color = colors.textSecondary, fontSize = 14.sp)
                    }
                }

                // Fahrt-Untertyp: An/Abreise vs Fahrzeit
                if (form.entryType == "drive" || isArrival) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SubtypeButton(
                            label = t.t("entryForm.driveSubtype.arrival"),
                            badge = t.t("entryForm.driveSubtype.arrivalBadge"),
                            selected = isArrival,
                            modifier = Modifier.weight(1f),
                        ) {
                            onUpdateForm {
                                it.copy(entryType = "work", code = WorkCodes.ARRIVAL, pauseDuration = 0, pauseIntervals = emptyList(), project = "")
                            }
                        }
                        SubtypeButton(
                            label = t.t("entryForm.driveSubtype.driveTime"),
                            badge = t.t("entryForm.driveSubtype.driveTimeBadge"),
                            selected = form.entryType == "drive" && form.code == WorkCodes.DRIVE,
                            modifier = Modifier.weight(1f),
                        ) {
                            onUpdateForm {
                                it.copy(entryType = "drive", code = WorkCodes.DRIVE, pauseDuration = 0, pauseIntervals = emptyList(), project = "")
                            }
                        }
                    }
                }

                // Sondertypen: Hinweis + Auto/Manuell-Umschalter
                if (isSpecialType) {
                    if (!simpleMode && !form.specialManualMode) {
                        val tint = when (form.entryType) {
                            "sick" -> colors.danger
                            "vacation" -> colors.info
                            else -> colors.special
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(tint.copy(alpha = 0.08f))
                                .border(1.dp, tint.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                .padding(12.dp),
                        ) {
                            Text(
                                t.t("entryForm.autoCalc.title"),
                                color = tint,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                            )
                            Text(
                                t.t(
                                    "entryForm.autoCalc.message",
                                    "type" to when (form.entryType) {
                                        "vacation" -> t.t("entryForm.autoCalc.vacationType")
                                        "sick" -> t.t("entryForm.autoCalc.sickType")
                                        else -> t.t("entryForm.autoCalc.timeCompType")
                                    },
                                ),
                                color = tint,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    if (!simpleMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceVariant)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TypeSegment(t.t("entryForm.mode.auto"), !form.specialManualMode, colors.textPrimary, Modifier.weight(1f)) {
                                onUpdateForm { it.copy(specialManualMode = false) }
                            }
                            TypeSegment(t.t("entryForm.mode.manual"), form.specialManualMode, colors.textPrimary, Modifier.weight(1f)) {
                                onUpdateForm { it.copy(specialManualMode = true) }
                            }
                        }
                    }
                }

                if (isOnCall) {
                    OnCallBoundary(
                        label = t.t("entryForm.from"), date = formDate.formLabel(javaLocale), time = form.startTime,
                        onPickDate = { activeDateField = FormBoundary.START },
                        onPickTime = { activeTimeField = FormBoundary.START },
                    )
                    OnCallBoundary(
                        label = t.t("entryForm.to"), date = endDate.formLabel(javaLocale), time = form.endTime,
                        onPickDate = { activeDateField = FormBoundary.END },
                        onPickTime = { activeTimeField = FormBoundary.END },
                    )
                } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FieldLabel(t.t("entryForm.date"))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StepperButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft) {
                            onDateChanged(formDate.minusDays(1).toDateString())
                        }
                        InputButton(
                            value = formDate.formLabel(javaLocale),
                            icon = { Icon(Icons.Filled.CalendarMonth, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.weight(1f),
                        ) { activeDateField = FormBoundary.START }
                        StepperButton(Icons.AutoMirrored.Filled.KeyboardArrowRight) {
                            onDateChanged(formDate.plusDays(1).toDateString())
                        }
                    }
                }

                if (showTimeInputs) {
                    // Start / Ende
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FieldLabel(t.t("entryForm.start"))
                            InputButton(
                                value = form.startTime,
                                icon = { Icon(Icons.Filled.Schedule, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                            ) { activeTimeField = FormBoundary.START }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                FieldLabel(t.t("entryForm.end"))
                                if (isOvernightShift(form.startTime, form.endTime)) {
                                    Text(
                                        t.t("entryForm.nextDay").uppercase(),
                                        color = Palette.Amber600,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            InputButton(
                                value = form.endTime,
                                icon = { Icon(Icons.Filled.Schedule, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                            ) { activeTimeField = FormBoundary.END }
                        }
                    }

                    // Pause
                    if (form.entryType == "work" && !isArrival) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FieldLabel(t.t("entryForm.pause"))
                            PauseOptions(
                                form = form,
                                language = language,
                                onDuration = { minutes -> onUpdateForm { it.copy(pauseDuration = minutes, pauseIntervals = emptyList()) } },
                                onCustomDuration = { showPausePicker = true },
                                onChange = { ranges -> onUpdateForm { it.copy(pauseDuration = 0, pauseIntervals = ranges) } },
                            )
                        }
                    }

                    // Tätigkeit
                    if (!simpleMode && form.entryType == "work" && !isArrival) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FieldLabel(t.t("entryForm.activity"))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { quickAddOpen = !quickAddOpen },
                                ) {
                                    Icon(Icons.Filled.Add, null, tint = colors.textFaint, modifier = Modifier.size(12.dp))
                                    Text(t.t("entryForm.newActivity"), color = colors.textFaint, fontSize = 12.sp)
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                InputButton(
                                    value = currentCodeLabel,
                                    icon = { Icon(Icons.AutoMirrored.Filled.List, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.weight(1f),
                                    centered = false,
                                    maxLines = 1,
                                ) { showCodeDialog = true }
                                val overnightLabel = t.t("entryForm.overnight.title")
                                Switch(
                                    checked = form.overnight,
                                    onCheckedChange = { checked -> onUpdateForm { it.copy(overnight = checked) } },
                                    thumbContent = { Icon(Icons.Outlined.Hotel, null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = overnightLabel },
                                )
                            }
                        }
                    }

                    // Projekt / Strecke
                    if (form.entryType == "work" || form.entryType == "drive") {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.onGloballyPositioned { scrollAnchors.target = it },
                        ) {
                            FieldLabel(
                                if (form.entryType == "drive" || isArrival) {
                                    t.t("entryForm.distanceOrNote")
                                } else {
                                    t.t("entryForm.project")
                                }
                            )
                            OutlinedTextField(
                                value = form.project,
                                onValueChange = { value ->
                                    onUpdateForm { it.copy(project = value) }
                                    showSuggestions = true
                                },
                                placeholder = { Text(t.t("entryForm.projectPlaceholder")) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions.Default,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { focus ->
                                        projectFocused = focus.isFocused
                                        if (focus.isFocused && form.entryType == "work" && !isArrival) {
                                            showSuggestions = true
                                        }
                                    },
                            )

                            val suggestions = remember(form.project, uniqueProjects, form.entryType, isArrival) {
                                if (form.entryType != "work" || isArrival) emptyList()
                                else uniqueProjects.filter {
                                    (form.project.isBlank() || it.contains(form.project.trim(), ignoreCase = true)) &&
                                        !it.equals(form.project.trim(), ignoreCase = true)
                                }
                            }
                            AnimatedVisibility(visible = showSuggestions && suggestions.isNotEmpty()) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 240.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.surface)
                                        .border(1.dp, colors.border, RoundedCornerShape(12.dp)),
                                ) {
                                    item {
                                        Text(
                                            t.t("entryForm.knownProjects").uppercase(),
                                            color = colors.textFaint,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                    items(suggestions, key = { it.lowercase() }) { suggestion ->
                                        Text(
                                            suggestion,
                                            color = colors.textSecondary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onUpdateForm { it.copy(project = suggestion) }
                                                    showSuggestions = false
                                                }
                                                .padding(horizontal = 16.dp, vertical = 12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Aktionen
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        t.t("common.cancel"),
                        color = colors.textMuted,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceVariant)
                            .clickable(onClick = onCancel)
                            .padding(vertical = 14.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(2f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (colors.isDark) Palette.Emerald600 else Palette.Zinc900)
                            .clickable {
                                Haptics.medium(context)
                                onSave()
                            }
                            .padding(vertical = 14.dp),
                    ) {
                        Icon(Icons.Filled.Save, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(t.t("common.save"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ─── Bausteine ───────────────────────────────────────────────

@Composable
private fun FieldLabel(text: String) {
    val colors = LocalAppColors.current
    Text(
        text = text.uppercase(),
        color = colors.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
    )
}

private enum class FormBoundary { START, END }

private fun LocalDate.formLabel(locale: JavaLocale) = "%s, %02d.%02d.%d".format(
    dayOfWeek.getDisplayName(TextStyle.SHORT, locale), dayOfMonth, monthValue, year,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnCallBoundary(
    label: String,
    date: String,
    time: String,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(label)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (maxWidth >= 288.dp * LocalDensity.current.fontScale) 2 else 1,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InputButton(
                    value = date,
                    icon = { Icon(Icons.Filled.CalendarMonth, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1.6f),
                    onClick = onPickDate,
                )
                InputButton(
                    value = time,
                    icon = { Icon(Icons.Filled.Schedule, null, tint = colors.textFaint, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f),
                    onClick = onPickTime,
                )
            }
        }
    }
}

@Composable
private fun SubtypeButton(
    label: String,
    badge: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val tint = colors.accent
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) tint.copy(alpha = 0.12f) else colors.surface)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) tint else colors.border,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            label,
            color = if (selected) tint else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            badge.uppercase(),
            color = if (selected) tint else colors.textMuted,
            fontSize = 10.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant)
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun InputButton(
    value: String,
    icon: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    centered: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (colors.isDark) colors.surfaceVariant else colors.surface)
            .border(1.dp, if (colors.isDark) colors.border else Palette.Zinc300, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Text(
            value,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = maxLines,
            modifier = Modifier.weight(1f),
        )
        icon?.invoke()
    }
}

@Composable
private fun PauseButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    withChevron: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.08f) else colors.surface)
            .border(
                1.dp,
                if (selected) colors.accent else colors.border,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.accent else colors.textMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (withChevron) {
            // Duration menu affordance.
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = if (selected) colors.accent else colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The first confirmed interval replaces duration mode. Cancelling either clock changes nothing. */
@Composable
private fun PauseOptions(
    form: FormUiState,
    language: String,
    onDuration: (Int) -> Unit,
    onCustomDuration: () -> Unit,
    onChange: (List<PauseInterval>) -> Unit,
) {
    val t = LocalI18n.current
    val colors = LocalAppColors.current
    val ranges = form.pauseIntervals
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var from by remember { mutableStateOf<String?>(null) }
    var durationMenu by remember { mutableStateOf(false) }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PauseButton(t.t("entryForm.noPause"), ranges.isEmpty() && form.pauseDuration == 0, Modifier.weight(1f)) {
            onDuration(0)
        }
        PauseButton(rangeModeLabel(language), ranges.isNotEmpty(), Modifier.weight(1f)) {
            editIndex = ranges.size
        }
        Box(modifier = Modifier.weight(1f)) {
            val durationLabel = if (form.pauseDuration > 0) t.t("entryForm.pauseMinutes", "minutes" to form.pauseDuration)
                else t.t("entryForm.pauseDuration")
            PauseButton(durationLabel, form.pauseDuration > 0, Modifier.fillMaxWidth(), withChevron = true) {
                durationMenu = true
            }
            DropdownMenu(expanded = durationMenu, onDismissRequest = { durationMenu = false }) {
                for (minutes in listOf(15, 30, 45, 60)) {
                    DropdownMenuItem(text = { Text(t.t("entryForm.pauseMinutes", "minutes" to minutes)) }, onClick = {
                        durationMenu = false
                        onDuration(minutes)
                    })
                }
                DropdownMenuItem(text = { Text(customDurationLabel(language)) }, onClick = {
                    durationMenu = false
                    onCustomDuration()
                })
            }
        }
    }
    fun close() { editIndex = null; from = null }
    editIndex?.let { index ->
        val existing = ranges.getOrNull(index)
        val start = from
        if (start == null) {
            AppTimePickerDialog(
                title = t.t("entryForm.pauseFrom"), orangeAccent = true,
                initial = existing?.start ?: ranges.lastOrNull()?.end ?: form.startTime,
                onConfirm = { from = it }, onDismiss = { close() },
            )
        } else {
            AppTimePickerDialog(
                title = t.t("entryForm.pauseTo"), orangeAccent = true, initial = existing?.end ?: start,
                onConfirm = { end ->
                    val interval = PauseInterval(start, end)
                    onChange(if (existing == null) ranges + interval else ranges.mapIndexed { i, r -> if (i == index) interval else r })
                    close()
                }, onDismiss = { close() },
            )
        }
    }
    ranges.forEachIndexed { index, range ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            PauseButton(label = "${range.start} – ${range.end}", selected = true, modifier = Modifier.weight(1f)) {
                editIndex = index
            }
            IconButton(onClick = { onChange(ranges.filterIndexed { i, _ -> i != index }) }) {
                Icon(Icons.Filled.Delete, t.t("entryForm.removePause") + " ${range.start} – ${range.end}", tint = colors.textMuted)
            }
        }
    }
    if (ranges.isNotEmpty()) {
        val total = intervalPauseMinutes(form.startTime, form.endTime, ranges)
        Text(if (total == null) t.t("entryForm.invalidPause") else t.t("entryForm.pauseTotal", "minutes" to total),
            color = if (total == null) colors.danger else colors.textSecondary)
        PauseButton(label = t.t("entryForm.addPauseRange"), selected = false, modifier = Modifier.fillMaxWidth()) {
            editIndex = ranges.size
        }
    }
}

private fun rangeModeLabel(language: String) = if (language == "en") "From–to" else "Von–Bis"
private fun customDurationLabel(language: String) = if (language == "en") "Custom…" else "Andere Dauer…"

/** Layout-Anker fürs gezielte Scrollen — bewusst kein State, ändert nichts an der Anzeige. */
private class ScrollAnchors {
    var content: LayoutCoordinates? = null
    var target: LayoutCoordinates? = null
}
