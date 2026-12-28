package dev.base

import android.os.Environment
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

@Suppress("DEPRECATION")
fun primaryStorage() = Environment.getExternalStorageDirectory().canonicalFile

fun checkedFolder(path:String): File {
    val root = primaryStorage()
    val folder = File(path).canonicalFile
    require(folder.toPath().startsWith(root.toPath()) && folder != root && folder.isDirectory &&
        folder.canRead() && folder.canWrite()) { "Нет доступа к папке. Проверьте раздел «Доступ»" }
    return folder
}

// Android may expose the same app directory as /data/user/0/... and /data/data/...
fun File.isInternalProject(files: File) = canonicalFile.parentFile == files.resolve("projects").canonicalFile

fun File.projectKey(files: File): String {
    if (isInternalProject(files)) return name
    val digest = MessageDigest.getInstance("SHA-256").digest(canonicalPath.toByteArray())
    return "@external-" + digest.joinToString("") { "%02x".format(it) }
}

fun folderCopy(source: File, parent: File, name: String): File {
    require(name.isNotBlank() && '/' !in name && '\\' !in name)
    val result = parent.inside(name)
    val base = source.canonicalFile
    require(!result.toPath().startsWith(base.toPath())) { "Выберите папку вне проекта" }
    require(!result.exists()) { "Путь уже занят. Задайте другое имя" }
    val stage = Files.createTempDirectory(parent.toPath(),".base-copy-").toFile()
    try {
        base.walkTopDown().onEnter { it.name != ".git" && !Files.isSymbolicLink(it.toPath()) }
            .onFail { _,e -> throw e }.forEach { file ->
                if (file == base || file.name == ".git" || Files.isSymbolicLink(file.toPath())) return@forEach
                val out = stage.inside(file.relativeTo(base).invariantSeparatorsPath)
                if (file.isDirectory) require(out.mkdir())
                else if (file.isFile) file.inputStream().use { out.replaceFrom(it) }
            }
        Files.move(stage.toPath(),result.toPath())
        return result
    } finally { stage.deleteRecursively() }
}
