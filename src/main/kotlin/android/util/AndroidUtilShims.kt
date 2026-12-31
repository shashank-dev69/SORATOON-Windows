@file:Suppress("unused", "UNUSED_PARAMETER", "DEPRECATION")

package android.util

import java.util.Base64 as JBase64

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray {
        val decoder = if ((flags and URL_SAFE) != 0) JBase64.getUrlDecoder() else JBase64.getMimeDecoder()
        return decoder.decode(str.trim())
    }

    @JvmStatic
    fun decode(input: ByteArray, flags: Int): ByteArray {
        return decode(String(input, Charsets.UTF_8), flags)
    }

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String {
        var enc = if ((flags and URL_SAFE) != 0) JBase64.getUrlEncoder() else JBase64.getEncoder()
        if ((flags and NO_PADDING) != 0) enc = enc.withoutPadding()
        return enc.encodeToString(input)
    }

    @JvmStatic
    fun encode(input: ByteArray, flags: Int): ByteArray {
        return encodeToString(input, flags).toByteArray(Charsets.UTF_8)
    }
}

object Log {
    @JvmStatic fun d(tag: String?, msg: String?): Int = 0
    @JvmStatic fun i(tag: String?, msg: String?): Int = 0
    @JvmStatic fun w(tag: String?, msg: String?): Int = 0
    @JvmStatic fun w(tag: String?, tr: Throwable?): Int = 0
    @JvmStatic fun w(tag: String?, msg: String?, tr: Throwable?): Int = 0
    @JvmStatic fun e(tag: String?, msg: String?): Int { println("[$tag] $msg"); return 0 }
    @JvmStatic fun e(tag: String?, msg: String?, tr: Throwable?): Int { println("[$tag] $msg: ${tr?.message}"); return 0 }
}

open class DisplayMetrics {
    @JvmField var widthPixels: Int = 1920
    @JvmField var heightPixels: Int = 1080
    @JvmField var density: Float = 1.0f
}

interface AttributeSet
