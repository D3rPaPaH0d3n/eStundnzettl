package com.estundnzettl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.ui.theme.AppColors
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette
import com.estundnzettl.core.calc.OnCallPeriod
import com.estundnzettl.core.format.formatTime
import com.estundnzettl.core.model.Entry
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val AppColors.onCallSurface
    get() = Palette.Orange500.copy(alpha = if (isDark) 0.12f else 0.06f).compositeOver(surface)

private val AppColors.onCallText
    get() = textPrimary.copy(alpha = 0.22f).compositeOver(if (isDark) Palette.Orange500 else Palette.Orange600)

@Composable
internal fun DashboardOnCallCard(
    periods: List<DashboardOnCall>,
    onEdit: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    entrySyncAction: @Composable (Entry) -> Unit,
) {
    val colors = LocalAppColors.current
    AppCard(
        containerColor = colors.onCallSurface,
        borderColor = Palette.Orange500.copy(alpha = 0.32f),
        shadowElevation = 0.dp,
    ) {
        if (periods.size > 1) {
            DashboardOnCallSummary(periods.sumOf { it.monthPart.minutes }, Modifier.padding(12.dp))
        }
        periods.forEach { (period, monthPart) ->
            key(period.entry.id) {
                if (periods.size > 1) HorizontalDivider(colors)
                EditableOnCall(period.entry, onEdit, onDelete) {
                    DashboardOnCallDetails(period, monthPart.minutes, showTitle = periods.size == 1) {
                        entrySyncAction(period.entry)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DashboardOnCallSummary(minutes: Int, modifier: Modifier = Modifier) {
    Text(
        LocalI18n.current.t("entryTypes.onCall") + " · " + formatTime(minutes),
        color = LocalAppColors.current.onCallText,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

/** Full original dates in both the dashboard and the read-only history. */
@Composable
internal fun DashboardOnCallDetails(
    period: OnCallPeriod,
    minutes: Int,
    showTitle: Boolean = true,
    footer: @Composable () -> Unit = {},
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val dateTime = remember(t.language) {
        val pattern = if (t.language == "en") "EEE dd MMM yyyy HH:mm" else "EEE dd.MM.yyyy HH:mm"
        DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag(t.language))
    }
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.onCallSurface).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showTitle) {
            Text(t.t("entryTypes.onCall"), color = colors.onCallText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    t.t("dashboard.onCall.from") + " " + period.start.format(dateTime),
                    color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp,
                )
                Text(
                    t.t("dashboard.onCall.to") + " " + period.end.format(dateTime),
                    color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(t.t("dashboard.onCall.duration"), color = colors.textMuted, fontSize = 11.sp, lineHeight = 16.sp)
                Text(formatTime(minutes), color = colors.onCallText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        footer()
    }
}

@Composable
internal fun DashboardOnCallRows(day: DashboardDay, onEdit: (Entry) -> Unit, onDelete: (Entry) -> Unit) {
    if (day.onCall.isEmpty()) return
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val datePrefix = if (day.entries.isEmpty() && day.missing == null) {
        val weekday = day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.forLanguageTag(t.language)).take(2)
        "$weekday ${formatShortDate(day.date)}  "
    } else ""
    day.onCall.forEach { part ->
        key(day.date, part.entry.id) {
            EditableOnCall(part.entry, onEdit, onDelete) {
                Text(
                    datePrefix + t.t("entryTypes.onCall") + " · " + part.daySpan(t),
                    color = colors.onCallText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().background(colors.onCallSurface).padding(12.dp),
                )
            }
        }
    }
}

/** Only called with a single day's share; midnight at the end belongs to the next day. */
private fun OnCallPeriod.daySpan(t: I18n): String {
    val startTime = start.toLocalTime()
    val endTime = end.toLocalTime()
    return when {
        startTime == LocalTime.MIDNIGHT && endTime == LocalTime.MIDNIGHT -> t.t("dashboard.onCall.allDay")
        endTime == LocalTime.MIDNIGHT -> t.t("dashboard.onCall.starts", "time" to startTime)
        startTime == LocalTime.MIDNIGHT && entry.date != entry.endDate -> t.t("dashboard.onCall.ends", "time" to endTime)
        else -> "$startTime–$endTime"
    }
}

@Composable
private fun EditableOnCall(
    entry: Entry,
    onEdit: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    content: @Composable () -> Unit,
) {
    SwipeToDelete(entry.id, onDelete = { onDelete(entry) }) {
        Box(Modifier.fillMaxWidth().clickable(role = Role.Button) { onEdit(entry) }) { content() }
    }
}
