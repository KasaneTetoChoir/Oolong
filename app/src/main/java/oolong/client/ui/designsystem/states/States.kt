package oolong.client.ui.designsystem.states

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.rememberLottieComposition
import oolong.client.R
import oolong.client.ui.components.TipScreen
import oolong.client.ui.designsystem.Button
import oolong.client.ui.designsystem.ContentSwap
import oolong.client.ui.designsystem.DecorativeLottie
import oolong.client.ui.designsystem.theme.ExtendedTheme

val DefaultLoadingScreen: @Composable StateScreenScope.() -> Unit = {
    val composition by rememberLottieComposition(LottieCompositionSpec.RawRes(R.raw.lottie_loading_paperplane))
    var onScreen by remember { mutableStateOf(true) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.requiredWidthIn(max = 500.dp)) {
            LottieAnimation(
                composition = composition,
                iterations = LottieConstants.IterateForever,
                isPlaying = onScreen && lifecycleState.isAtLeast(Lifecycle.State.RESUMED),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f)
                    .onGloballyPositioned { onScreen = !it.boundsInWindow().isEmpty }
            )
        }
    }
//    CircularProgressIndicator(modifier = Modifier.size(48.dp), color = ExtendedTheme.colors.accent)
}

val DefaultEmptyScreen: @Composable StateScreenScope.() -> Unit = {
    TipScreen(
        title = { Text(text = stringResource(id = R.string.title_empty)) },
        image = {
            val composition by rememberLottieComposition(LottieCompositionSpec.RawRes(R.raw.lottie_empty_box))
            DecorativeLottie(
                composition = composition,
                loops = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f)
            )
        },
        actions = {
            if (canReload) {
                Button(onClick = { reload() }) {
                    Text(text = stringResource(id = R.string.btn_refresh))
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

val DefaultErrorScreen: @Composable StateScreenScope.() -> Unit = {
    Text(
        text = stringResource(id = R.string.error_tip),
        style = MaterialTheme.typography.body1,
        color = ExtendedTheme.colors.textSecondary
    )
}

@Composable
fun StateScreen(
    isEmpty: Boolean,
    isError: Boolean,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    onReload: (() -> Unit)? = null,
    clickToReload: Boolean = false,
    emptyScreen: @Composable StateScreenScope.() -> Unit = DefaultEmptyScreen,
    errorScreen: @Composable StateScreenScope.() -> Unit = DefaultErrorScreen,
    loadingScreen: @Composable StateScreenScope.() -> Unit = DefaultLoadingScreen,
    content: @Composable StateScreenScope.() -> Unit,
) {
    val stateScreenScope = remember(key1 = onReload) { StateScreenScope(onReload) }
    val clickableModifier = if (onReload != null && clickToReload) Modifier.clickable(
        enabled = isEmpty && !isLoading,
        onClick = onReload
    ) else Modifier
    val phase = when {
        !isEmpty -> Phase.Content
        isLoading -> Phase.Loading
        isError -> Phase.Error
        else -> Phase.Empty
    }
    ContentSwap(targetState = phase, modifier = modifier then clickableModifier, contentAlignment = Alignment.Center) { shown ->
        when (shown) {
            Phase.Content -> stateScreenScope.content()
            Phase.Loading -> stateScreenScope.loadingScreen()
            Phase.Error -> stateScreenScope.errorScreen()
            Phase.Empty -> stateScreenScope.emptyScreen()
        }
    }
}

private enum class Phase { Content, Loading, Error, Empty }

class StateScreenScope(
    private val onReload: (() -> Unit)? = null
) {
    val canReload: Boolean
        get() = onReload != null

    fun reload() {
        onReload?.invoke()
    }
}
