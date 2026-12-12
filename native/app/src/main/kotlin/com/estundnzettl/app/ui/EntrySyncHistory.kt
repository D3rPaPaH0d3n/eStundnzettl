package com.estundnzettl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.data.sync.SyncHistoryItem
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.core.model.WorkCode
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun EntrySyncHistoryButton(unread: Boolean, onOpen: () -> Unit) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    IconButton(onClick = onOpen) {
        Box {
            Icon(
                Icons.Outlined.History,
                contentDescription = t.t(if (unread) "entrySync.historyUnread" else "entrySync.history"),
                tint = colors.textMuted,
            )
            if (unread) Box(Modifier.align(Alignment.TopEnd).size(8.dp).background(colors.accentStrong, CircleShape))
        }
    }
}

@Composable
internal fun EntrySyncConflictButton(onInspect: () -> Unit) {
    TextButton(onClick = onInspect) {
        Icon(Icons.Outlined.Difference, null, modifier = Modifier.size(16.dp))
        Text(LocalI18n.current.t("entrySync.compare"), modifier = Modifier.padding(start = 4.dp), fontSize = 12.sp)
    }
}

/** A dialog only opened by the user. Viewing an entry never chooses a version for them. */
@Composable
internal fun EntrySyncHistoryDialog(
    items: List<SyncHistoryItem>,
    inspectEntry: Long?,
    canResolve: Boolean,
    syncStatus: String,
    onInspect: (Long) -> Unit,
    onShowAll: () -> Unit,
    onResolve: (Long, String) -> Unit,
    onDismiss: () -> Unit,
    workCodes: List<WorkCode> = emptyList(),
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val workCodeLabels = remember(workCodes) { workCodes.associate { it.id to it.label } }
    val timestampFormat = remember(t.language) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag(t.language))
    }
    var reviewKey by remember { mutableStateOf<String?>(null) }
    AppFullScreenDialog(
        title = t.t(if (inspectEntry == null) "entrySync.history" else "entrySync.compare"),
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            if (inspectEntry == null) {
                if (items.isEmpty()) Text(t.t("entrySync.empty"), color = colors.textMuted)
                LazyColumn {
                    items(items) { event ->
                        val history = remember(event) { event.historyCards() }
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (event.timestamp > 0) Text(timestampFormat.format(Date(event.timestamp)), color = colors.textMuted, fontSize = 12.sp)
                            Text(history.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            history.cards.forEach { HistoryEntryCard(it, workCodeLabels) }
                            if (event.alternatives.isNotEmpty()) {
                                EntrySyncConflictButton { reviewKey = event.alternatives.keys.first(); onInspect(event.entryId) }
                            }
                        }
                        HorizontalDivider(color = colors.borderSubtle)
                    }
                }
            } else {
                val reviews = items.filter { it.entryId == inspectEntry && it.alternatives.isNotEmpty() }
                val conflict = reviews.firstOrNull { reviewKey in it.alternatives.keys } ?: reviews.firstOrNull()
                TextButton(onClick = onShowAll) { Text(t.t("entrySync.allHistory")) }
                if (conflict == null) {
                    Text(t.t("entrySync.noConflict"), color = colors.textMuted)
                } else {
                    if (reviews.size > 1) TextButton(onClick = {
                        reviewKey = reviews[(reviews.indexOf(conflict) + 1) % reviews.size].alternatives.keys.first()
                    }) { Text(t.t("entrySync.nextComparison") + " (${reviews.indexOf(conflict) + 1}/${reviews.size})") }
                    val history = remember(conflict) { conflict.historyCards() }
                    var selected by remember(conflict.entryId, conflict.alternatives, canResolve) { mutableStateOf<String?>(null) }
                    var attempted by remember(conflict.entryId, conflict.alternatives, canResolve) { mutableStateOf(false) }
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            Text(history.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            val hint = when {
                                !canResolve -> "entrySync.pausedConflict"
                                conflict.alternatives.keys.any { it.startsWith("overlap:") } -> "entrySync.chooseOverlap"
                                else -> "entrySync.choose"
                            }
                            Text(t.t(hint), color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
                        }
                        items(history.choices.entries.toList(), key = { it.key }) { (version, snapshot) ->
                            Row(
                                Modifier.fillMaxWidth().selectable(
                                    selected = selected == version,
                                    role = Role.RadioButton,
                                    enabled = canResolve,
                                    onClick = { attempted = false; selected = version },
                                ).padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected == version, enabled = canResolve, onClick = null)
                                HistoryEntryCard(snapshot, workCodeLabels)
                            }
                        }
                    }
                    if (attempted && syncStatus == "error") {
                        Text(t.t("entrySync.resolveError"), color = colors.textSecondary)
                    }
                    Button(
                        enabled = canResolve && selected?.let { it in conflict.alternatives } == true,
                        onClick = { selected?.let { version -> attempted = true; selected = null; onResolve(conflict.entryId, version) } },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) { Text(t.t("entrySync.keep")) }
                }
            }
        }
    }
}
