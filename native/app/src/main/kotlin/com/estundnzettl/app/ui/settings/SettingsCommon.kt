package com.estundnzettl.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.R
import com.estundnzettl.app.ui.AppCard
import com.estundnzettl.app.ui.theme.AppColors
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import java.util.Locale as JavaLocale

/** Category symbols share the active theme accent, independent of their meaning. */
@Composable
internal fun ZettlBadge(@androidx.annotation.DrawableRes resId: Int) {
    SectionIconBadge(ImageVector.vectorResource(resId), LocalAppColors.current.accent)
}

/**
 * Farbiges Icon-Badge im Karten-Header. Unter Material You verwenden normale
 * Kategorien einheitlich die Primärfarbe; Warnungen und Fehler können diese
 * mit [materialYouTint] gezielt überschreiben. Ohne Material You bleibt die
 * bisherige Kategorienfarbe unverändert.
 */
@Composable
fun SectionIconBadge(
    icon: ImageVector,
    tint: Color,
    materialYouTint: Color? = null,
) {
    val colors = LocalAppColors.current
    val resolvedTint = resolveSectionIconTint(colors, tint, materialYouTint)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        resolvedTint.copy(alpha = 0.22f),
                        resolvedTint.copy(alpha = 0.09f),
                    ),
                ),
            )
            .border(
                1.dp,
                resolvedTint.copy(alpha = 0.18f),
                RoundedCornerShape(10.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = resolvedTint,
            modifier = Modifier.size(22.dp),
        )
    }
}

internal fun resolveSectionIconTint(
    colors: AppColors,
    legacyTint: Color,
    materialYouTint: Color? = null,
): Color = if (colors.isMaterialYou) materialYouTint ?: colors.accent else legacyTint

/** A separate touch target: reading the explanation never expands or toggles the setting. */
@Composable
internal fun SettingsInfoButton(title: String, description: String) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(ImageVector.vectorResource(R.drawable.zettl_info), contentDescription = title,
            tint = colors.textSecondary, modifier = Modifier.size(20.dp))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = { Text(description, Modifier.verticalScroll(rememberScrollState()), color = colors.textSecondary) },
        confirmButton = { TextButton(onClick = { open = false }) { Text(t.t("common.close")) } },
        containerColor = colors.surface,
    )
}

/** Einklappbare Settings-Karte — Port von CollapsibleCard.tsx. */
@Composable
fun CollapsibleSettingsCard(
    title: String,
    subtitle: String? = null,
    icon: (@Composable () -> Unit)? = null,
    defaultExpanded: Boolean = true,
    persistentSubtitle: Boolean = false,
    headerAction: (@Composable () -> Unit)? = null,
    statusLine: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    var expanded by rememberSaveable { mutableStateOf(defaultExpanded) }

    AppCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    stateDescription = t.t(if (expanded) "common.expanded" else "common.collapsed")
                }
                .clickable { expanded = !expanded }
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                icon?.invoke()
                Column {
                    Text(
                        title,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                    statusLine?.invoke()
                    AnimatedVisibility(visible = (expanded || persistentSubtitle) && subtitle != null) {
                        subtitle?.let {
                            Text(it, color = colors.textMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
            headerAction?.invoke()
            val chevronRotation by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                label = "settingsChevron",
            )
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textFaint,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
        ) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

/** Toggle-Zeile mit Label — Pendant zu den peer-checked-Switches. */
@Composable
fun SettingsToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    accent: Color,
    icon: (@Composable () -> Unit)? = null,
    onToggle: (Boolean) -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            icon?.invoke()
            Column {
                Text(title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                if (subtitle != null) {
                    Text(subtitle, color = colors.textMuted, fontSize = 12.sp)
                }
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(checkedTrackColor = accent),
        )
    }
}

/** Kleine Uppercase-Feldbeschriftung. */
@Composable
fun SettingsFieldLabel(text: String) {
    val colors = LocalAppColors.current
    Text(
        text = text.uppercase(),
        color = colors.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
    )
}

/** Auswahl-Button, der ein Bottom-Sheet/Dialog öffnet (Label + Wert). */
@Composable
fun SelectRow(label: String, value: String, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SettingsFieldLabel(label)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textFaint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** "38,5 h" — Port von formatHours (calculationUi.ts). */
fun formatHoursLocalized(minutes: Int, language: String): String {
    val locale = if (language == "en") JavaLocale.ENGLISH else JavaLocale.GERMAN
    val hours = minutes / 60.0
    val formatted = java.text.NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 2
    }.format(hours)
    return "$formatted h"
}

/** "MM-DD" → "DD.MM." — Port von mmddToDisplay. */
fun mmddToDisplay(mmdd: String): String {
    val parts = mmdd.split("-")
    if (parts.size != 2) return mmdd
    return "${parts[1]}.${parts[0]}."
}

/** "DD.MM." → "MM-DD" oder null — Port von displayToMmdd. */
fun displayToMmdd(input: String): String? {
    val clean = input.trim().removeSuffix(".")
    val parts = clean.split(".")
    if (parts.size != 2) return null
    val dd = parts[0].padStart(2, '0')
    val mm = parts[1].padStart(2, '0')
    if (!dd.all { it.isDigit() } || !mm.all { it.isDigit() } || dd.length != 2 || mm.length != 2) return null
    return "$mm-$dd"
}
