package com.estundnzettl.app.ui.onboarding

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.data.demoCount
import com.estundnzettl.app.UiMessageTone
import com.estundnzettl.app.OnboardingUiState
import com.estundnzettl.app.R
import com.estundnzettl.app.RestoreCandidate
import com.estundnzettl.app.data.formatTimestamp
import com.estundnzettl.app.ui.CalculationNoticeDialog
import com.estundnzettl.app.ui.StudioCredit
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette
import kotlinx.coroutines.launch

/** First launch only: select a recording mode or restore a real backup. */
@Composable
fun OnboardingScreen(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val ob = state.onboarding
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    androidx.activity.compose.BackHandler(enabled = ob.step != 0, onBack = viewModel::onboardingBack)
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding().padding(16.dp),
        contentAlignment = Alignment.Center) {
        androidx.compose.runtime.key(ob.step) {
            Column(Modifier.fillMaxWidth().shadow(24.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(colors.surface)
                .verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                when (ob.step) {
                    6 -> {
                        Text(t.t("onboarding.backup.titleRestore"), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        RestoreOptions(viewModel, ob)
                    }
                    7 -> SummaryStep(viewModel, ob)
                    else -> WelcomeStep(viewModel)
                }
                if (ob.step != 0) androidx.compose.material3.TextButton(onClick = viewModel::onboardingBack) { Text(t.t("common.back")) }
            }
        }
    }
}

// ─── Step 0: Welcome ─────────────────────────────────────────

private enum class StartChoice { EASY, PRO, RESTORE }
private const val NOTICE_SEEN = "calculation_notice_seen"

@Composable
private fun WelcomeStep(viewModel: MainViewModel) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("first_run", Context.MODE_PRIVATE) }
    var pending by rememberSaveable { mutableStateOf<StartChoice?>(null) }

    fun start(choice: StartChoice) = when (choice) {
        StartChoice.EASY -> viewModel.onboardingStartSimple()
        StartChoice.PRO -> viewModel.onboardingStartNew()
        StartChoice.RESTORE -> viewModel.onboardingStartRestore()
    }

    fun choose(choice: StartChoice) {
        if (prefs.getBoolean(NOTICE_SEEN, false)) start(choice) else pending = choice
    }

    pending?.let { choice ->
        CalculationNoticeDialog(
            onDismiss = { pending = null },
            onAcknowledge = {
                // Only remember the short notice locally, not consent or a claim to have read the details.
                prefs.edit { putBoolean(NOTICE_SEEN, true) }
                pending = null
                start(choice)
            },
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .shadow(12.dp, RoundedCornerShape(24.dp), spotColor = colors.accent)
                .clip(RoundedCornerShape(24.dp))
                .background(if (colors.isDark) colors.surface else Color.White)
                .size(96.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.app_logo),
                contentDescription = t.t("onboarding.welcome.logoAlt"),
                modifier = Modifier.size(80.dp),
            )
        }
        Text(t.t("onboarding.welcome.hello"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text(t.t("onboarding.welcome.glad"), color = colors.textSecondary, fontSize = 16.sp)
        WelcomeIntroText(t.t("onboarding.welcome.intro"))
        StudioCredit(firstLaunch = true)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            WelcomeBadge(Icons.Outlined.Smartphone, t.t("onboarding.welcome.badgeMobile"), Modifier.weight(1f))
            WelcomeBadge(Icons.Outlined.WifiOff, t.t("onboarding.welcome.badgeOffline"), Modifier.weight(1f))
            WelcomeBadge(Icons.Outlined.Lock, t.t("onboarding.welcome.badgePrivate"), Modifier.weight(1f))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WelcomeChoice(
            icon = R.drawable.zettl_recording,
            title = t.t("onboarding.welcome.simpleStart"),
            subtitle = t.t("onboarding.welcome.simpleStartHint"),
            iconTint = Color.White,
            filled = true,
        ) { choose(StartChoice.EASY) }
        WelcomeChoice(
            icon = R.drawable.zettl_calculation,
            title = t.t("onboarding.welcome.calculatedStart"),
            subtitle = t.t("onboarding.welcome.calculatedStartHint"),
            iconTint = colors.accent,
        ) { choose(StartChoice.PRO) }
        WelcomeChoice(
            icon = R.drawable.zettl_backup,
            title = t.t("onboarding.welcome.restore"),
            subtitle = null,
            iconTint = colors.textSecondary,
        ) { choose(StartChoice.RESTORE) }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(10.dp))
                .clickable { viewModel.openDemo() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                Icons.Outlined.Science, contentDescription = null,
                tint = colors.accent, modifier = Modifier.size(14.dp),
            )
            Text(
                t.t("onboarding.welcome.demo"),
                color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            )
        }
    }
}

