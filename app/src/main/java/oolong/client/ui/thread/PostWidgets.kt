package oolong.client.ui.thread

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import oolong.client.R
import oolong.client.model.BawuType
import oolong.client.model.User
import oolong.client.ui.components.buildChipInlineContent
import oolong.client.ui.components.inlineContentSafe
import oolong.client.ui.designsystem.Refocus
import oolong.client.ui.designsystem.ToggleIcon
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.util.StringUtil.getShortNumString
import oolong.client.util.Util.getIconColorByLevel
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.PressFeedback
import oolong.core.designsystem.theme.pressScale

@Composable
fun PostAgreeBtn(
    hasAgreed: Boolean,
    agreeNum: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetColor = if (hasAgreed) ExtendedTheme.colors.accent else ExtendedTheme.colors.textSecondary
    val latch = remember {
        object {
            val initial = hasAgreed
            var animated = false
        }
    }
    if (hasAgreed != latch.initial) latch.animated = true
    val color = if (latch.animated) {
        animateColorAsState(targetValue = targetColor, animationSpec = Motion.snap(), label = "postAgreeBtnColor").value
    } else {
        targetColor
    }
    val interaction = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalContentColor provides color) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .pressScale(interaction)
                .background(ExtendedTheme.colors.background, Corners.xs)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.xs),
                    onClick = onClick,
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            // The count before the heart, so hearts down a page line up; none shows the heart alone
            Refocus(targetState = agreeNum, contentAlignment = Alignment.CenterEnd) { num ->
                if (num > 0) {
                    Text(
                        text = num.getShortNumString(),
                        color = color,
                        style = MaterialTheme.typography.caption,
                        textAlign = TextAlign.Center,
                        // The gap comes and goes with the count
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
            }
            ToggleIcon(
                checked = hasAgreed,
                on = Symbols.FavoriteFill,
                off = Symbols.Favorite,
                contentDescription = stringResource(id = R.string.title_agree),
                tint = color,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun UserNameText(
    userName: AnnotatedString,
    userLevel: Int,
    modifier: Modifier = Modifier,
    isLz: Boolean = false,
    bawuType: String? = null,
    /** Opens how the user stands in the forum, from their level; null where it can't be tapped. */
    onOpenLevel: (() -> Unit)? = null,
) {
    val hasBawu = !bawuType.isNullOrBlank()
    val hasLevel = userLevel > 0
    val text = androidx.compose.runtime.remember(userName, userLevel, bawuType, isLz) {
        buildAnnotatedString {
            append(userName)
            append(" ")
            if (hasLevel) appendInlineContent("Level", alternateText = "$userLevel")
            if (hasBawu) {
                append(" ")
                appendInlineContent("Bawu", alternateText = bawuType)
            }
            if (isLz) {
                append(" ")
                appendInlineContent("Lz")
            }
        }
    }
    val hasAnyInline = hasLevel || hasBawu || isLz
    val levelChip = if (hasLevel) {
        val levelColor = Color(getIconColorByLevel("$userLevel"))
        buildChipInlineContent(
            "18",
            color = levelColor,
            backgroundColor = levelColor.copy(alpha = 0.25f),
            onClickLabel = stringResource(id = R.string.label_open_forum_member),
            onClick = onOpenLevel,
        )
    } else null
    val bawuChip = if (hasBawu) {
        buildChipInlineContent(
            bawuType,
            color = ExtendedTheme.colors.emphasis,
            backgroundColor = ExtendedTheme.colors.emphasis.copy(alpha = 0.1f),
        )
    } else null
    val lzChip = if (isLz) buildChipInlineContent(stringResource(id = R.string.tip_lz)) else null
    val inlineContent = androidx.compose.runtime.remember(levelChip, bawuChip, lzChip) {
        if (!hasAnyInline) {
            emptyMap()
        } else {
            buildMap(3) {
                levelChip?.let { put("Level", it) }
                bawuChip?.let { put("Bawu", it) }
                lzChip?.let { put("Lz", it) }
            }
        }
    }
    Text(
        text = text,
        inlineContent = inlineContent,
        modifier = if (hasAnyInline) modifier.inlineContentSafe() else modifier,
    )
}

/** How a moderator is labelled next to their name, or null for anyone else. */
@Composable
fun User.bawuName(): String? = when (bawuType) {
    BawuType.Manager -> stringResource(id = R.string.bawu_manager)
    BawuType.Assist -> stringResource(id = R.string.bawu_assist)
    null -> null
}
