package dev.base

import java.io.File

private val simple = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]*(==[a-zA-Z0-9.+!_]+)?")
private fun normalized(name: String) = name.lowercase().replace(Regex("[-_.]+"), "-")

data class Requirements(val missing: List<String>, val manual: List<String>) {
    fun summary(): String = buildString {
        if (missing.isNotEmpty()) append("Установить через pkg sync — ${missing.joinToString()}\n")
        if (manual.isNotEmpty()) append("Требуют ручной проверки — ${manual.joinToString()}\n")
    }
}

fun Wheels.check(project: File): Requirements {
    val file = project.inside("requirements.txt")
    if (!file.isFile) return Requirements(emptyList(),emptyList())
    val active = root.listFiles().orEmpty().mapNotNull { dir ->
        val marker = dir.resolve("active")
        if (!marker.isFile) return@mapNotNull null
        val wheel = marker.readText()
        if (!dir.inside(wheel).isFile) return@mapNotNull null
        normalized(wheel.substringBefore('-')) to wheel.substringAfter('-').substringBefore('-')
    }.toMap()
    val missing = linkedSetOf<String>()
    val manual = linkedSetOf<String>()
    file.forEachLine {
        val spec = it.substringBefore('#').trim()
        if (spec.isEmpty()) return@forEachLine
        if (!simple.matches(spec)) manual += spec
        else {
            val current = active[normalized(spec.substringBefore("=="))]
            if (current == null || ("==" in spec && current != spec.substringAfter("=="))) missing += spec
        }
    }
    return Requirements(missing.toList(),manual.toList())
}
