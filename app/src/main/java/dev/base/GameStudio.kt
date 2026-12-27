package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import org.json.JSONObject
import java.io.File
import kotlin.math.*

fun createGame(context: Context, store: Store, name: String) = store.create(name) { dir ->
    for (file in listOf("index.html","game.js","scene.json")) {
        context.assets.open("orbit/$file").use { dir.inside(file).replaceFrom(it) }
    }
    dir.resolve("assets").mkdirs()
}

fun File.thumbnail(): Bitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, size)
    size.inSampleSize = 1
    while (max(size.outWidth,size.outHeight) / size.inSampleSize > 768) size.inSampleSize *= 2
    size.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(path,size)
}

private val names = mapOf("player" to "Корабль","rock" to "Астероид","crystal" to "Кристалл")

class Level(context: Context, val data: JSONObject, private val folder: File) : View(context) {
    private val objects = data.getJSONArray("objects")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sprites = mutableMapOf<String,Bitmap?>()
    private var selected = 0
    private var zoom = 1f
    private var leftEdge = 0f
    private var topEdge = 0f
    private var dragging = false
    private var dx = 0f
    private var dy = 0f
    private val current get() = objects.getJSONObject(selected)
    var changed: (String) -> Unit = {}

    init {
        contentDescription = "Карта уровня"
        require(data.getString("format") == "base-2d-v1") { "Нужна сцена base-2d-v1" }
        require((0 until objects.length()).count { objects.getJSONObject(it).getString("type") == "player" } == 1)
        for (i in 0 until objects.length()) {
            val obj = objects.getJSONObject(i)
            require(obj.getString("type") in names && obj.getDouble("x").isFinite() && obj.getDouble("y").isFinite())
        }
    }

    private fun sprite(path: String): Bitmap? {
        if (path.isBlank()) return null
        if (!sprites.containsKey(path)) {
            sprites[path] = runCatching { folder.inside(path).thumbnail() }.getOrNull()
        }
        return sprites[path]
    }

    fun refresh() {
        changed("${names[current.getString("type")]}  ·  x ${current.getInt("x")}   y ${current.getInt("y")}")
        invalidate()
    }

    fun add(type: String) {
        objects.put(JSONObject().put("type",type).put("x",180).put("y",270))
        selected = objects.length()-1
        refresh()
    }

    fun remove() {
        if (current.getString("type") == "player") return notifyUser("Стартовая точка нужна для запуска")
        objects.remove(selected)
        selected = 0
        refresh()
    }

    private fun notifyUser(text: String) = Toast.makeText(context,text,Toast.LENGTH_SHORT).show()

    fun chooseSprite() {
        val options = folder.inside("assets").listFiles().orEmpty().filter {
            it.isFile && it.extension.lowercase() in imageTypes && !java.nio.file.Files.isSymbolicLink(it.toPath())
        }.map { it.name }.sorted()
        if (options.isEmpty() && !current.has("sprite")) return notifyUser("Добавьте изображение через «Ресурсы»")
        AlertDialog.Builder(context).setTitle("Спрайт объекта")
            .setItems((listOf("Стандартный") + options).toTypedArray()) { _, i ->
                if (i == 0) current.remove("sprite") else current.put("sprite", "assets/" + options[i-1])
                refresh()
            }.show()
    }

    fun validate() {
        require((0 until objects.length()).any { objects.getJSONObject(it).getString("type") == "crystal" }) {
            "Добавьте хотя бы один кристалл"
        }
    }

