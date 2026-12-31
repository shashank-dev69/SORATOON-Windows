@file:Suppress("unused", "UNUSED_PARAMETER")

package android.net

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class Uri private constructor(private val raw: String) {
    private val jUri: URI? = runCatching { URI(raw) }.getOrNull()

    val scheme: String? get() = jUri?.scheme
    val host: String? get() = jUri?.host
    val path: String? get() = jUri?.path
    val query: String? get() = jUri?.query
    val lastPathSegment: String? get() = jUri?.path?.trimEnd('/')?.substringAfterLast('/')

    fun getQueryParameter(key: String): String? {
        val q = jUri?.rawQuery ?: return null
        return q.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else URLDecoder.decode(part.substring(0, idx), "UTF-8") to URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
            .firstOrNull { it.first == key }?.second
    }

    override fun toString(): String = raw

    companion object {
        @JvmStatic
        fun parse(uriString: String): Uri = Uri(uriString)

        @JvmStatic
        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

        @JvmStatic
        fun decode(s: String): String = URLDecoder.decode(s, "UTF-8")
    }
}
