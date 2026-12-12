package com.estundnzettl.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.estundnzettl.app.MainViewModel
import com.estundnzettl.app.data.db.DemoItem
import com.estundnzettl.app.data.db.DemoReview
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n

/** An optional recovery tool inside Backup & Export, not a dashboard prompt. */
@Composable
internal fun LegacyEntriesButton(viewModel: MainViewModel) {
    val available by viewModel.legacyEntriesAvailable.collectAsStateWithLifecycle(initialValue = false)
    if (!available) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(LocalI18n.current.t("demo.manage"), color = LocalAppColors.current.accentStrong)
    }
    if (open) {
        val items by viewModel.legacyEntryDetails.collectAsStateWithLifecycle(initialValue = emptyList())
        if (items.isEmpty()) return
        val originals by produceState<Map<Long, String>?>(null, viewModel, items.map { it.review.fingerprint }) {
            value = null
            value = viewModel.preSyncFingerprints()
        }
        DemoReviewDialog(items, viewModel::reviewDemo, originals) { open = false }
    }
}

@Composable
internal fun DemoReviewDialog(
    rows: List<DemoItem>, decide: (List<DemoReview>, Boolean) -> Unit,
    originals: Map<Long, String>? = null, close: () -> Unit,
) {
    val t = LocalI18n.current
    var selected by remember { mutableStateOf<List<DemoReview>>(emptyList()) }
    var real by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close, title = { Text(t.t("demo.manage")) },
        text = {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(t.t("demo.reviewHint")) }
                items(rows, key = { it.entry.id }) { row ->
                    Column {
                        val note = buildList {
                            add(t.t(if (row.review.state == DemoReview.REAL) "demo.real" else "demo.separate"))
                            if (row.hasFiles) add(t.t("dashboard.documentsLabel"))
                            if (originals != null) add(t.t(when (originals[row.entry.id]) {
                                null -> "demo.notInCopy"
                                row.review.fingerprint -> "demo.inCopy"
                                else -> "demo.changedSinceCopy"
                            }))
                        }.joinToString(" · ")
                        HistoryEntryCard(HistorySnapshot(row.entry.toDomain(), note), emptyMap())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            if (row.review.state == DemoReview.REAL) TextButton(
                                onClick = { selected = listOf(row.review); real = false }, modifier = Modifier.weight(1f),
                            ) { Text(t.t("demo.separateAction")) }
                            if (row.review.state != DemoReview.REAL) TextButton(
                                onClick = { selected = listOf(row.review); real = true }, modifier = Modifier.weight(1f),
                            ) { Text(t.t("demo.realAction")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(t.t("common.close")) } },
    )
    if (selected.isNotEmpty()) AppConfirmDialog(
        title = t.t(if (real) "demo.realAction" else "demo.separateAction"),
        message = if (real) t.t("demo.confirmReal") else t.t("demo.confirmSeparate", "count" to selected.size),
        confirmLabel = t.t(if (real) "demo.realAction" else "demo.separateAction"),
        dismissLabel = t.t("common.cancel"), onDismiss = { selected = emptyList() },
        onConfirm = { decide(selected, real); selected = emptyList() },
    )
}
