@file:Suppress("unused", "UNUSED_PARAMETER")

package android.webkit

import android.content.Context
import android.util.AttributeSet
import android.view.View

interface ValueCallback<T> {
    fun onReceiveValue(value: T)
}

interface WebResourceRequest {
    fun getUrl(): android.net.Uri
    fun getMethod(): String
    fun getRequestHeaders(): Map<String, String>
}

open class WebResourceResponse(
    val mimeType: String?,
    val encoding: String?,
    val data: java.io.InputStream?
)

open class WebSettings {
    var javaScriptEnabled: Boolean = true
    var domStorageEnabled: Boolean = true
    var userAgentString: String = ""
    var mediaPlaybackRequiresUserGesture: Boolean = false
    var useWideViewPort: Boolean = true
    var loadWithOverviewMode: Boolean = true
}

open class WebViewClient {
    open fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
    open fun onPageFinished(view: WebView?, url: String?) {}
    open fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? = null
}

open class WebChromeClient

open class CookieManager {
    private val cookies = mutableMapOf<String, String>()
    fun getCookie(url: String?): String? = cookies[url]
    fun setCookie(url: String?, value: String?) { if (url != null && value != null) cookies[url] = value }
    fun setAcceptCookie(accept: Boolean) {}
    fun flush() {}
    companion object {
        private val inst = CookieManager()
        @JvmStatic fun getInstance(): CookieManager = inst
    }
}

open class WebStorage {
    fun deleteAllData() {}
    companion object {
        private val inst = WebStorage()
        @JvmStatic fun getInstance(): WebStorage = inst
    }
}

open class WebView : View {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    val settings: WebSettings = WebSettings()
    var webViewClient: WebViewClient? = null
    var webChromeClient: WebChromeClient? = null

    fun loadUrl(url: String) {}
    fun loadUrl(url: String, headers: Map<String, String>) {}
    fun loadDataWithBaseURL(baseUrl: String?, data: String, mimeType: String?, encoding: String?, historyUrl: String?) {}
    fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
        resultCallback?.onReceiveValue("null")
    }
    fun stopLoading() {}
    fun destroy() {}
    fun clearCache(includeDiskFiles: Boolean) {}

    interface FindListener {
        fun onFindResultReceived(activeMatchOrdinal: Int, numberOfMatches: Int, isDoneCounting: Boolean)
    }
}
