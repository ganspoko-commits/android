package dev.base

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

fun environment(files: File, project: File) =
    files.resolve("environments").inside(project.projectKey(files)).apply { mkdirs() }

// Use Android's TLS trust store, with network access limited to PyPI's two endpoints.
class PyPI {
    private fun connect(url: URL, host: String): HttpsURLConnection {
        require(url.protocol == "https" && url.host == host && url.port == -1)
        return (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 30000
        }
    }

    fun index(name: String): String {
        require(name.matches(Regex("[a-z0-9-]+")))
        val conn = connect(URL("https://pypi.org/simple/$name/"),"pypi.org")
        conn.setRequestProperty("Accept","application/vnd.pypi.simple.v1+json")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    fun download(url: String, destination: String) {
        val conn = connect(URL(url),"files.pythonhosted.org")
        require(conn.responseCode == 200) { "PyPI HTTP ${conn.responseCode}" }
        conn.inputStream.use { File(destination).replaceFrom(it) }
    }
}

data class Analysis(val missing: List<String>, val imports: List<String>) {
    fun summary() = listOfNotNull(
        missing.takeIf { it.isNotEmpty() }?.let { "pkg sync — ${it.joinToString()}" },
        imports.takeIf { it.isNotEmpty() }?.let { "Проверьте импорты — ${it.joinToString()}" }
    ).joinToString("\n")
}

class Packages(private val context: Context) {
    private val manager by lazy {
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
        Python.getInstance().getModule("base_packages")
    }

    fun check(folder: File, entry: String): Analysis {
        val result = JSONObject(manager.callAttr("inspect_project", folder.path,
            environment(context.filesDir,folder).path,entry).toString())
        fun strings(key: String) = result.getJSONArray(key).let { array ->
            List(array.length()) { array.getString(it) }
        }
        return Analysis(strings("missing"),strings("imports"))
    }

    fun manage(folder: File, action: String, arg: String = "", online: Boolean = false): String {
        return manager.callAttr("manage",folder.path,environment(context.filesDir,folder).path,
            action,arg,if (online) PyPI() else null).toString()
    }
}
