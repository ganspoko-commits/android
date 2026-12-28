package dev.base

import org.json.JSONObject
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.DigestInputStream
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Each version has its own import path. Never overwrite user libraries. */
data class Library(val name: String, val version: String, val source: String,
                   val entry: String, val sha: String) {
    val component = Builtin.catalog[name]?.takeIf { source.isEmpty() }
    val bundled = component != null
    val remote = source.startsWith("https://")
    val path = component?.path ?: "lib/$name/$version"
    val label = "$name@$version · $path/$entry"

    init {
        val token = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        require(token.matches(name) && token.matches(version)) { "Проверьте имя и версию $name" }
        require(entry.substringAfterLast('.') in listOf("js","mjs","wasm")) { "Неизвестный формат $entry" }
        if (component != null) require(version == component.version && entry == component.entry &&
            (sha.isEmpty() || sha == component.hash)) { "Встроен " + component.title + " " + component.version }
        else require(source.isNotBlank())
        if (remote) {
            val uri = URI(source)
            require(uri.rawAuthority == "cdn.jsdelivr.net" && uri.path.startsWith("/npm/") &&
                uri.query == null && uri.fragment == null) { "Ожидается https://cdn.jsdelivr.net/npm/…" }
        }
        if (remote || sha.isNotEmpty()) require(sha.matches(Regex("[a-f0-9]{64}"))) { "Нужен SHA-256 для $name" }
    }

    fun installed(root: File): Boolean {
        val dest = root.inside(path)
        val file = dest.inside(entry)
        if (!dest.exists()) return false
        require(file.isFile && (bundled || dest.inside(".base-source").let {
            it.isFile && it.readText() == "$source\n$sha\n$entry"
        })) { "Путь занят или изменилось описание $label. Выберите другую версию." }
        if (component != null && (name != "three" || sha.isNotEmpty()))
            require(component.status(root) == "Установлено") { "Изменён компонент $label. Файлы сохранены." }
        return true
    }

    fun install(root: File, online: Boolean, installBuiltin: (Builtin) -> Unit) {
        if (installed(root)) return
        if (component != null) return installBuiltin(component)
        require(!remote || online) { "Офлайн · отсутствует $label" }
        val dest = root.inside(path)
        val parent = dest.parentFile!!
        parent.mkdirs()
        val tmp = Files.createTempDirectory(parent.toPath(), "stage").toFile()
        try {
            val data = tmp.inside("download")
            val digest = MessageDigest.getInstance("SHA-256")
            val connection = if (remote) (URI(source).toURL().openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
            } else null
            try {
                if (connection != null) require(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                val input = connection?.inputStream ?: root.inside(source).inputStream()
                DigestInputStream(input,digest).use { data.replaceFrom(it) }
            } finally { connection?.disconnect() }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            require(sha.isEmpty() || hash == sha) { "SHA-256 не совпадает · $name" }
            val payload = tmp.inside("payload").apply { mkdir() }
            val target = payload.inside(entry)
            if (source.endsWith(".zip",true)) data.inputStream().use { unpack(it,payload) }
            else {
                target.parentFile!!.mkdirs()
                Files.move(data.toPath(),target.toPath())
            }
            require(target.isFile) { "Нет $entry в $source" }
            payload.inside(".base-source").writeText("$source\n$sha\n$entry")
            Files.move(payload.toPath(),dest.toPath(),ATOMIC_MOVE)
        } finally { tmp.deleteRecursively() }
    }
}

class Dependencies(private val root: File) {
    private val config = root.inside("base.json").let { if (it.isFile) JSONObject(it.readText()) else JSONObject() }
    val python = config.optString("python").takeIf { it.isNotBlank() }?.also {
        require(it.endsWith(".py") && root.inside(it).isFile) { "Нет Python-обработчика $it" }
    }
    val libraries = config.let {
        val libs = if (it.has("libraries")) it.getJSONObject("libraries") else JSONObject()
        libs.keys().asSequence().sorted().map { name ->
            val spec = libs.getJSONObject(name)
            Library(name,spec.getString("version"),spec.optString("source"),
                spec.optString("entry",Builtin.catalog[name]?.entry ?: "index.js"),
                spec.optString("sha256").lowercase())
        }.toList()
    }
    val missing get() = libraries.filterNot { it.installed(root) }
    fun report() = libraries.joinToString("\n") { (if (it.installed(root)) "✓ " else "Нужно ") + it.label }
}
