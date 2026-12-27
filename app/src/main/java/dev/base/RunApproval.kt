package dev.base

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/** Memory-only convenience for trusted code. This is not a security boundary. */
data class RunApproval(val project: String, val entry: String, val fingerprint: List<Byte>) {
    companion object {
        fun capture(project: File, entry: String, packages: File): RunApproval {
            val state = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(128 * 1024)
            fun visit(path: File) {
                if (Files.isSymbolicLink(path.toPath())) throw IOException("Символическая ссылка: ${path.name}")
                state.update(path.name.toByteArray())
                state.update(0.toByte())
                when {
                    path.isDirectory -> {
                        state.update(1.toByte())
                        val children = path.listFiles() ?: throw IOException("Нет доступа к ${path.name}")
                        children.sortedBy { it.name }.forEach { visit(it) }
                        state.update(0.toByte())
                    }
                    path.isFile -> {
                        state.update(2.toByte())
                        val content = MessageDigest.getInstance("SHA-256")
                        path.inputStream().use { input ->
                            while (true) {
                                val size = input.read(buffer)
                                if (size < 0) break
                                content.update(buffer, 0, size)
                            }
                        }
                        state.update(content.digest())
                    }
                    else -> throw IOException("Необычный тип файла: ${path.name}")
                }
            }
            visit(project)
            visit(packages)
            return RunApproval(project.name, entry, state.digest().toList())
        }
    }
}