/** Intro-Text mit hervorgehobenem <brand>-Markup wie im Original. */
@Composable
private fun WelcomeIntroText(raw: String) {
    val colors = LocalAppColors.current
    val text = buildAnnotatedString {
        val start = raw.indexOf("<brand>")
        val end = raw.indexOf("</brand>")
        if (start >= 0 && end > start) {
            append(raw.substring(0, start))
            withStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.Bold)) {
                append(raw.substring(start + "<brand>".length, end))
            }
            append(raw.substring(end + "</brand>".length))
        } else {
            append(raw.replace("<brand>", "").replace("</brand>", ""))
        }
    }
    Text(text, color = colors.textMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
}

@Composable
private fun WelcomeBadge(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (colors.isDark) colors.accent.copy(alpha = 0.12f) else Palette.Emerald50)
            .border(
                1.dp,
                if (colors.isDark) colors.accent.copy(alpha = 0.25f) else Palette.Emerald100,
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 6.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        Text(
            text,
            color = if (colors.isDark) Palette.Emerald400 else Palette.Emerald700,
            fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun WelcomeChoice(
    @androidx.annotation.DrawableRes icon: Int,
    title: String,
    subtitle: String?,
    iconTint: Color,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = if (subtitle != null) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = if (subtitle != null) Arrangement.spacedBy(12.dp) else Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (filled) colors.accentStrong else colors.surface)
            .border(
                2.dp,
                if (filled) Color.Transparent else colors.borderSubtle,
                RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = iconTint, modifier = Modifier.size(21.dp))
        Column {
            Text(
                title,
                color = if (filled) Color.White else colors.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = if (filled) 16.sp else 14.sp,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = if (filled) Color.White.copy(alpha = 0.85f) else colors.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** Restore-Quellen im Wiederherstellungs-Flow — GDrive/Nextcloud/Ordner/Datei. */
@Composable
private fun RestoreOptions(viewModel: MainViewModel, ob: OnboardingUiState) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsState()
    val nextcloud = state.nextcloud
    var ncPanelOpen by remember { mutableStateOf(false) }
    var ncUrl by remember { mutableStateOf("") }
    var ncRestoreRequested by remember { mutableStateOf(false) }

    // Login-Flow abgeschlossen → Backup direkt vom Server laden
    LaunchedEffect(nextcloud.connected) {
        if (nextcloud.connected && ncRestoreRequested) {
            ncRestoreRequested = false
            ncPanelOpen = false
            viewModel.onboardingNextcloudRestore()
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            viewModel.showRawMessage(
                t.t("onboarding.toast.folderCancelled"),
                UiMessageTone.WARNING,
            )
        } else {
            viewModel.restoreLocalBackupTree(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                }.onSuccess { text ->
                    if (text != null) viewModel.onboardingRestoreFromText(text)
                }.onFailure {
                    viewModel.showRawMessage(t.t("settings.toast.fileReadError"))
                }
            }
        }
    }

    // Mehrere Backups im Drive-Ordner → erst auswählen lassen. Die App
    // greift bewusst nicht selbst zu; ein Uraltstand sieht sonst genauso
    // aus wie ein frisches Backup.
    if (ob.restoreChoices.isNotEmpty()) {
        RestoreChoiceList(viewModel, ob.restoreChoices)
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RestoreSourceRow(
            icon = Icons.Outlined.Cloud,
            tint = Palette.Blue500,
            label = t.t("onboarding.backup.restoreFromGdrive"),
            enabled = !ob.restoreLoading,
            loading = ob.restoreLoading,
        ) { viewModel.onboardingGoogleDriveRestore() }

        RestoreSourceRow(
            icon = Icons.Outlined.Cloud,
            tint = Palette.Orange500,
            label = t.t("onboarding.backup.restoreFromNextcloud"),
            enabled = !ob.restoreLoading,
        ) {
            if (nextcloud.connected) {
                viewModel.onboardingNextcloudRestore()
            } else {
                ncPanelOpen = !ncPanelOpen
            }
        }

        if (ncPanelOpen && !nextcloud.connected) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (colors.isDark) Palette.Orange500.copy(alpha = 0.08f) else Palette.Orange50.copy(alpha = 0.5f))
                    .border(
                        1.dp,
                        if (colors.isDark) Palette.Orange500.copy(alpha = 0.4f) else Palette.Orange100,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
            ) {
                if (nextcloud.connecting) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    ) {
                        CircularProgressIndicator(
                            color = Palette.Orange500,
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            t.t("onboarding.backup.nextcloud.awaiting"),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            t.t("common.cancel"),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .clickable {
                                    ncRestoreRequested = false
                                    viewModel.cancelNextcloudConnect()
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = ncUrl,
                        onValueChange = { ncUrl = it },
                        placeholder = { Text(t.t("onboarding.backup.nextcloud.urlPlaceholder"), fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        t.t("onboarding.backup.nextcloud.connectButton"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Orange500)
                            .clickable {
                                val serverUrl = ncUrl.trim()
                                if (serverUrl.isNotEmpty()) {
                                    scope.launch {
                                        try {
                                            val loginUrl = viewModel.nextcloudInitiate(serverUrl)
                                            ncRestoreRequested = true
                                            CustomTabsIntent.Builder().build()
                                                .launchUrl(context, Uri.parse(loginUrl))
                                        } catch (e: Exception) {
                                            viewModel.showRawMessage(t.t(if (e is com.estundnzettl.app.data.NextcloudHttpsRequired) "settings.backup.toast.ncHttpsRequired" else "settings.backup.toast.nextcloudLoginFailed"))
                                        }
                                    }
                                }
                            }
                            .padding(vertical = 8.dp),
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RestoreGridCell(
                icon = Icons.Outlined.FolderOpen,
                tint = Palette.Yellow500,
                label = t.t("onboarding.backup.restoreFromFolder"),
                enabled = !ob.restoreLoading,
                modifier = Modifier.weight(1f),
            ) { folderLauncher.launch(null) }

            RestoreGridCell(
                icon = Icons.Outlined.Upload,
                tint = Palette.Purple500,
                label = t.t("onboarding.backup.restoreFromFile"),
                enabled = !ob.restoreLoading,
                modifier = Modifier.weight(1f),
            ) { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
        }
    }
}

/**
 * Auswahl unter mehreren Cloud-Backups. Bewusst schlank: Zeitstempel,
 * Anzahl Einträge, Profil ja/nein — genug, um den richtigen Stand zu
 * erkennen, ohne den Onboarding-Schritt zu überladen.
 */
@Composable
private fun RestoreChoiceList(
    viewModel: MainViewModel,
    choices: List<RestoreCandidate>,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            t.t("onboarding.restore.chooseTitle"),
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
        )
        Text(
            t.t("onboarding.restore.chooseHint"),
            color = colors.textMuted,
            fontSize = 12.sp,
        )

        choices.forEach { candidate ->
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                    .clickable { viewModel.onboardingPickRestore(candidate) }
                    .padding(12.dp),
            ) {
                Text(
                    restoreCandidateTimestamp(candidate) ?: t.t("onboarding.restore.noTimestamp"),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
                Text(
                    backupSummaryLine(candidate.entryCount, candidate.hasUserData),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
                Text(
                    if (candidate.isLegacyName) {
                        t.t("onboarding.restore.legacyName", "file" to candidate.fileName)
                    } else {
                        candidate.fileName
                    },
                    color = if (candidate.isLegacyName) Palette.Amber600 else colors.textFaint,
                    fontSize = 11.sp,
                )
            }
        }

        Text(
            t.t("common.cancel"),
            color = colors.textMuted,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { viewModel.onboardingDismissRestoreChoices() }
                .padding(vertical = 10.dp),
        )
    }
}

/** Drive-Änderungszeit, sonst der Zeitstempel aus dem Backup selbst. */
@Composable
private fun restoreCandidateTimestamp(
    candidate: RestoreCandidate,
): String? = formatTimestamp(candidate.modifiedTime)
    ?: formatTimestamp(candidate.analysis.timestamp)

/** "128 Einträge · Profil enthalten" — die kompakte Inhaltsangabe. */
@Composable
private fun backupSummaryLine(entryCount: Int, hasUserData: Boolean): String {
    val t = LocalI18n.current
    val entries = t.t("onboarding.restore.entries", "count" to entryCount)
    val profile = t.t(
        if (hasUserData) "onboarding.restore.profileYes" else "onboarding.restore.profileNo"
    )
    return "$entries · $profile"
}

/** Restore-Zeile in voller Breite (GDrive/Nextcloud). */
@Composable
private fun RestoreSourceRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    enabled: Boolean,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
    ) {
        Box(
            modifier = Modifier
                .shadow(2.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .padding(8.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    color = colors.textFaint,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
        }
        Text(label, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** Halbbreite Restore-Zelle (Ordner/Datei) im Zweier-Grid. */
@Composable
private fun RestoreGridCell(
    icon: ImageVector,
    tint: Color,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            label,
            color = colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

// ─── Step 7: Fertig ──────────────────────────────────────────

@Composable
private fun SummaryStep(viewModel: MainViewModel, ob: OnboardingUiState) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
    ) {
        Box(
            modifier = Modifier
                .shadow(12.dp, CircleShape, spotColor = Palette.Green500)
                .size(80.dp)
                .clip(CircleShape)
                .background(if (colors.isDark) Palette.Green500.copy(alpha = 0.2f) else Palette.Green100),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Check, contentDescription = null,
                tint = Palette.Green600, modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(t.t("onboarding.summary.title"), color = colors.textPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text(
            t.t("onboarding.summary.bodyRestore"),
            color = colors.textMuted, fontSize = 15.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        // Vor dem Bestätigen zeigen, was tatsächlich eingespielt wird —
        // sonst sieht ein Uraltstand wie ein vollständiges Backup aus.
        ob.restoreData?.let { restore ->
            Spacer(Modifier.height(8.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(
                    backupSummaryLine(restore.entryCount, restore.hasSettings),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
                if (restore.demoCount > 0) Text(t.t("demo.importHint", "count" to restore.demoCount),
                    color = colors.textMuted, fontSize = 13.sp)
                formatTimestamp(restore.timestamp)?.let { stamp ->
                    Text(stamp, color = colors.textMuted, fontSize = 11.sp)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            modifier = Modifier
                .fillMaxWidth()
                .shadow(10.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(if (colors.isDark) Color.White else Palette.Zinc900)
                .clickable { viewModel.onboardingFinish() }
                .padding(vertical = 16.dp),
        ) {
            Text(
                t.t("onboarding.summary.finishButton"),
                color = if (colors.isDark) Palette.Zinc900 else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
            Icon(
                Icons.Filled.PlayArrow, contentDescription = null,
                tint = if (colors.isDark) Palette.Zinc900 else Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