    override fun onSizeChanged(w: Int,h: Int,oldW: Int,oldH: Int) {
        zoom = min(w/360f,h/540f)
        leftEdge = (w-360*zoom)/2
        topEdge = (h-540*zoom)/2
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(leftEdge,topEdge)
        canvas.scale(zoom,zoom)
        canvas.clipRect(0f,0f,360f,540f)
        canvas.drawColor(0xff111e38.toInt())
        paint.color = 0xff253656.toInt()
        paint.strokeWidth = 0.7f
        for (x in 0..360 step 30) canvas.drawLine(x.toFloat(),0f,x.toFloat(),540f,paint)
        for (y in 0..540 step 30) canvas.drawLine(0f,y.toFloat(),360f,y.toFloat(),paint)
        for (i in 0 until objects.length()) {
            val obj = objects.getJSONObject(i)
            val x = obj.getDouble("x").toFloat()
            val y = obj.getDouble("y").toFloat()
            val type = obj.getString("type")
            val r = when(type) { "player" -> 16f; "rock" -> 20f; else -> 12f }
            val bitmap = sprite(obj.optString("sprite"))
            canvas.save()
            canvas.translate(x,y)
            paint.style = Paint.Style.FILL
            if (bitmap != null) canvas.drawBitmap(bitmap,null,RectF(-r,-r,r,r),paint)
            else when (type) {
                "rock" -> {
                    paint.color = 0xffce827e.toInt()
                    canvas.drawCircle(0f,0f,r,paint)
                    paint.color = 0xff995d6b.toInt()
                    canvas.drawCircle(-5f,-5f,6f,paint)
                }
                "player" -> {
                    paint.color = Color.WHITE
                    canvas.drawPath(Path().apply {
                        moveTo(0f,-16f); lineTo(14f,13f); lineTo(0f,8f); lineTo(-14f,13f); close()
                    }, paint)
                }
                else -> {
                    paint.color = 0xff59ebc2.toInt()
                    canvas.rotate(45f)
                    canvas.drawRect(-8f,-8f,8f,8f,paint)
                }
            }
            if (i == selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.color = 0xffffd681.toInt()
                canvas.drawCircle(0f,0f,r+6f,paint)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (zoom <= 0f) return false
        val x = (event.x-leftEdge)/zoom
        val y = (event.y-topEdge)/zoom
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                selected = (objects.length()-1 downTo 0).firstOrNull {
                    val obj = objects.getJSONObject(it)
                    hypot(obj.getDouble("x")-x,obj.getDouble("y")-y) < 25
                } ?: return false
                dx = current.getInt("x")-x
                dy = current.getInt("y")-y
                dragging = true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (dragging) {
                current.put("x",((x+dx)/5).roundToInt().coerceIn(4,68)*5)
                current.put("y",((y+dy)/5).roundToInt().coerceIn(12,98)*5)
                if (event.actionMasked == MotionEvent.ACTION_UP) { dragging = false; performClick() }
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        refresh()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

val imageTypes = setOf("png","jpg","jpeg","webp","bmp","gif")

fun Activity.design(folder: File, data: JSONObject, commit: (String, Boolean) -> Unit) {
    val dialog = Dialog(this,android.R.style.Theme_Material_NoActionBar)
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xff091224.toInt())
        fitsSystemWindows = true
    }
    val level = Level(this,data,folder)
    val status = TextView(this).apply { gravity = Gravity.CENTER; textSize = 16f; setPadding(12,20,12,20) }
    level.changed = { status.text = it }
    level.refresh()
    panel.addView(status)
    panel.addView(level,LinearLayout.LayoutParams(-1,0,1f))
    fun row(vararg actions: Pair<String,()->Unit>) {
        val bar = LinearLayout(this)
        for ((label,act) in actions) bar.addView(Button(this).apply {
            isAllCaps = false
            text = label
            textSize = 13f
            setPadding(0,0,0,0)
            setOnClickListener { act() }
        },LinearLayout.LayoutParams(0,-2,1f))
        panel.addView(bar)
    }
    fun save(play: Boolean) {
        try {
            level.validate()
            commit(data.toString(2),play)
            dialog.dismiss()
        } catch (e: Exception) { Toast.makeText(this,e.message,Toast.LENGTH_LONG).show() }
    }
    row("+ Кристалл" to {level.add("crystal")}, "+ Камень" to {level.add("rock")},
        "Спрайт" to {level.chooseSprite()}, "Удалить" to {level.remove()})
    row("Отмена" to {dialog.dismiss()}, "Сохранить" to {save(false)}, "▶ Играть" to {save(true)})
    dialog.setContentView(panel)
    dialog.show()
}
