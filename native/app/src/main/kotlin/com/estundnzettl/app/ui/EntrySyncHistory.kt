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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.data.sync.SyncHistoryItem
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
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

/** A sheet only opened by the user. Viewing an entry never chooses a version for them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntrySyncHistorySheet(
    items: List<SyncHistoryItem>,
    inspectEntry: Long?,
    canResolve: Boolean,
    syncStatus: String,
    onInspect: (Long) -> Unit,
    onShowAll: () -> Unit,
    onResolve: (Long, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val timestampFormat = remember(t.language) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag(t.language))
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.t(if (inspectEntry == null) "entrySync.history" else "entrySync.compare"),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, t.t("common.close"), tint = colors.textMuted) }
            }
            if (inspectEntry == null) {
                if (items.isEmpty()) Text(t.t("entrySync.empty"), color = colors.textMuted)
                LazyColumn {
                    items(items) { event ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                            if (event.timestamp > 0) Text(timestampFormat.format(Date(event.timestamp)), color = colors.textMuted, fontSize = 12.sp)
                            Text(event.summary, color = colors.textPrimary)
                            if (event.alternatives.isNotEmpty()) {
                                EntrySyncConflictButton { onInspect(event.entryId) }
                            }
                        }
                        HorizontalDivider(color = colors.borderSubtle)
                    }
                }
            } else {
                val conflict = items.firstOrNull { it.entryId == inspectEntry && it.alternatives.isNotEmpty() }
                TextButton(onClick = onShowAll) { Text(t.t("entrySync.allHistory")) }
                if (conflict == null) {
                    Text(t.t("entrySync.noConflict"), color = colors.textMuted)
                } else {
                    var selected by remember(conflict.entryId, conflict.alternatives) { mutableStateOf<String?>(null) }
                    var attempted by remember(conflict.entryId, conflict.alternatives) { mutableStateOf(false) }
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            Text(conflict.summary, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(t.t(if (canResolve) "entrySync.choose" else "entrySync.pausedConflict"), color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
                        }
                        items(conflict.alternatives.entries.toList(), key = { it.key }) { (version, label) ->
                            Row(
                                Modifier.fillMaxWidth().selectable(
                                    selected = selected == version,
                                    role = Role.RadioButton,
                                    enabled = canResolve,
                                    onClick = { attempted = false; selected = version },
                                ).padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected == version, enabled = canResolve, onClick = null)
                                Text(label, color = colors.textPrimary)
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
