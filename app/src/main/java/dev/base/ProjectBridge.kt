package dev.base

import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView
import org.json.JSONObject

/** Only the approved initial page receives a port. No Java interface on the WebView. */
class ProjectBridge(private val log: (String) -> Unit) {
    private var port: WebMessagePort? = null
    private var ready: (() -> Unit)? = null
    private var session: PythonSession? = null
    private val lines = StringBuilder()
    private var attached = false

    fun page(view: WebView, origin: String) {
        if (attached || view.url?.startsWith(origin) != true) return
        attached = true
        ready = {
            val pair = view.createWebMessageChannel()
            port = pair[0]
            pair[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                override fun onMessage(sender: WebMessagePort, message: WebMessage) {
                    val data = message.data ?: return
                    if (port != null && '\n' !in data && '\r' !in data) session?.respond(data)
                }
            })
            view.postWebMessage(WebMessage("base.rpc.1",arrayOf(pair[1])), Uri.parse(origin))
        }
        connect()
    }

    fun bound(value: PythonSession) {
        session = value
        connect()
    }

    private fun connect() {
        if (session != null) {
            ready?.invoke()
            ready = null
        }
    }

    fun output(chunk: String) {
        lines.append(chunk)
        while (true) {
            val end = lines.indexOf("\n")
            if (end < 0) return
            val line = lines.substring(0,end)
            lines.delete(0,end+1)
            if (line.startsWith("@base:")) {
                runCatching {
                    val response = JSONObject(line.drop(6))
                    require(response.has("id"))
                    port?.postMessage(WebMessage(response.toString()))
                }.onFailure { log("Ошибка сообщения Python: ${it.message}") }
            } else if (line.isNotEmpty()) log(line)
        }
    }

    fun close() {
        ready = null
        session = null
        port?.close()
        port = null
    }
}
