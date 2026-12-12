package com.estundnzettl.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.estundnzettl.app.ShareTargetCapabilities
import com.estundnzettl.app.ShareTargetOption

/** Refresh after an app update/reinstall, not on every keystroke or preview redraw. */
@Composable
internal fun rememberShareTarget(component: String?): ShareTargetOption? {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(context) {
        refresh++
        onPauseOrDispose { }
    }
    return remember(context, component, refresh) { ShareTargetCapabilities.resolve(context, component) }
}
