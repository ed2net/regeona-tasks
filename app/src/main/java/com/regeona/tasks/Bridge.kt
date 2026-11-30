package com.regeona.tasks

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONObject
import java.io.File

class Bridge(private val a: MainActivity) {

    private val dataFile: File get() = File(a.filesDir, "data.json")

    private var printView: android.webkit.WebView? = null

    @JavascriptInterface
    fun printHtml(html: String, title: String) {
        a.runOnUiThread {
            try {
                val wv = android.webkit.WebView(a)
                wv.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(v: android.webkit.WebView, url: String?) {
                        try {
                            val pm = a.getSystemService(android.content.Context.PRINT_SERVICE) as android.print.PrintManager
                            pm.print(title, v.createPrintDocumentAdapter(title), android.print.PrintAttributes.Builder().build())
                        } catch (e: Exception) { }
                    }
                }
                printView = wv
                wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            } catch (e: Exception) { }
        }
    }

    @JavascriptInterface
    fun copyText(t: String) {
        a.runOnUiThread {
            try {
                val cm = a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Regeona", t))
            } catch (e: Exception) { }
        }
    }

    @JavascriptInterface
    fun loadData(): String = try {
        if (dataFile.exists()) dataFile.readText(Charsets.UTF_8) else ""
    } catch (e: Exception) {
        ""
    }

    @JavascriptInterface
    fun saveData(json: String) {
        try {
            val tmp = File(a.filesDir, "data.json.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(dataFile)) {
                dataFile.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
        }
    }

    @JavascriptInterface
    fun syncReminders(json: String) {
        Reminders.sync(a.applicationContext, json)
    }

    @JavascriptInterface
    fun startSpeech(lang: String) {
        a.runOnUiThread { a.startSpeech(lang) }
    }

    @JavascriptInterface
    fun getLocation() {
        a.runOnUiThread { a.requestLocation() }
    }

    @JavascriptInterface
    fun saveFile(name: String, mime: String, text: String) {
        a.runOnUiThread { a.saveFile(name, text) }
    }

    @JavascriptInterface
    fun saveFileB64(name: String, mime: String, b64: String) {
        val bytes = try { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) } catch (e: Exception) { return }
        a.runOnUiThread { a.saveBytes(name, bytes) }
    }

    @JavascriptInterface
    fun shareText(text: String) {
        a.runOnUiThread {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            a.startActivity(Intent.createChooser(send, "Поделиться"))
        }
    }

    @JavascriptInterface
    fun geoStatus(): String = Reminders.geoStatus(a)

    @JavascriptInterface
    fun geoResync() {
        Reminders.resync(a)
    }

    @JavascriptInterface
    fun permStatus(): String {
        val o = JSONObject()
        val notifPerm = Build.VERSION.SDK_INT < 33 || a.granted(Manifest.permission.POST_NOTIFICATIONS)
        o.put("notif", notifPerm && NotificationManagerCompat.from(a).areNotificationsEnabled())
        val am = a.getSystemService(AlarmManager::class.java)
        o.put("exact", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
        val fine = a.granted(Manifest.permission.ACCESS_FINE_LOCATION)
        o.put("loc", fine)
        o.put("bgloc", if (Build.VERSION.SDK_INT >= 29) a.granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else fine)
        val pm = a.getSystemService(PowerManager::class.java)
        o.put("battery", pm.isIgnoringBatteryOptimizations(a.packageName))
        return o.toString()
    }

    @JavascriptInterface
    fun requestPerm(kind: String) {
        a.runOnUiThread {
            val pkg = Uri.parse("package:" + a.packageName)
            try {
                when (kind) {
                    "notif" -> if (Build.VERSION.SDK_INT >= 33 && !a.granted(Manifest.permission.POST_NOTIFICATIONS)) {
                        a.requestPermissionsFor(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    } else {
                        a.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
                    }
                    "exact" -> if (Build.VERSION.SDK_INT >= 31) {
                        a.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
                    }
                    "loc" -> a.requestPermissionsFor(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    "bgloc" -> if (!a.granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                        a.requestPermissionsFor(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        a.requestPermissionsFor(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                    }
                    "battery" -> a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
                    else -> a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
                }
            } catch (e: Exception) {
                try {
                    a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
                } catch (_: Exception) {
                }
            }
        }
    }

    @JavascriptInterface
    fun testNotify() {
        Notifs.show(a, 999001, "Regeona Tasks", "Так будут выглядеть напоминания", null)
    }

    @JavascriptInterface
    fun pinShortcut(id: String, name: String) {
        a.runOnUiThread {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(a)) {
                a.js("window.toastApp&&window.toastApp('Ярлыки не поддерживаются')")
                return@runOnUiThread
            }
            val intent = Intent(a, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("nodeId", id)
            val info = ShortcutInfoCompat.Builder(a, "node_$id")
                .setShortLabel(name.ifBlank { "Папка" })
                .setIcon(IconCompat.createWithResource(a, R.mipmap.ic_launcher))
                .setIntent(intent)
                .build()
            ShortcutManagerCompat.requestPinShortcut(a, info, null)
        }
    }
}
