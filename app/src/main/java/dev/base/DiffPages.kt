package dev.base

/** Retain offsets into the actual patch. Only materialize one screen of the diff. */
data class DiffPart(val value:String,val start:Int,val end:Int,val sign:String,val color:Int)

class DiffPages(plan:Update) {
    val pages = mutableListOf<List<DiffPart>>()
    init {
        var page = mutableListOf<DiffPart>()
        var remaining = 8192
        fun next() {
            if (page.isNotEmpty()) pages.add(page)
            page = mutableListOf()
            remaining = 8192
        }
        fun emit(value:String,sign:String,color:Int) {
            var start = 0
            while (start < value.length) {
                if (remaining < 64 || page.size >= 100) next()
                var end = start + minOf(remaining,value.length-start)
                if (end < value.length && value[end-1].isHighSurrogate()) end--
                page.add(DiffPart(value,start,end,sign,color))
                remaining -= end-start
                start = end
            }
        }
        for (c in plan.changes) {
            val kind = when { c.before == null -> "Создать"; c.after == null -> "Удалить"; else -> "Изменить" }
            emit(kind + " · " + c.path,"",0xffffd087.toInt())
            var cursor = 0
            var number = 1
            for (block in c.blocks) {
                while (cursor < block.offset) if (c.before!![cursor++] == '\n') number++
                emit("Строка $number · −" + block.old.length + "  +" + block.replacement.length,"",0xff9fbcdf.toInt())
                emit(block.old,"− ",0xffffa7a7.toInt())
                emit(block.replacement,"+ ",0xff81e7c2.toInt())
            }
        }
        next()
    }
}
