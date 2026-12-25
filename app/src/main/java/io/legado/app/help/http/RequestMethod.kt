package io.legado.app.help.http

enum class RequestMethod {
    GET,
    POST,
    PUT,
    HEAD;

    /** WebView 将空 HTML 当地址加载，会把已经完成的 PUT 再发成 GET。 */
    internal fun shouldRenderResponse(body: String?): Boolean = this != PUT || !body.isNullOrEmpty()

    companion object {
        fun fromValue(value: String?): RequestMethod = when (value?.uppercase()) {
            "POST" -> POST
            "PUT" -> PUT
            "HEAD" -> HEAD
            else -> GET
        }
    }
}
