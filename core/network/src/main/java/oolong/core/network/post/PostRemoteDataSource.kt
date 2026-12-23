package oolong.core.network.post

import oolong.core.network.CaptchaFields
import oolong.core.network.CommonParams
import oolong.core.network.TiebaNetwork
import oolong.core.network.TiebaProfile
import oolong.core.network.TiebaServerException
import oolong.core.network.form.signedParams
import oolong.core.network.identity.SessionProvider
import oolong.core.network.protobuf.ProtobufBody
import oolong.core.network.protos.Anti
import oolong.core.network.protos.PostAntiInfo
import oolong.core.network.protos.VcodeInfo
import oolong.core.network.protos.addPollPost.AddPollPostRequest
import oolong.core.network.protos.addPollPost.AddPollPostRequestData
import oolong.core.network.protos.addPost.AddPostRequest
import oolong.core.network.protos.addPost.AddPostRequestData
import oolong.core.network.protos.addPost.AddPostResponse
import oolong.core.network.protos.addPost.AddPostResponseData
import oolong.core.network.protos.addThread.AddThreadRequest
import oolong.core.network.protos.addThread.AddThreadRequestData
import oolong.core.network.protos.addThread.AddThreadResponse
import oolong.core.network.protos.addThread.AddThreadResponseData
import oolong.core.network.writeResponseError

class PostRemoteDataSource(
    network: TiebaNetwork,
    private val commonParams: CommonParams,
    private val sessionProvider: SessionProvider,
) {
    private val profile = TiebaProfile.PROTO
    private val service = network.service<PostService>(profile)

    /**
     * Posts a reply. [data] carries the business fields; the common request, with `tbs`, is
     * filled in here, and the top-level `tbs` and `sig` stay empty.
     *
     * The multipart body also carries the message task form parameters, signed with `sign` only.
     * A refreshed `anti_stat.tbs` is stored whether or not the post went through.
     *
     * @param tbs a fresher `tbs` than the account's, such as the one the thread page returned
     */
    suspend fun addPost(data: AddPostRequestData, tbs: String? = null): AddPostResponseData {
        val common = commonParams.protobuf(profile, includeTbs = true)
            .let { if (tbs != null) it.copy(tbs = tbs) else it }
        val request = AddPostRequest(data.copy(common = common, tbs = "", sig = "", bot_conf = data.bot_conf ?: ""))
        val fields = signedParams(commonParams.form(profile), withSig = false)
        val response = try {
            service.addPost(ProtobufBody(request, fields))
        } catch (e: TiebaServerException) {
            (e.response as? AddPostResponse)?.let { checkResponse(it, e.code, e.message.orEmpty()) }
            throw e
        }
        checkResponse(response, code = 0, message = "")
        return checkNotNull(response.data_)
    }

    /**
     * Votes for [optionIds] in a thread's poll. The request carries no common request; the form
     * fields beside it identify the user. An error in the leading data field is thrown as any
     * response's error is.
     */
    suspend fun addPollPost(threadId: Long, forumId: Long, optionIds: List<Int>) {
        val request = AddPollPostRequest(
            AddPollPostRequestData(thread_id = threadId, options = optionIds.joinToString(","), forum_id = forumId),
        )
        val fields = signedParams(commonParams.form(profile, includeTbs = true), withSig = false)
        val response = service.addPollPost(ProtobufBody(request, fields))
        response.error?.takeIf { it.error_code != 0 }?.let { throw TiebaServerException(it.error_code, it.error_msg, response) }
    }

    /**
     * Starts a thread. [data] carries the business fields; the common request, with `tbs`, is
     * filled in here as for [addPost], whose pipeline this shares, and so is `ext`, which repeats
     * whether the thread has pictures and is hidden from the profile.
     *
     * @param contentStatement what the author declares about the content, such as
     * [ContentStatement.ORIGINAL]; null for nothing
     */
    suspend fun addThread(
        data: AddThreadRequestData,
        tbs: String? = null,
        contentStatement: String? = null,
    ): AddThreadResponseData {
        val common = commonParams.protobuf(profile, includeTbs = true)
            .let { if (tbs != null) it.copy(tbs = tbs) else it }
        val ext = threadExt(
            hasPictures = data.content.orEmpty().contains("#(pic,"),
            hidden = data.is_hide == "1",
            contentStatement = contentStatement,
        )
        val request = AddThreadRequest(data.copy(common = common, tbs = "", sig = "", bot_conf = data.bot_conf, ext = ext))
        val fields = signedParams(commonParams.form(profile), withSig = false)
        val response = try {
            service.addThread(ProtobufBody(request, fields))
        } catch (e: TiebaServerException) {
            (e.response as? AddThreadResponse)?.data_?.let { check(it.info, it.anti_stat, it.anti, e.code, e.message.orEmpty(), e.response) }
            throw e
        }
        response.data_.let { check(it?.info, it?.anti_stat, it?.anti, code = 0, message = "", response = response) }
        return checkNotNull(response.data_)
    }

    private fun checkResponse(response: AddPostResponse, code: Int, message: String) {
        val data = response.data_
        check(data?.info, data?.anti_stat, data?.anti, code, message, response)
    }

    /** Throws what a write's [code] and verification fields say went wrong, keeping a refreshed `tbs` first. */
    private fun check(info: PostAntiInfo?, antiStat: Anti?, anti: VcodeInfo?, code: Int, message: String, response: Any?) {
        antiStat?.tbs?.takeIf { it.isNotEmpty() }?.let(sessionProvider::updateTbs)
        val error = writeResponseError(
            code = code,
            message = message,
            needsCaptcha = info?.need_vcode == "1",
            captcha = {
                when {
                    !info?.vcode_md5.isNullOrEmpty() ->
                        CaptchaFields(info!!.vcode_md5, info.vcode_type, info.vcode_pic_url, info.vcode_extra)

                    !anti?.vcode_md5.isNullOrEmpty() -> anti!!.let {
                        CaptchaFields(it.vcode_md5, it.vcode_type, it.vcode_pic_url, it.vcode_extra)
                    }

                    else -> null
                }
            },
            accessState = { info?.access_state },
            response = response,
        )
        if (error != null) throw error
    }
}

/** What an author may declare about a thread's content, as the server names it. */
object ContentStatement {
    const val ORIGINAL = "贴子原创声明"
    const val AI_GENERATED = "贴子含AI内容"
}

/** The `ext` JSON of a new thread, written compactly with its keys in this order. */
internal fun threadExt(hasPictures: Boolean, hidden: Boolean, contentStatement: String?): String = buildString {
    append("{\"need_image\":").append(if (hasPictures) 1 else 0)
    append(",\"is_hide\":").append(if (hidden) 1 else 0)
    append(",\"need_follow_forum\":0")
    if (contentStatement != null) append(",\"content_statement\":\"").append(contentStatement).append('"')
    append('}')
}
