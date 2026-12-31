@file:Suppress("unused", "UNUSED_PARAMETER")

package android.net

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class Uri private constructor(private val raw: String) {
    private val jUri: URI? = runCatching { URI(raw) }.getOrNull()

    val scheme: String? get() = jUri?.scheme
    val host: String? get() = jUri?.host
    val authority: String? get() = jUri?.authority
    val port: Int get() = jUri?.port ?: -1
    val path: String? get() = jUri?.path
    val encodedPath: String? get() = jUri?.rawPath
    val query: String? get() = jUri?.query
    val encodedQuery: String? get() = jUri?.rawQuery
    val fragment: String? get() = jUri?.fragment
    val lastPathSegment: String? get() = jUri?.path?.trimEnd('/')?.substringAfterLast('/')
    val pathSegments: List<String>
        get() = jUri?.path?.split('/')?.filter { it.isNotEmpty() }.orEmpty()

    private fun parseQueryPairs(): List<Pair<String, String>> {
        val q = jUri?.rawQuery ?: return emptyList()
        if (q.isBlank()) return emptyList()
        return q.split('&').mapNotNull { part ->
            if (part.isEmpty()) return@mapNotNull null
            val idx = part.indexOf('=')
            if (idx < 0) {
                URLDecoder.decode(part, "UTF-8") to ""
            } else if (idx == 0) {
                null
            } else {
                URLDecoder.decode(part.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
        }
    }

    fun getQueryParameterNames(): Set<String> =
        parseQueryPairs().mapTo(LinkedHashSet()) { it.first }

    fun getQueryParameters(key: String): List<String> =
        parseQueryPairs().filter { it.first == key }.map { it.second }

    fun getQueryParameter(key: String): String? =
        parseQueryPairs().firstOrNull { it.first == key }?.second

    fun buildUpon(): Builder = Builder(raw)

    override fun toString(): String = raw

    class Builder(initial: String = "") {
        private var base = initial
        private val params = mutableListOf<Pair<String, String>>()

        fun appendQueryParameter(key: String, value: String): Builder {
            params.add(key to value)
            return this
        }

        fun build(): Uri {
            if (params.isEmpty()) return Uri(base)
            val sep = if (base.contains('?')) "&" else "?"
            val q = params.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            return Uri("$base$sep$q")
        }
    }

    companion object {
        @JvmField
        val EMPTY: Uri = Uri("")

        @JvmStatic
        fun parse(uriString: String): Uri = Uri(uriString)

        @JvmStatic
        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

        @JvmStatic
        fun decode(s: String): String = URLDecoder.decode(s, "UTF-8")
    }
}
