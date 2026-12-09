package com.estundnzettl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * iOS-artige Wheel-Picker — Port von TimePickerDrawer.tsx und
 * DecimalDurationPicker.tsx: 5 sichtbare Zeilen, Snap mit Schwung,
 * Skalierung/Transparenz nach Abstand zur Mitte, Haptik-Tick beim
 * Überstreichen eines Werts, Highlight-Band.
 */

private val ITEM_H = 56.dp
private const val VISIBLE = 5

/** Eine Wheel-Spalte über einer Ganzzahlen-Liste. */
@Composable
private fun WheelColumn(
    items: List<Int>,
    initial: Int,
    accentSelected: Boolean,
    itemHeight: Dp,
    modifier: Modifier = Modifier,
    format: (Int) -> String = { it.toString().padStart(2, '0') },
    onCentered: (Int) -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val initialIndex = items.indexOf(initial).coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val itemHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) { itemHeight.toPx() }

    // Index des Elements in der Mitte (contentPadding zentriert Element 0)
    val centeredIndex by remember(listState, itemHeightPx, items.size) {
        derivedStateOf {
            val raw = listState.firstVisibleItemIndex +
                (listState.firstVisibleItemScrollOffset / itemHeightPx).roundToInt()
            raw.coerceIn(0, items.lastIndex)
        }
    }

    var lastEmitted by remember { mutableIntStateOf(items.getOrElse(initialIndex) { 0 }) }
    LaunchedEffect(centeredIndex) {
        val value = items[centeredIndex]
        if (value != lastEmitted) {
            lastEmitted = value
            Haptics.light(context)
        }
        onCentered(value)
    }

    LazyColumn(
        state = listState,
        flingBehavior = rememberSnapFlingBehavior(listState),
        contentPadding = PaddingValues(vertical = itemHeight * ((VISIBLE - 1) / 2)),
        modifier = modifier.height(itemHeight * VISIBLE),
    ) {
        items(items.size) { index ->
            val value = items[index]
            val isSelected = index == centeredIndex
            Box(
                modifier = Modifier
                    .height(itemHeight)
                    .fillMaxWidth()
                    .graphicsLayer {
                        // Abstand zur Mitte → Skalierung + Transparenz wie das Original
                        val scrollPx = listState.firstVisibleItemIndex * itemHeightPx +
                            listState.firstVisibleItemScrollOffset
                        val dist = abs(index * itemHeightPx - scrollPx)
                        val norm = dist / (itemHeightPx * VISIBLE)
                        scaleX = (1f - norm / 0.6f).coerceAtLeast(0.65f)
                        scaleY = scaleX
                        alpha = (1f - norm / 0.45f).coerceAtLeast(0.2f)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = format(value),
                    fontSize = if (isSelected) 30.sp else 20.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = when {
                        isSelected && accentSelected -> colors.accent
                        isSelected -> colors.textPrimary
                        else -> colors.textFaint
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Highlight-Band hinter der mittleren Zeile. */
@Composable
private fun WheelHighlightBand(itemHeight: Dp, content: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(itemHeight)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceVariant),
        )
        content()
    }
}

/**
 * Dauer-Wheel (Stunden + Minuten) im zentrierten Dialog —
 * Port von DecimalDurationPicker (1-Minuten-Auflösung).
 */
@Composable
fun DurationWheelDialog(
    title: String,
    initialMinutes: Int,
    maxHours: Int = 24,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    var hour by remember { mutableIntStateOf((initialMinutes / 60).coerceIn(0, maxHours)) }
    var minute by remember { mutableIntStateOf(initialMinutes % 60) }

    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(title, color = colors.textPrimary, fontWeight = FontWeight.Bold) },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val itemHeight = (maxHeight / VISIBLE).coerceIn(1.dp, ITEM_H)
                WheelHighlightBand(itemHeight) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WheelColumn(
                            items = (0..maxHours).toList(),
                            initial = hour,
                            accentSelected = true,
                            itemHeight = itemHeight,
                            modifier = Modifier.weight(1f),
                            format = { it.toString() },
                        ) { hour = it }
                        Text(
                            "h",
                            color = colors.textFaint,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        WheelColumn(
                            items = (0..59).toList(),
                            initial = minute,
                            accentSelected = false,
                            itemHeight = itemHeight,
                            modifier = Modifier.weight(1f),
                        ) { minute = it }
                        Text(
                            "min",
                            color = colors.textFaint,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { Haptics.medium(context); onConfirm(hour * 60 + minute) }) {
                Text(t.t("common.confirm"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t.t("common.cancel")) } },
    )
}
