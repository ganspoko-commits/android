package dev.base

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import java.io.File
import java.net.URLConnection
import java.security.MessageDigest
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
fun preview(context: MainActivity, root: File, entry: String, log: (String) -> Unit, graphics: Boolean = false, bridge: ProjectBridge? = null): WebView {
    // Distinct storage for every project and each installed module version.
    val key = root.canonicalFile.relativeTo(context.filesDir.canonicalFile).invariantSeparatorsPath + if (graphics) "/.viewer/" else ""
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
    val host = digest.take(24).joinToString("") { "%02x".format(it) } + ".invalid"
    val origin = "https://$host/"
    return WebView(context).apply {
        // Old Chromium versions only permit WASM via the broader eval directive.
        // Never relax the restriction for unknown WebView providers.
        val major = WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull()
        val wasmPolicy = if (major != null && major < 97) "'unsafe-eval'" else "'wasm-unsafe-eval'"
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setGeolocationEnabled(true)
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        val web = this
        webChromeClient = object : WebChromeClient() {
            private var pending: PermissionRequest? = null
            private var location: GeolocationPermissions.Callback? = null
            private fun active(site:String) = !graphics && web.isAttachedToWindow &&
                web.url?.startsWith(origin) == true && site.trimEnd('/') == origin.trimEnd('/')

            override fun onPermissionRequest(request: PermissionRequest) {
                val site = request.origin.toString()
                val capabilities = request.resources
                val names = capabilities.mapNotNull {
                    when (it) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                        else -> null
                    }
                }
                if (!active(site) || pending != null || names.isEmpty() || names.size != capabilities.size) {
                    request.deny()
                    return
                }
                pending = request
                context.access.web(root.name,names,{ pending === request && active(site) }) { ok ->
                    if (pending === request && web.isAttachedToWindow) {
                        if (ok) request.grant(capabilities) else request.deny()
                    }
                    if (pending === request) pending = null
                }
            }
            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pending === request) pending = null
            }

            override fun onGeolocationPermissionsShowPrompt(site:String, callback:GeolocationPermissions.Callback) {
                if (!active(site) || location != null) return callback.invoke(site,false,false)
                location = callback
                context.access.web(root.name,listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION),
                    { location === callback && active(site) }) { ok ->
                    if (location === callback && web.isAttachedToWindow) callback.invoke(site,ok,false)
                    if (location === callback) location = null
                }
            }
            override fun onGeolocationPermissionsHidePrompt() { location = null }

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val source = message.sourceId().orEmpty().substringBefore('?').substringBefore('#')
                val path = if (source.startsWith(origin)) android.net.Uri.decode(source.removePrefix(origin)) else ""
                log("[${message.messageLevel()}] ${path.ifEmpty { entry }}:${message.lineNumber()} · ${message.message()}")
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (url.startsWith(origin)) bridge?.page(view,origin)
            }

            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) =
                bridge != null || !r.url.toString().startsWith(origin)

            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse {
                return try {
                    require(r.url.toString().startsWith(origin))
                    val path = r.url.path!!.removePrefix("/")
                    val wrapper = path.isEmpty()
                    val asset = if (graphics) when (path) {
                        "__base/view.html" -> "view.html"
                        "__base/view.js" -> "view.js"
                        "__base/lib/three/three.js" -> "three.js"
                        else -> null
                    } else null
                    val mime = when (path.substringAfterLast('.')) {
                        "", "html", "htm" -> "text/html"
                        "mjs", "js" -> "text/javascript"
                        "glb" -> "model/gltf-binary"
                        "gltf" -> "model/gltf+json"
                        "wasm" -> "application/wasm"
                        "css" -> "text/css"
                        "json" -> "application/json"
                        "svg" -> "image/svg+xml"
                        "woff2" -> "font/woff2"
                        else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
                    }
                    val input = if (path == "__base/bridge.js") context.assets.open("bridge.js")
                    else if (path == "__base/resources.js") context.assets.open("resources.js")
                    else if (asset != null) context.assets.open("graphics/$asset") else if (wrapper && !graphics) {
                        val src = JSONObject.quote("/" + android.net.Uri.encode(entry, "/"))
                        "<!doctype html><meta charset=utf-8><script type=module>import $src</script>".byteInputStream()
                    } else dev.base.player.Slice.open(root.inside(path).inputStream(), r.url.getQueryParameter("__base_slice"))
                    WebResourceResponse(mime, null, 200, "OK", mapOf(
                        "Content-Security-Policy" to "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' $wasmPolicy blob:; style-src 'self' 'unsafe-inline'; frame-src 'none'; form-action 'none'; object-src 'none'",
                        "Cache-Control" to "no-store"
                    ), input)
                } catch (_: Exception) {
                    WebResourceResponse("text/plain", "UTF-8", 404, "Missing", emptyMap(), null)
                }
            }
        }
        loadUrl(origin + if (graphics) "__base/view.html#" + android.net.Uri.encode(entry)
            else if (entry.endsWith(".js") || entry.endsWith(".mjs")) "" else android.net.Uri.encode(entry, "/"))
    }
}
