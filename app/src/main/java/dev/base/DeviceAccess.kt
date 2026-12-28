package dev.base

import android.Manifest.permission as P
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

class DeviceAccess(private val host: Activity) {
    private var waiting: (() -> Unit)? = null
    private var current = 0
    private val version get() = Build.VERSION.SDK_INT
    private val visual get() = if (version >= 34)
        listOf(P.READ_MEDIA_IMAGES,P.READ_MEDIA_VIDEO,P.READ_MEDIA_VISUAL_USER_SELECTED)
        else listOf(P.READ_MEDIA_IMAGES,P.READ_MEDIA_VIDEO)
    private val legacy = listOf(P.READ_EXTERNAL_STORAGE,P.WRITE_EXTERNAL_STORAGE)
    fun filesAllowed() = if (version >= 30) android.os.Environment.isExternalStorageManager()
        else legacy.all(::granted)

    private fun settings() {
        val uri = Uri.parse("package:"+host.packageName)
        if (version >= 30) {
            if (runCatching { host.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,uri)) }.isSuccess) return
            if (runCatching { host.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }.isSuccess) return
        }
        host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri))
    }

    fun files() {
        if (version >= 30 || filesAllowed()) settings()
        else request(legacy) { if (!filesAllowed()) settings() }
    }

    fun firstLaunch() {
        val prefs = host.getSharedPreferences("access",0)
        if (prefs.getBoolean("asked",false)) return
        prefs.edit().putBoolean("asked",true).apply()
        val media = when {
            version >= 33 -> visual + P.READ_MEDIA_AUDIO
            version >= 30 -> listOf(P.READ_EXTERNAL_STORAGE)
            else -> legacy
        }
        request(media + listOf(P.CAMERA,P.RECORD_AUDIO)) {
            if (!host.isDestroyed && !host.isFinishing && !filesAllowed()) {
                AlertDialog.Builder(host).setTitle("Открыть доступ к файлам телефона")
                    .setMessage("Для работы прямо в папках Download, Documents и Pictures разрешите чтение и запись в настройках Android. Это право получат и запущенные в Base скрипты Python. Без него можно выбирать отдельные файлы через системное окно.")
                    .setPositiveButton("Открыть настройки") { _,_ -> files() }
                    .setNegativeButton("Позже",null).show()
            }
        }
    }

    private val location = listOf(P.ACCESS_COARSE_LOCATION,P.ACCESS_FINE_LOCATION)
    private fun granted(name: String) = host.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    private fun request(names: List<String>, done: () -> Unit) {
        if (waiting != null) return
        if (names.all(::granted)) return done()
        waiting = done
        current = 4100
        host.requestPermissions(names.toTypedArray(),current)
    }
    fun result(requestCode: Int) {
        if (requestCode != current) return
        val callback = waiting
        waiting = null
        callback?.invoke()
    }

    fun web(project:String, names:List<String>, valid:()->Boolean, reply:(Boolean)->Unit) {
        if (!valid() || waiting != null) return reply(false)
        val purpose = names.joinToString(", ") {
            when (it) {
                P.CAMERA -> "камера"
                P.RECORD_AUDIO -> "микрофон"
                else -> "местоположение"
            }
        }
        AlertDialog.Builder(host).setTitle("Доступ для $project")
            .setMessage("Веб-проект запрашивает доступ · $purpose. Разрешить для текущего запуска?")
            .setNegativeButton("Отказать") { _,_ -> reply(false) }
            .setOnCancelListener { reply(false) }
            .setPositiveButton("Разрешить") { _,_ ->
                if (!valid() || waiting != null) reply(false)
                else request(names) { reply(valid() && names.all(::granted)) }
            }.show()
    }

    fun panel(folder:String?, choose:()->Unit, disconnect:()->Unit, backup:()->Unit, pick:()->Unit) {
        val menu = Actions(host,"Доступ и файлы",
            "Проекты хранятся внутри Base. Для импорта достаточно выбрать файл в Android. Права приложения доступны всем запущенным Python-скриптам. Запускайте только доверенный код.")
        menu.section("Файлы на устройстве")
        menu.item("Чтение и запись всех файлов",if (filesAllowed()) "Разрешено · изменить в Android" else "Открыть системные настройки") { files() }
        menu.item("Выбрать файл или ZIP","Скопировать файл в проект или открыть архив как новый проект",pick)
        menu.item(if (folder == null) "Подключить папку" else "Сменить папку",
            folder ?: "Android предложит выбрать каталог для резервных копий",choose)
        if (folder != null) {
            menu.item("Сохранить копию проекта","Новый ZIP в подключённой папке",backup)
            menu.item("Отключить папку","Отозвать доступ без удаления файлов",disconnect)
        }
        menu.section("Разрешения Android")
        menu.item("Настройки приложения","Посмотреть и отозвать выданные права") {
            host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+host.packageName)))
        }
        fun permission(title:String, why:String, names:List<String>) {
            val state = when {
                names.all(::granted) -> "Разрешено"
                names.contains(P.READ_MEDIA_IMAGES) && granted(P.READ_MEDIA_IMAGES) && granted(P.READ_MEDIA_VIDEO) -> "Разрешено"
                names.any(::granted) -> "Частично"
                else -> "Запросить"
            }
            menu.item(title,"$state · $why") {
                if (state=="Разрешено") {
                    host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+host.packageName)))
                } else request(names) {
                    if (names.none(::granted)) Toast.makeText(host,
                        "Доступ не выдан. Если Android не показывает запрос, откройте настройки приложения.",Toast.LENGTH_LONG).show()
                    if (!host.isFinishing && !host.isDestroyed) panel(folder,choose,disconnect,backup,pick)
                }
            }
        }
        permission("Камера","Видео в проекте",listOf(P.CAMERA))
        permission("Микрофон","Запись голоса",listOf(P.RECORD_AUDIO))
        permission("Местоположение","Координаты при использовании",location)
        menu.section("Для скриптов с Android API")
        if (Build.VERSION.SDK_INT >= 33) {
            permission("Фото и видео","Чтение через MediaStore",visual)
            permission("Аудиозаписи","Чтение через MediaStore",listOf(P.READ_MEDIA_AUDIO))
            permission("Уведомления","Показывать уведомления проекта",listOf(P.POST_NOTIFICATIONS))
        } else permission("Чтение медиа","Общие файлы и медиа",listOf(P.READ_EXTERNAL_STORAGE))
        if (Build.VERSION.SDK_INT >= 31) {
            permission("Bluetooth","Поиск устройств и подключение",listOf(P.BLUETOOTH_SCAN,P.BLUETOOTH_CONNECT))
        }
        if (Build.VERSION.SDK_INT >= 29) permission("Физическая активность","Датчик шагов",listOf(P.ACTIVITY_RECOGNITION))
        menu.section("Автоматически")
        menu.item("Интернет и вибрация","Без диалога Android. Сеть веб-просмотра заблокирована.") {
            Toast.makeText(host,"Сеть доступна для Git, пакетов и Python",Toast.LENGTH_LONG).show()
        }
        menu.show()
    }
}
