package oolong.client.ui.designsystem

import android.graphics.Typeface
import androidx.compose.foundation.layout.width
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import oolong.client.ui.designsystem.theme.ExtendedTheme

/** The narrow display face the app uses for figures, loaded once per process. */
@Composable
fun rememberNumeralFontFamily(): FontFamily {
    cachedNumeralFamily?.let { return it }
    val context = LocalContext.current.applicationContext
    return FontFamily(Typeface.createFromAsset(context.assets, "bebas.ttf")).also { cachedNumeralFamily = it }
}

@Volatile
private var cachedNumeralFamily: FontFamily? = null

/** A place on a ranking in the numeral face; the first three stand out by weight of colour alone. */
@Composable
fun RankNumber(rank: Int, modifier: Modifier = Modifier) {
    val family = rememberNumeralFontFamily()
    Text(
        text = "$rank",
        fontFamily = family,
        fontSize = 18.sp,
        textAlign = TextAlign.Center,
        color = if (rank <= 3) ExtendedTheme.colors.text else ExtendedTheme.colors.textDisabled,
        modifier = modifier.width(20.dp),
    )
}
