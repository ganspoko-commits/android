package dev.base

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

/** The project contains ordinary ES modules. No network or Android API is needed to run them. */
data class Builtin(val id:String, val title:String, val version:String, val hash:String) {
    val entry = if (id == "three") "three.js" else "rapier.mjs"
    val path = if (id == "three") "lib/three" else "lib/$id/$version"
    val asset = if (id == "three") entry else "$id.mjs"
    val license = if (id == "three") "three.LICENSE.txt" else "rapier.LICENSE.txt"
    val library get() = Library(id,version,"",entry,"")

    fun snippet(from:String):String {
        val depth = from.count { it == '/' }
        val relative = if (depth == 0) "./" else "../".repeat(depth)
        val name = if (id == "three") "* as THREE" else "RAPIER"
        return "import $name from '$relative$path/$entry';" +
            if (id == "three") "" else "\nRAPIER.init().then(() => {\n  // Создайте мир RAPIER.World здесь.\n});\n"
    }

    fun status(folder:File):String {
        val dir = folder.inside(path)
        if (!dir.exists()) return "Доступно офлайн"
        val file = dir.inside(entry)
        if (!file.isFile) return "Папка занята"
        if (!matches(file)) return "Другая сборка в проекте"
        return if (dir.inside(license).isFile) "Установлено" else "Нет файла лицензии"
    }

    private fun matches(file:File):Boolean {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(65536)
            while (true) {
                val n = input.read(bytes)
                if (n < 0) break
                sha.update(bytes,0,n)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) } == hash
    }

    fun install(folder:File, open:(String)->InputStream) {
        val target = folder.inside(path)
        if (target.exists()) {
            require(status(folder) == "Установлено") { "$path занят. Файлы сохранены без изменений." }
            return
        }
        val parent = target.parentFile!!
        parent.mkdirs()
        val tmp = Files.createTempDirectory(parent.toPath(),"component-").toFile()
        try {
            open(asset).use { tmp.inside(entry).replaceFrom(it) }
            require(matches(tmp.inside(entry))) { "Не совпала контрольная сумма $id" }
            open(license).use { tmp.inside(license).replaceFrom(it) }
            require(!target.exists()) { "$path уже существует" }
            Files.move(tmp.toPath(),target.toPath(),ATOMIC_MOVE)
        } finally { tmp.deleteRecursively() }
    }

    companion object {
        val catalog = listOf(
            Builtin("three","Three.js","0.180.0","461a50be0d389d929a86826c9e69db796ce476b7f7e11710211988727285703b"),
            Builtin("rapier2d","Rapier 2D","0.19.3","e4069b4caf6c19404c7de2b9464159b1c8ed272f6a4902191b8a2945ed89a8a4"),
            Builtin("rapier3d","Rapier 3D","0.19.3","bce2c762b440101ebf8cbff038a71fe1884488becd0a53b9a7c0a7e3daf13a2b")
        ).associateBy { it.id }
    }
}
