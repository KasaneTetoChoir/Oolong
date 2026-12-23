package oolong.client.model

import androidx.compose.runtime.Immutable

/** How a user stands in one forum. */
@Immutable
data class ForumMember(
    val level: Int,
    /** The forum's own name for the level. */
    val levelName: String,
    val score: Int,
    /** The score the next level takes. */
    val levelUpScore: Int,
    /** How long they have followed the forum, or null when they don't. */
    val followedDays: Int?,
    /** Days signed in to the forum in a row. */
    val signedDays: Int,
    val threadCount: Int,
)
