package com.estundnzettl.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.media.MediaPlayer
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.estundnzettl.app.R
import com.estundnzettl.app.ui.theme.LocalI18n
import kotlinx.coroutines.delay

/** Local to this install, never part of a timesheet, backup or account. */
internal enum class StudioPlacement(val seenKey: String) {
    Welcome("welcome_seen"),
    Card("card_seen"),
}

@Composable
internal fun StudioIntroLogo(placement: StudioPlacement, width: Dp) {
    val context = LocalContext.current
    val t = LocalI18n.current
    val prefs = remember(context) { context.getSharedPreferences("studio_intro", Context.MODE_PRIVATE) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val durationScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val motionEnabled = (durationScale?.scaleFactor ?: 1f) > 0f && ValueAnimator.areAnimatorsEnabled()
    var visible by remember { mutableStateOf(false) }
    var playing by remember(placement) { mutableStateOf(false) }
    val active = visible && lifecycle == Lifecycle.State.RESUMED && motionEnabled

    fun play() {
        // Claim the one automatic play even if the user leaves before it ends.
        prefs.edit { putBoolean(placement.seenKey, true) }
        playing = true
    }

    LaunchedEffect(active, placement) {
        if (!active) {
            playing = false
            return@LaunchedEffect
        }
        // Don't consume the first view when scrolling quickly past the card.
        if (placement == StudioPlacement.Card) delay(250)
        if (!prefs.getBoolean(placement.seenKey, false)) play()
    }

    val replay = if (placement == StudioPlacement.Card && motionEnabled) {
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = t.t(if (playing) "settings.appInfo.stopLogo" else "settings.appInfo.playLogo"),
        ) {
            if (playing) playing = false else play()
        }
    } else Modifier

    Box(
        Modifier
            .onVisibilityChanged(minFractionVisible = 0.95f) { visible = it }
            .clip(RoundedCornerShape(percent = 23))
            .then(replay),
    ) {
        // The vector sets the size and stays in place under the transparent surface.
        StudioLogo(width = width)
        if (active && playing) {
            StudioClip(Modifier.matchParentSize()) { playing = false }
        }
    }
}

/** The packaged four-second movie has no audio stream. Never request audio focus. */
@Composable
private fun StudioClip(modifier: Modifier, onFinished: () -> Unit) {
    val resources = LocalContext.current.resources
    val finish by rememberUpdatedState(onFinished)
    // A stalled vendor decoder must not leave the animation covering the logo.
    LaunchedEffect(Unit) {
        delay(6_000)
        finish()
    }
    AndroidEmbeddedExternalSurface(modifier = modifier, isOpaque = false) {
        onSurface { surface, _, _ ->
            // Prepare asynchronously; a missing codec or invalid surface is non-fatal.
            runCatching {
                val player = MediaPlayer()
                surface.onDestroyed { player.release() }
                player.setOnErrorListener { _, _, _ -> finish(); true }
                player.setOnCompletionListener { finish() }
                player.setOnPreparedListener { ready ->
                    runCatching { ready.start() }.onFailure { finish() }
                }
                resources.openRawResourceFd(R.raw.kainerlei_intro).use { fd ->
                    player.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                }
                player.setSurface(surface)
                player.setVolume(0f, 0f)
                player.prepareAsync()
            }.onFailure { finish() }
        }
    }
}
