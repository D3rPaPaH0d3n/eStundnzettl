package com.estundnzettl.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.R
import com.estundnzettl.app.SetupChapter
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n
import com.estundnzettl.app.ui.theme.Palette

@Composable
internal fun ChapterProgress(chapter: SetupChapter) {
    LinearProgressIndicator(
        progress = { (chapter.ordinal + 1f) / SetupChapter.entries.size },
        modifier = Modifier.fillMaxWidth().height(6.dp),
        color = Palette.Emerald500,
        trackColor = LocalAppColors.current.surfaceVariant,
    )
}

@Composable
internal fun ChapterHeading(chapter: SetupChapter) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val (icon, subtitle) = when (chapter) {
        SetupChapter.PROFILE -> R.drawable.zettl_person to "onboarding.profile.subtitle"
        SetupChapter.WEEK -> R.drawable.zettl_clock to "settings.data.cardSubtitle"
        SetupChapter.RULES -> R.drawable.zettl_calculation to "onboarding.calc.subtitle"
        SetupChapter.CODES -> R.drawable.zettl_codes to "onboarding.workCodes.subtitle"
        SetupChapter.PDF -> R.drawable.zettl_pdf to "setup.autoPdf"
        SetupChapter.BACKUP -> R.drawable.zettl_backup to "setup.backupHint"
        SetupChapter.OTHER -> R.drawable.zettl_appearance to "setup.hint"
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(64.dp).background(colors.accent.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center) {
            Icon(ImageVector.vectorResource(icon), null, Modifier.size(32.dp), tint = colors.accent)
        }
        Text(t.t("setup.step", "n" to chapter.ordinal + 1, "total" to SetupChapter.entries.size),
            color = colors.textMuted, fontSize = 12.sp)
        Text(t.t("setup.${chapter.id}"), color = colors.textPrimary, fontSize = 24.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(t.t(subtitle), color = colors.textMuted, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ChapterFooter(chapter: SetupChapter, onBack: () -> Unit, onNext: () -> Unit,
    onSkip: () -> Unit, onPause: () -> Unit) {
    val colors = LocalAppColors.current
    val t = LocalI18n.current
    val ink = if (colors.isDark) Palette.Zinc900 else Color.White
    val pill = RoundedCornerShape(12.dp)
    HorizontalDivider(color = colors.borderSubtle)
    Column(Modifier.fillMaxWidth().background(colors.background.copy(alpha = 0.5f)).padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp), tint = colors.textFaint)
                Spacer(Modifier.width(4.dp))
                Text(t.t("onboarding.nav.back"), color = colors.textFaint, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.shadow(6.dp, pill).clip(pill).background(if (colors.isDark) Color.White else Palette.Zinc900)
                .clickable(onClick = onNext).heightIn(min = 48.dp).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.t(if (chapter == SetupChapter.OTHER) "setup.finish" else "onboarding.nav.next"),
                    color = ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Icon(Icons.Filled.ChevronRight, null, Modifier.size(18.dp), tint = ink)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSkip) { Text(t.t("setup.skip"), color = colors.accent) }
            TextButton(onClick = onPause) { Text(t.t("setup.pause"), color = colors.textMuted) }
        }
    }
}
