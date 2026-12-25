package io.legado.app.help.http

enum class RequestMethod {
    GET,
    POST,
    PUT,
    HEAD;

    companion object {
        fun fromValue(value: String?): RequestMethod = when (value?.uppercase()) {
            "POST" -> POST
            "PUT" -> PUT
            "HEAD" -> HEAD
            else -> GET
        }
    }
}
