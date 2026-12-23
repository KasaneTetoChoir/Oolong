package oolong.client.media

/**
 * The name every size of a Tieba picture shares: the 40 hex digits of its file name, as in
 * `…/sign=…/24c3da19…e512.jpg?tbpicau=…`. Null for addresses not named that way.
 */
internal fun pictureName(url: String): String? = PictureName.find(url)?.groupValues?.get(1)

/**
 * The name every copy of an avatar shares: its portrait, as in `…/portrait/item/tb.1.xxx?t=…` or
 * `…/portraith/item/tb.1.xxx`. Null for addresses not named that way.
 */
internal fun avatarName(url: String): String? = AvatarName.find(url)?.groupValues?.get(1)?.let { "avatar:$it" }

private val AvatarName = Regex("""/portraith?/item/([^/?#]+)""")

private val PictureName = Regex("""/([0-9a-f]{40})\.(?:jpg|jpeg|png|gif|webp)(?:[?#]|$)""", RegexOption.IGNORE_CASE)
