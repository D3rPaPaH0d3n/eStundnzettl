package com.estundnzettl.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.estundnzettl.app.R
import com.estundnzettl.app.ui.theme.LocalAppColors
import com.estundnzettl.app.ui.theme.LocalI18n

@Composable
internal fun StudioLogo(modifier: Modifier = Modifier, width: Dp = 148.dp) {
    Image(
        painter = painterResource(R.drawable.kainerlei_plan),
        contentDescription = "kAInerlei Plan",
        modifier = modifier.width(width).aspectRatio(380f / 104f),
    )
}

/** A secondary credit, never a replacement for the product logo. */
@Composable
internal fun StudioCredit(firstLaunch: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            LocalI18n.current.t("settings.appInfo.credits"),
            modifier = Modifier.weight(1f, fill = false),
            color = LocalAppColors.current.textSecondary,
            textAlign = TextAlign.Center,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (firstLaunch) {
            StudioIntroLogo(StudioPlacement.Welcome, width = 136.dp)
        } else {
            StudioLogo(width = 136.dp)
        }
    }
}
