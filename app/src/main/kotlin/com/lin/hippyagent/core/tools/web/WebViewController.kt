package com.lin.hippyagent.core.tools.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * WebView 实例管理器 — 管理 WebView 生命周期与导航
 *
 * 线程契约：WebView 的构造、loadUrl、evaluateJavascript、measure/layout、destroy
 * 全部在 Dispatchers.Main 上执行（WebView 要求同一 Looper 线程）。
 *
 * 超时契约：navigate/evaluateJs 都有上限，页面不回调或 WebView 被销毁时不会让调用方永久挂起。
 *
 * 参考: OpenClaw agent-browser/browser.ts BrowserManager 类
 * 复用现有 WebFetchTool.kt 的 WebView 初始化模式
 * (core/tools/web/WebFetchTool.kt:108-145)
 */
class WebViewController(
    private val context: Context,
    private val navigateTimeoutMs: Long = DEFAULT_NAVIGATE_TIMEOUT_MS,
    private val evaluateTimeoutMs: Long = DEFAULT_EVALUATE_TIMEOUT_MS
) {
    private var webView: WebView? = null
    private val mutex = Mutex()

    /** destroy 时用于唤醒在途等待，避免调用方永久挂起 */
    private val abortHandlers = mutableSetOf<(String) -> Unit>()

    /** 导航结果 */
    data class NavigationResult(
        val url: String = "",
        val title: String = "",
        val success: Boolean,
        val error: String? = null
    )

    /** 创建/获取 WebView 实例（懒初始化，构造必须发生在主线程） */
    suspend fun getOrCreate(): WebView = mutex.withLock {
        webView ?: withContext(Dispatchers.Main) { createWebView() }.also { webView = it }
    }

    /** 导航到 URL */
    suspend fun navigate(url: String): NavigationResult {
        val wv = getOrCreate()
        val deferred = CompletableDeferred<NavigationResult>()
        val abort: (String) -> Unit = { reason ->
            deferred.complete(NavigationResult(url = url, success = false, error = reason))
        }
        registerAbort(abort)
        try {
            withContext(Dispatchers.Main) {
                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, pageUrl: String?) {
                        deferred.complete(
                            NavigationResult(
                                url = pageUrl ?: url,
                                title = wv.title ?: "",
                                success = true
                            )
                        )
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        errorCode: Int,
                        description: String?,
                        failingUrl: String?
                    ) {
                        deferred.complete(
                            NavigationResult(
                                success = false,
                                error = "WebView error ($errorCode): $description"
                            )
                        )
                    }
                }
                wv.loadUrl(url)
            }

            return withTimeoutOrNull(navigateTimeoutMs) { deferred.await() }
                ?: NavigationResult(
                    url = url,
                    success = false,
                    error = "导航超时（${navigateTimeoutMs}ms 未收到 onPageFinished/onReceivedError）"
                )
        } finally {
            unregisterAbort(abort)
        }
    }

    /** 执行 JS 并返回结果 */
    suspend fun evaluateJs(script: String): String? {
        val wv = getOrCreate()
        val deferred = CompletableDeferred<String?>()
        val abort: (String) -> Unit = { reason ->
            Timber.w("evaluateJavascript aborted: %s", reason)
            deferred.complete(null)
        }
        registerAbort(abort)
        try {
            withContext(Dispatchers.Main) {
                wv.evaluateJavascript(script) { result ->
                    deferred.complete(parseJsResult(result))
                }
            }

            val result = withTimeoutOrNull(evaluateTimeoutMs) { deferred.await() }
            if (result == null) {
                Timber.w("evaluateJavascript 超时或无结果（%dms），脚本长度=%d", evaluateTimeoutMs, script.length)
            }
            return result
        } finally {
            unregisterAbort(abort)
        }
    }

    /**
     * 截图并落盘到应用缓存目录，返回文件绝对路径；失败返回 null。
     *
     * 不再写公共 Pictures 目录：Android 10+ scoped storage 会静默失败，
     * 之前会返回「已保存」但文件实际不存在。
     */
    suspend fun saveScreenshot(): String? {
        val bitmap = screenshot() ?: return null
        return try {
            val dir = java.io.File(context.cacheDir, "browser_screenshots").apply { mkdirs() }
            val file = java.io.File(dir, "screenshot_${System.currentTimeMillis()}.png")
            val written = file.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            if (!written || !file.exists() || file.length() == 0L) {
                file.delete()
                null
            } else {
                file.absolutePath
            }
        } catch (e: Exception) {
            Timber.w(e, "保存截图失败")
            null
        } finally {
            bitmap.recycle()
        }
    }

    /** 截图（按固定视口尺寸 measure/layout，避免读取未 attach WebView 的 1x1 尺寸） */
    suspend fun screenshot(): Bitmap? = withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
        )
        wv.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        val bitmap = Bitmap.createBitmap(VIEWPORT_WIDTH, VIEWPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        wv.draw(Canvas(bitmap))
        bitmap
    }

    /** 返回 */
    suspend fun goBack(): Boolean {
        val wv = getOrCreate()
        return withContext(Dispatchers.Main) {
            if (wv.canGoBack()) {
                wv.goBack()
                true
            } else false
        }
    }

    /** 前进 */
    suspend fun goForward(): Boolean {
        val wv = getOrCreate()
        return withContext(Dispatchers.Main) {
            if (wv.canGoForward()) {
                wv.goForward()
                true
            } else false
        }
    }

    /** 关闭并销毁 WebView — 线程安全，且在途调用立即返回而不是永久等待 */
    suspend fun destroy() {
        abortAll("WebView 已销毁")
        mutex.withLock {
            val wv = webView ?: return
            webView = null
            withContext(Dispatchers.Main) {
                wv.stopLoading()
                wv.destroy()
            }
        }
    }

    private fun registerAbort(action: (String) -> Unit) {
        synchronized(abortHandlers) { abortHandlers.add(action) }
    }

    private fun unregisterAbort(action: (String) -> Unit) {
        synchronized(abortHandlers) { abortHandlers.remove(action) }
    }

    private fun abortAll(reason: String) {
        val pending = synchronized(abortHandlers) {
            abortHandlers.toList().also { abortHandlers.clear() }
        }
        pending.forEach { it(reason) }
    }

    private fun createWebView(): WebView {
        val wv = WebView(context)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.useWideViewPort = true
        wv.settings.userAgentString = MOBILE_UA
        wv.layoutParams = ViewGroup.LayoutParams(1, 1)
        return wv
    }

    private fun parseJsResult(result: String?): String? {
        if (result.isNullOrBlank() || result == "null" || result == "undefined") return null
        return result
            .trimStart('"')
            .trimEnd('"')
            .replace("\\n", "\n")
            .replace("\\t", " ")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    companion object {
        private const val DEFAULT_NAVIGATE_TIMEOUT_MS = 15_000L
        private const val DEFAULT_EVALUATE_TIMEOUT_MS = 10_000L
        private const val VIEWPORT_WIDTH = 1080
        private const val VIEWPORT_HEIGHT = 1920

        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.230 Mobile Safari/537.36"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
