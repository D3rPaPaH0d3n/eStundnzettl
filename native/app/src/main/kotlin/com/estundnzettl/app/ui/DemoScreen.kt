package com.estundnzettl.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.DemoSession
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import java.time.LocalDate

/** Only an exit callback crosses the guest boundary. Never route through the real MainScreen. */
@Composable
internal fun DemoScreen(session: DemoSession, language: String, leave: () -> Unit) {
    val t = LocalI18n.current
    val colors = LocalAppColors.current
    val data = remember(session, session.month, session.entries) { session.dashboard() }
    val form = session.form
    var notice by remember { mutableStateOf<String?>(null) }
    BackHandler { if (form == null) leave() else session.form = null }
    Column(Modifier.fillMaxSize().background(colors.surface).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(colors.accent.copy(alpha = .1f)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(t.t("demo.banner"), color = colors.textPrimary, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = leave) { Text(t.t("demo.exit")) }
        }
        if (form != null) {
            EntryFormScreen(
                form = form, userData = session.user, workCodes = session.codes, uniqueProjects = data.uniqueProjects,
                hasLastWorkEntry = false, language = language, onUpdateForm = session::update,
                onSelectWorkType = { session.update { it.copy(entryType = "work", code = 1) } },
                onSelectWorkCode = { code -> session.update { it.copy(code = code, codeIsAutomatic = false) } },
                onUseLastEntry = {}, onDateChanged = { date -> session.update { it.copy(formDate = date) } },
                onSave = { notice = session.save() }, onCancel = { session.form = null }, onAddWorkCode = session::addCode,
            )
        } else Box(Modifier.fillMaxSize()) {
            DashboardScreen(
                currentMonth = session.month, appData = data, userData = session.user, workCodes = session.codes,
                locale = session.locale, calculationConfig = session.config, language = language,
                onChangeMonth = { session.month = session.month.plusMonths(it) }, onSetMonth = { session.month = it },
                onEditEntry = session::edit, onDeleteEntry = session::delete, onAddEntryForDate = session::add,
                onManageAttachments = { notice = "demo.explain" }, oldestFirst = session.oldestFirst,
                onSetOldestFirst = { session.oldestFirst = it },
            )
            FloatingActionButton(onClick = { session.add(LocalDate.now()) }, containerColor = colors.accent,
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)) {
                Icon(Icons.Default.Add, contentDescription = t.t("demo.add"))
            }
        }
    }
    notice?.let { key -> AlertDialog(onDismissRequest = { notice = null }, text = { Text(t.t(key)) },
        confirmButton = { TextButton(onClick = { notice = null }) { Text(t.t("common.close")) } }) }
}
