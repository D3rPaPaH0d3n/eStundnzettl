package com.estundnzettl.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.core.model.EntryType

private data class TypeOption(val type: EntryType, val label: String, val tint: Color)

@Composable
internal fun EntryTypePicker(
    type: String,
    allowOnCall: Boolean,
    onWork: () -> Unit,
    onDrive: () -> Unit,
    onOther: (EntryType) -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val others = buildList {
        add(TypeOption(EntryType.SICK, t.t("entryForm.types.sick"), colors.danger))
        add(TypeOption(EntryType.VACATION, t.t("entryForm.types.vacation"), colors.info))
        add(TypeOption(EntryType.TIME_COMP, t.t("entryTypes.timeComp"), colors.special))
        add(TypeOption(EntryType.DAY_OFF, t.t("entryForm.types.dayOff"), colors.textSecondary))
        if (allowOnCall) add(TypeOption(EntryType.ON_CALL, t.t("entryTypes.onCall"), colors.textPrimary))
    }
    val current = others.firstOrNull { it.type.wireName == type }
    var expanded by remember { mutableStateOf(false) }
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "entryTypeChevron")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TypeSegment(t.t("entryForm.types.work"), type == "work", colors.textPrimary, Modifier.weight(1f), onClick = onWork)
        TypeSegment(t.t("entryForm.types.drive"), type == "drive", colors.accent, Modifier.weight(1f), onClick = onDrive)
        Box(Modifier.weight(if (current == null) 1f else 1.75f)) {
            TypeSegment(
                label = current?.label ?: t.t("entryForm.types.more"),
                isSelected = current != null,
                selectedColor = current?.tint ?: colors.textPrimary,
                modifier = Modifier.fillMaxWidth().semantics {
                    stateDescription = t.t(if (expanded) "common.expanded" else "common.collapsed")
                },
                chevronRotation = chevron,
                onClick = { expanded = !expanded },
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.widthIn(min = 176.dp),
                offset = DpOffset(0.dp, 6.dp),
                containerColor = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(12.dp),
            ) {
                others.forEach { option ->
                    val active = option == current
                    DropdownMenuItem(
                        text = {
                            Text(
                                option.label,
                                color = if (active) option.tint else colors.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        modifier = Modifier.semantics { selected = active },
                        onClick = {
                            expanded = false
                            onOther(option.type)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TypeSegment(
    label: String,
    isSelected: Boolean,
    selectedColor: Color,
    modifier: Modifier,
    chevronRotation: Float? = null,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val tint = if (isSelected) selectedColor else colors.textMuted
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) colors.surface else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = isSelected }
            .heightIn(min = 40.dp)
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (chevronRotation != null) {
            Icon(
                Icons.Filled.KeyboardArrowDown, null, tint = tint,
                modifier = Modifier.size(18.dp).rotate(chevronRotation),
            )
        }
    }
}
