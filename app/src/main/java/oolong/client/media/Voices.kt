package oolong.client.media

/** Where the voice named [md5] is played from, in a post or a private message. */
fun voiceUrl(md5: String): String = "https://tiebac.baidu.com/c/p/voice?voice_md5=$md5&play_from=pb_voice_play"
