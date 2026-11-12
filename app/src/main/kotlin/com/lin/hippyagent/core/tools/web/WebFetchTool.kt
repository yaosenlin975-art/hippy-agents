package com.lin.hippyagent.core.tools.web

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lin.hippyagent.core.tools.Tool
import com.lin.hippyagent.core.tools.ToolDefinition
import com.lin.hippyagent.core.tools.ToolParameter
import com.lin.hippyagent.core.tools.ToolResult
import com.lin.hippyagent.core.util.PinnedDns
import com.lin.hippyagent.core.util.UrlSafetyChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class WebFetchTool(private val context: Context) : Tool() {

    override val definition = ToolDefinition(
        name = "web_fetch",
        description = "访问URL获取网页内容。默认使用轻量HTTP请求（速度快），当render_js=true时使用WebView渲染（支持JavaScript动态页面）。适合获取网页文本、API数据、文档内容。",
        parameters = mapOf(
            "url" to ToolParameter("url", "string", "目标URL", true),
            "render_js" to ToolParameter("render_js", "boolean", "是否需要JS渲染（SPA/动态页面设为true），默认false", false, "false"),
            "extract_links" to ToolParameter("extract_links", "boolean", "是否提取页面中的链接列表，默认false", false, "false")
        )
    )

    private val pinnedDns = PinnedDns()

    private val client = OkHttpClient.Builder()
        .dns(pinnedDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override suspend fun execute(arguments: Map<String, Any>): ToolResult {
        val callId = arguments["callId"] as? String ?: ""
        val url = getRequiredArgument(arguments, "url")
        val renderJs = getOptionalArgument(arguments, "render_js", "false")?.toBooleanStrictOrNull() ?: false
        val extractLinks = getOptionalArgument(arguments, "extract_links", "false")?.toBooleanStrictOrNull() ?: false

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolResult(callId, false, error = "URL must start with http:// or https://")
        }

        // SSRF 检查（WebView 路径无法 PinnedDns，但首重+第二重检查覆盖绝大部分场景）
        if (renderJs) {
            val checkResult = UrlSafetyChecker.check(url)
            if (!checkResult.allowed) {
                return ToolResult(callId, false, error = "URL 安全检查失败: ${checkResult.message}")
            }
        }
        // 非 renderJs 路径的 SSRF 检查在 fetchWithOkHttp 内逐跳执行

        return try {
            if (renderJs) {
                fetchWithWebView(url, extractLinks, callId)
            } else {
                fetchWithOkHttp(url, extractLinks, callId)
            }
        } catch (e: Exception) {
            ToolResult(callId, false, error = "Failed to fetch $url: ${e.message}")
        }
    }

    private suspend fun fetchWithOkHttp(url: String, extractLinks: Boolean, callId: String): ToolResult {
        return withContext(Dispatchers.IO) {
            var currentUrl = url
            var redirects = 0
            val maxRedirects = 5

            while (true) {
                val checkResult = UrlSafetyChecker.check(currentUrl)
                if (!checkResult.allowed) {
                    return@withContext ToolResult(callId, false, error = "URL 安全检查失败: ${checkResult.message}")
                }

                val host = try {
                    URL(currentUrl).host
                } catch (e: Exception) {
                    return@withContext ToolResult(callId, false, error = "无效 URL: ${e.message}")
                }
                pinnedDns.pin(host, checkResult.resolvedIps)

                val request = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .build()

                val response = try {
                    client.newCall(request).execute()
                } catch (e: Exception) {
                    return@withContext ToolResult(callId, false, error = "请求失败: ${e.message}")
                }

                if (response.code in 301..399) {
                    response.close()
                    redirects++
                    if (redirects > maxRedirects) {
                        return@withContext ToolResult(callId, false, error = "超过最大重定向次数 $maxRedirects")
                    }
                    val location = response.header("Location")
                        ?: return@withContext ToolResult(callId, false, error = "重定向无 Location 头")
                    currentUrl = try {
                        URL(URL(currentUrl), location).toString()
                    } catch (e: Exception) {
                        return@withContext ToolResult(callId, false, error = "重定向 URL 解析失败: ${e.message}")
                    }
                    continue
                }

                val responseBody = response.body
                if (responseBody == null) {
                    response.close()
                    return@withContext ToolResult(callId, false, error = "Empty response (HTTP ${response.code})")
                }
                if (!response.isSuccessful) {
                    val err = "HTTP ${response.code}: ${response.message}"
                    responseBody.close()
                    return@withContext ToolResult(callId, false, error = err)
                }
                val declaredLength = responseBody.contentLength()
                if (declaredLength > MAX_BODY_BYTES) {
                    responseBody.close()
                    return@withContext ToolResult(callId, false, error = "响应过大: Content-Length $declaredLength 字节超过 ${MAX_BODY_BYTES} 上限，已中止下载")
                }
                // M15：限长读取，超限返回 null；use 保证 body 在任何路径下关闭
                val body = responseBody.use { rb ->
                    val charset = rb.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                    readBodyCapped(rb.byteStream(), charset)
                }
                if (body == null) {
                    return@withContext ToolResult(callId, false, error = "响应过大: 超过 ${MAX_BODY_BYTES} 字节读取上限，已中止下载")
                }

                val contentType = response.header("Content-Type", "") ?: ""
                val result = when {
                    contentType.contains("json", ignoreCase = true) -> body
                    contentType.contains("text/plain", ignoreCase = true) -> body
                    else -> {
                        val text = extractTextFromHtml(body)
                        if (extractLinks) {
                            val links = extractLinksFromHtml(body)
                            if (links.isNotEmpty()) {
                                "$text\n\n--- 页面链接 ---\n${links.joinToString("\n")}"
                            } else {
                                text
                            }
                        } else {
                            text
                        }
                    }
                }

                return@withContext ToolResult(callId, true, output = result)
            }

            @Suppress("UNREACHABLE_CODE")
            ToolResult(callId, false, error = "unreachable")
        }
    }

    private suspend fun fetchWithWebView(url: String, extractLinks: Boolean, callId: String): ToolResult {
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<ToolResult> { cont ->
                val webView = WebView(context)
                webView.settings.javaScriptEnabled = true
                webView.settings.domStorageEnabled = true
                webView.settings.userAgentString = DESKTOP_UA
                webView.settings.loadWithOverviewMode = true
                webView.settings.useWideViewPort = true

                var timeoutRunnable: Runnable? = null
                val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, pageUrl: String?) {
                        super.onPageFinished(view, pageUrl)
                        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }

                        view?.evaluateJavascript(
                            if (extractLinks) JS_EXTRACT_TEXT_AND_LINKS else JS_EXTRACT_TEXT
                        ) { result ->
                            val output = parseJsResult(result)
                            webView.destroy()
                            if (cont.isActive) {
                                cont.resume(ToolResult(callId, true, output = output))
                            }
                        }
                    }

                    override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                        timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
                        webView.destroy()
                        if (cont.isActive) {
                            cont.resume(ToolResult(callId, false, error = "WebView error: $description"))
                        }
                    }
                }

                val runnable = Runnable {
                    webView.evaluateJavascript(
                        if (extractLinks) JS_EXTRACT_TEXT_AND_LINKS else JS_EXTRACT_TEXT
                    ) { result ->
                        val output = parseJsResult(result)
                        webView.destroy()
                        if (cont.isActive) {
                            cont.resume(ToolResult(callId, true, output = output))
                        }
                    }
                }
                timeoutRunnable = runnable
                timeoutHandler.postDelayed(runnable, 20_000)

                webView.loadUrl(url)

                cont.invokeOnCancellation {
                    timeoutRunnable?.let { timeoutHandler.removeCallbacks(it) }
                    webView.destroy()
                }
            }
        }
    }

    private fun extractTextFromHtml(html: String): String {
        var text = html
            .replace(SCRIPT_STYLE_REGEX, "")
            .replace(HTML_TAG_REGEX, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

        if (text.length > MAX_OUTPUT) {
            text = text.substring(0, MAX_OUTPUT) + "\n\n[... 内容过长，已截断，共 ${text.length} 字符]"
        }
        return text
    }

    private fun extractLinksFromHtml(html: String): List<String> {
        val links = mutableListOf<String>()
        val matcher = LINK_PATTERN.matcher(html)
        var count = 0
        while (matcher.find() && count < 30) {
            val href = matcher.group(1) ?: continue
            val text = matcher.group(2)?.trim() ?: ""
            if (href.startsWith("http") && text.length > 2) {
                links.add("- $text → $href")
                count++
            }
        }
        return links
    }

    private fun parseJsResult(result: String?): String {
        if (result.isNullOrBlank() || result == "null" || result == "undefined") {
            return "[页面无文本内容]"
        }
        var text = result
            .trimStart('"')
            .trimEnd('"')
            .replace("\\n", "\n")
            .replace("\\t", " ")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")

        if (text.length > MAX_OUTPUT) {
            text = text.substring(0, MAX_OUTPUT) + "\n\n[... 内容过长，已截断，共 ${text.length} 字符]"
        }
        return text
    }

    companion object {
        private const val MAX_OUTPUT = 50_000
        internal const val MAX_BODY_BYTES = 2 * 1024 * 1024
        private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        /**
         * M15：响应体限长读取。
         * - 最多读入 MAX_BODY_BYTES 字节；读满后再探测 1 字节判定是否被截断；
         * - 超限返回 null（调用方按失败处理），从流最多取 MAX_BODY_BYTES+1 字节，不全量读；
         * - stream 在任何返回路径下关闭。
         */
        internal fun readBodyCapped(stream: InputStream, charset: java.nio.charset.Charset): String? {
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream(64 * 1024)
            var total = 0
            stream.use { input ->
                while (total < MAX_BODY_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES - total))
                    if (read < 0) {
                        return String(out.toByteArray(), charset)
                    }
                    total += read
                    out.write(buffer, 0, read)
                }
                if (input.read() != -1) {
                    return null
                }
            }
            return String(out.toByteArray(), charset)
        }
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val SCRIPT_STYLE_REGEX = Regex("<(script|style)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val LINK_PATTERN = java.util.regex.Pattern.compile("<a[^>]+href=\"(https?://[^\"]+)\"[^>]*>([^<]+)</a>", java.util.regex.Pattern.DOTALL)

        private const val JS_EXTRACT_TEXT = """
            (function() {
                var body = document.body;
                if (!body) return '';
                var clone = body.cloneNode(true);
                var scripts = clone.querySelectorAll('script, style, noscript');
                scripts.forEach(function(s) { s.remove(); });
                return clone.innerText || '';
            })()
        """

        private const val JS_EXTRACT_TEXT_AND_LINKS = """
            (function() {
                var body = document.body;
                if (!body) return '';
                var clone = body.cloneNode(true);
                var scripts = clone.querySelectorAll('script, style, noscript');
                scripts.forEach(function(s) { s.remove(); });
                var text = clone.innerText || '';
                var links = Array.from(document.querySelectorAll('a[href]'))
                    .filter(function(a) { return a.href.startsWith('http'); })
                    .slice(0, 30)
                    .map(function(a) { return '- ' + (a.textContent.trim() || a.href) + ' → ' + a.href; })
                    .join('\n');
                return text + '\n\n--- 页面链接 ---\n' + links;
            })()
        """
    }
}
