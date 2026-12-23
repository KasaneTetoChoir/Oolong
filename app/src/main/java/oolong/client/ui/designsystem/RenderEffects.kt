package oolong.client.ui.designsystem

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.core.designsystem.theme.SmoothCornerShape

/**
 * Returns a Gaussian [BlurEffect] on Android 12+ when [radius] is visibly above half a pixel, or
 * null otherwise so older devices and settled states skip creating a render effect.
 */
internal fun blurEffect(radius: Float, edgeTreatment: TileMode = TileMode.Clamp): RenderEffect? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radius > 0.5f) {
        BlurEffect(radius, radius, edgeTreatment)
    } else {
        null
    }

/** The pill drag handle drawn at the top of draggable sheets and expanding panels. */
@Composable
internal fun SheetDragHandle(
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
    color: Color = ExtendedTheme.colors.textDisabled.copy(alpha = 0.5f),
) {
    Box(
        modifier = modifier
            .size(width = 36.dp, height = height)
            .background(color, SmoothCornerShape.Capsule),
    )
}
