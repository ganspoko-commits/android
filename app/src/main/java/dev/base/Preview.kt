package dev.base

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import java.io.File
import java.net.URLConnection
import java.util.UUID
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
fun preview(context: Context, root: File, entry: String, log: (String) -> Unit): WebView {
    val host = "${UUID.randomUUID()}.invalid"
    val origin = "https://$host/"
    return WebView(context).apply {
        // Old Chromium versions only permit WASM via the broader eval directive.
        // Never relax the restriction for unknown WebView providers.
        val major = WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull()
        val wasmPolicy = if (major != null && major < 97) "'unsafe-eval'" else "'wasm-unsafe-eval'"
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                log("${message.lineNumber()} · ${message.message()}")
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) =
                !r.url.toString().startsWith(origin)

            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse {
                return try {
                    require(r.url.toString().startsWith(origin))
                    val path = r.url.path!!.removePrefix("/")
                    val wrapper = path.isEmpty()
                    val mime = when (path.substringAfterLast('.')) {
                        "", "html", "htm" -> "text/html"
                        "mjs", "js" -> "text/javascript"
                        "wasm" -> "application/wasm"
                        "css" -> "text/css"
                        else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
                    }
                    val input = if (wrapper) {
                        val src = JSONObject.quote("/" + android.net.Uri.encode(entry, "/"))
                        "<!doctype html><meta charset=utf-8><script type=module>import $src</script>".byteInputStream()
                    } else root.inside(path).inputStream()
                    WebResourceResponse(mime, null, 200, "OK", mapOf(
                        "Content-Security-Policy" to "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' $wasmPolicy blob:; style-src 'self' 'unsafe-inline'; frame-src 'none'; form-action 'none'; object-src 'none'",
                        "Cache-Control" to "no-store"
                    ), input)
                } catch (_: Exception) {
                    WebResourceResponse("text/plain", "UTF-8", 404, "Missing", emptyMap(), null)
                }
            }
        }
        loadUrl(origin + if (entry.endsWith(".js") || entry.endsWith(".mjs")) "" else android.net.Uri.encode(entry, "/"))
    }
}
