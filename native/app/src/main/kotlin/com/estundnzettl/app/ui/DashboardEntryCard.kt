package com.estundnzettl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.core.calc.WorkCodes
import com.estundnzettl.core.calc.onCallPeriod
import com.estundnzettl.core.format.formatTime
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryType
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Same date strip and surface for a booked day and a single historical snapshot. */
@Composable
internal fun DashboardEntryCard(
    date: LocalDate,
    javaLocale: Locale,
    showYear: Boolean = false,
    totals: @Composable () -> Unit = {},
    footer: @Composable () -> Unit = {},
    entries: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    AppCard {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Column(
                modifier = Modifier
                    .width(48.dp)
                    .fillMaxHeight()
                    .background(colors.dayStrip)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    date.dayOfWeek.getDisplayName(TextStyle.SHORT, javaLocale).take(2),
                    color = colors.dayStripContent.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    formatShortDate(date),
                    color = colors.dayStripContent,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (showYear) {
                    Text(
                        date.year.toString(),
                        color = colors.dayStripContent.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), content = entries)
            totals()
        }
        footer()
    }
}

/** Read-only by default. Editing, swipe gestures and attachment buttons belong to the dashboard. */
@Composable
internal fun DashboardEntryDetails(
    entry: Entry,
    workCodeLabel: String?,
    simpleMode: Boolean = false,
    footer: @Composable () -> Unit = {},
) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    if (entry.type == EntryType.ON_CALL) {
        val period = entry.onCallPeriod()
        if (period != null) DashboardOnCallDetails(period, period.minutes, footer = footer)
        else Text(t.t("entryTypes.onCall"), color = colors.textSecondary, modifier = Modifier.padding(12.dp))
        return
    }
    val isHoliday = entry.type == EntryType.PUBLIC_HOLIDAY
    val isTimeComp = entry.type == EntryType.TIME_COMP
    val hasExplicitTime = !entry.start.isNullOrEmpty() && !entry.end.isNullOrEmpty()

    val timeLabel = when {
        hasExplicitTime -> "${entry.start} - ${entry.end}"
        entry.type == EntryType.WORK && (entry.start != null || entry.end != null) -> "${entry.start ?: "?"} - ${entry.end ?: "?"}"
        isHoliday -> t.t("entryTypes.holiday")
        else -> t.t("entryTypes.allDay")
    }

    val codeLabel = if (entry.type == EntryType.WORK) {
        workCodeLabel.orEmpty()
    } else {
        when (entry.type) {
            EntryType.PUBLIC_HOLIDAY -> t.t("entryTypes.paidOff")
            EntryType.TIME_COMP -> t.t("entryTypes.timeComp")
            EntryType.DAY_OFF -> t.t("entryTypes.dayOff")
            EntryType.VACATION -> t.t("entryTypes.vacation")
            EntryType.SICK -> t.t("entryTypes.sick")
            else -> ""
        }
    }

    val pauseLabel = if (entry.type == EntryType.WORK && entry.code != WorkCodes.DRIVE) {
        if (entry.pause > 0) " - " + t.t("dashboard.pause", "minutes" to entry.pause)
        else " - " + t.t("dashboard.noPause")
    } else ""

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Opaque blend hides the swipe background below the row.
            .background(
                when {
                    isHoliday -> colors.info.copy(alpha = if (colors.isDark) 0.2f else 0.06f)
                    isTimeComp -> colors.special.copy(alpha = if (colors.isDark) 0.1f else 0.04f)
                    else -> colors.surface
                }.compositeOver(colors.surface)
            )
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            Row {
                Text(
                    timeLabel,
                    color = when {
                        isHoliday -> colors.info
                        isTimeComp -> colors.special
                        else -> colors.textPrimary
                    },
                    fontSize = 14.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (pauseLabel.isNotEmpty()) {
                    Text(
                        pauseLabel,
                        color = colors.textPrimary.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                        lineHeight = 14.sp,
                    )
                }
            }
            if (!entry.project.isNullOrEmpty()) {
                Text(
                    entry.project!!,
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 17.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            val codeLine = buildAnnotatedString {
                append(codeLabel)
                if (entry.overnight) {
                    if (codeLabel.isNotEmpty()) append(" · ")
                    withStyle(SpanStyle(color = colors.special, fontWeight = FontWeight.Medium)) {
                        append(t.t("dashboard.overnight"))
                    }
                }
            }
            if (!simpleMode && codeLine.isNotEmpty()) {
                Text(codeLine, color = colors.textMuted, fontSize = 12.sp, lineHeight = 15.sp)
            }
            footer()
        }
        Text(
            formatTime(entry.netDuration),
            color = colors.textFaint,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

internal fun formatShortDate(date: LocalDate): String =
    "%02d.%02d.".format(date.dayOfMonth, date.monthValue)
