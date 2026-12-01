package io.legado.app.data.entities.rule

import android.os.Parcelable
import com.google.gson.JsonDeserializer
import com.google.gson.JsonSyntaxException
import io.legado.app.utils.INITIAL_GSON
import kotlinx.parcelize.Parcelize

@Parcelize
data class ReviewRule(
    /**
     * 离线抓取时使用的数据协议。
     *
     * 空值表示「按页面特征自动识别」——抓取层会先看评论页 URL 与 HTML 特征，
     * 认不出再退回整页快照。取值目前只有 `idea_comment`（已验证的段评 JSON 协议），
     * 见 [io.legado.app.help.review.ReviewDataCapture]。
     *
     * 显式声明的意义：有些源的评论页 HTML 特征不稳定（A/B 版本、登录态差异），
     * 自动识别会误判，此时书源作者可以直接钉死协议。
     */
    var snapshotProtocol: String? = null,
    var reviewUrl: String? = null,          // 段评URL
    var avatarRule: String? = null,         // 段评发布者头像
    var contentRule: String? = null,        // 段评内容
    var postTimeRule: String? = null,       // 段评发布时间
    var reviewQuoteUrl: String? = null,     // 获取段评回复URL

    // 这些功能将在以上功能完成以后实现
    var voteUpUrl: String? = null,          // 点赞URL
    var voteDownUrl: String? = null,        // 点踩URL
    var postReviewUrl: String? = null,      // 发送回复URL
    var postQuoteUrl: String? = null,       // 发送回复段评URL
    var deleteUrl: String? = null,          // 删除段评URL
) : Parcelable {

    companion object {

        val jsonDeserializer = JsonDeserializer<ReviewRule?> { json, _, _ ->
            when {
                json.isJsonObject -> INITIAL_GSON.fromJson(json, ReviewRule::class.java)
                json.isJsonPrimitive -> runCatching {
                    INITIAL_GSON.fromJson(json.asString, ReviewRule::class.java)
                }.getOrElse {
                    if (it is JsonSyntaxException || it is ClassCastException) {
                        ReviewRule(contentRule = json.asString)
                    } else {
                        throw it
                    }
                }
                else -> null
            }
        }

    }

}
