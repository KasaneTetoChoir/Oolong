package oolong.client.ui.reply

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import oolong.core.designsystem.theme.LocalReduceMotion
import oolong.core.designsystem.theme.Motion
import kotlin.math.roundToInt

/**
 * Where tools docked over the keyboard sit, and the panel that can take the keyboard's place:
 * read once per frame, so whatever sits on the dock follows the keyboard frame by frame.
 */
@Stable
class PanelDock internal constructor() {
    /** From the window's bottom to the tools' bottom: the keyboard, the panel, or the navigation bar. */
    var top by mutableStateOf(0)
        internal set

    /** Whether the panel is drawn, shown or held for a keyboard on its way. */
    var panelUp by mutableStateOf(false)
        internal set

    /** The panel's own height, the keyboard's the last time it showed. */
    var panelHeight by mutableStateOf(1)
        internal set

    /** The panel's opacity: it fades as a keyboard asked for in its place arrives under it. */
    var panelAlpha by mutableStateOf(1f)
        internal set
}

/**
 * Docks tools over the keyboard, or over [panelShown]'s panel in its place, without a jump between
 * them. Going from the keyboard to the panel, the panel is laid at the keyboard's height under the
 * keyboard as it leaves, so the tools stay put. Going back with [keyboardAsked], the panel holds
 * until the keyboard is all the way up, then fades out under it. With no keyboard on either side
 * the panel slides up and down the way a keyboard would.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberPanelDock(panelShown: Boolean, keyboardAsked: Boolean): PanelDock {
    val dock = remember { PanelDock() }
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val navBottom = WindowInsets.navigationBars.union(WindowInsets.displayCutout).getBottom(density)
    val imeBottom = WindowInsets.ime.getBottom(density)
    val imeTarget = WindowInsets.imeAnimationTarget.getBottom(density)
    val imeHeight = rememberImeHeight(imeBottom, imeTarget)

    // Asked for in the panel's place, the keyboard reports its height only once it moves: the
    // panel holds until it is up, or briefly when none comes. Decided in the frame the panel goes,
    // as one frame without it lets the tools drop.
    var holding by remember { mutableStateOf(false) }
    if (panelShown) {
        if (!holding) holding = true
    } else if (holding && imeTarget > 0 && imeBottom >= imeTarget) {
        holding = false
    }
    val currentImeTarget by rememberUpdatedState(imeTarget)
    val currentKeyboardAsked by rememberUpdatedState(keyboardAsked)

    // How far below its height the panel is, for sliding in and out when no keyboard covers it
    val lowered = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    // Out of nothing it rises like a keyboard, from its first frame on, decided in that frame;
    // under a leaving keyboard it is already in place
    var rising by remember { mutableStateOf(false) }
    var wasShown by remember { mutableStateOf(panelShown) }
    if (panelShown != wasShown) {
        wasShown = panelShown
        if (panelShown && imeBottom <= navBottom && !reduceMotion) rising = true
    }
    LaunchedEffect(panelShown) {
        if (panelShown) {
            leaving = false
            if (rising) {
                lowered.snapTo(imeHeight.toFloat())
                rising = false
                lowered.animateTo(0f, Motion.page())
            } else {
                lowered.snapTo(0f)
            }
        } else {
            // Waiting for a keyboard asked for in its place, briefly, as one may not come
            if (currentKeyboardAsked) delay(KeyboardWaitMillis)
            if (currentImeTarget == 0 && holding) {
                // No keyboard came: the panel goes down the way it would
                leaving = true
                holding = false
                try {
                    if (!reduceMotion) lowered.animateTo(imeHeight.toFloat(), Motion.dismiss())
                } finally {
                    leaving = false
                    lowered.snapTo(0f)
                }
            }
        }
    }

    val up = panelShown || holding || leaving
    dock.panelUp = up
    dock.panelHeight = imeHeight
    dock.top = if (up) {
        val below = if (rising) imeHeight.toFloat() else lowered.value
        maxOf((imeHeight - below).roundToInt(), imeBottom, navBottom)
    } else {
        maxOf(imeBottom, navBottom)
    }
    val fadeSpan = with(density) { PanelFadeSpan.toPx() }
    dock.panelAlpha = if (!panelShown && imeTarget > 0) {
        (1f - (imeBottom - (imeTarget - fadeSpan)) / fadeSpan).coerceIn(0f, 1f)
    } else {
        1f
    }
    return dock
}

/** How long a panel waits for a keyboard asked for in its place before it gives way anyway. */
private const val KeyboardWaitMillis = 600L

/** The last stretch of the keyboard's way up, over which a panel held for it fades. */
private val PanelFadeSpan = 60.dp
