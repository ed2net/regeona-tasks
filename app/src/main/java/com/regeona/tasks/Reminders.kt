package com.regeona.tasks

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import org.json.JSONArray
import org.json.JSONObject

object Reminders {
    private const val PREF = "reminders"
    private const val KEY_JSON = "json"
    private const val KEY_IDS = "ids"
    private const val KEY_GSIG = "geo_sig"
    private const val KEY_LOG = "geo_log"

    /** Журнал мест: регистрация геозон и срабатывания (последние 30 записей). */
    fun log(ctx: Context, text: String) {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(p.getString(KEY_LOG, "[]")) } catch (e: Exception) { JSONArray() }
        val out = JSONArray()
        out.put(JSONObject().put("t", System.currentTimeMillis()).put("m", text))
        for (i in 0 until minOf(arr.length(), 29)) out.put(arr.get(i))
        p.edit().putString(KEY_LOG, out.toString()).apply()
    }

    fun geoStatus(ctx: Context): String {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val o = JSONObject()
        o.put("count", p.getInt("geo_count", 0))
        o.put("log", try { JSONArray(p.getString(KEY_LOG, "[]")) } catch (e: Exception) { JSONArray() })
        return o.toString()
    }

    @SuppressLint("MissingPermission")
    fun sync(ctx: Context, json: String, force: Boolean = false) {
        val arr = try {
            JSONArray(json)
        } catch (e: Exception) {
            return
        }
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val am = ctx.getSystemService(AlarmManager::class.java)

        prefs.getStringSet(KEY_IDS, emptySet())?.forEach { id ->
            am.cancel(alarmIntent(ctx, id, null, null))
        }

        val newIds = mutableSetOf<String>()
        val fences = mutableListOf<Geofence>()
        val sig = StringBuilder()
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            when (o.optString("k")) {
                "t" -> {
                    val at = o.optLong("at")
                    if (at > now) {
                        val pi = alarmIntent(ctx, id, o.optString("title"), o.optString("body"))
                        scheduleExact(am, at, pi)
                        newIds.add(id)
                    }
                }
                "g" -> {
                    if (fences.size < 95) {
                        val radius = o.optDouble("r", 150.0).toFloat().coerceIn(25f, 300f)
                        sig.append(id).append('|').append(o.optDouble("lat")).append('|').append(o.optDouble("lng"))
                            .append('|').append(radius).append('|').append(o.optBoolean("both")).append(o.optBoolean("exit")).append(';')
                        val transition = if (o.optBoolean("both")) (Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                            else if (o.optBoolean("exit")) Geofence.GEOFENCE_TRANSITION_EXIT else Geofence.GEOFENCE_TRANSITION_ENTER
                        fences.add(
                            Geofence.Builder()
                                .setRequestId(id)
                                .setCircularRegion(o.optDouble("lat"), o.optDouble("lng"), radius)
                                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                                .setTransitionTypes(transition)
                                .build()
                        )
                    }
                }
            }
        }
        prefs.edit().putString(KEY_JSON, json).putStringSet(KEY_IDS, newIds).apply()

        // Геозоны трогаем только если набор мест изменился: каждая перерегистрация
        // сбрасывает у Android знание «я внутри», и напоминание «когда уеду» не срабатывает.
        val newSig = sig.toString()
        if (!force && newSig == prefs.getString(KEY_GSIG, null)) return
        val geo = LocationServices.getGeofencingClient(ctx)
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        geo.removeGeofences(geoIntent(ctx)).addOnCompleteListener {
            if (fences.isEmpty()) {
                prefs.edit().putString(KEY_GSIG, newSig).putInt("geo_count", 0).apply()
                return@addOnCompleteListener
            }
            if (!fine) {
                log(ctx, "⚠️ Нет разрешения на местоположение — места не работают")
                prefs.edit().remove(KEY_GSIG).putInt("geo_count", 0).apply()
                return@addOnCompleteListener
            }
            try {
                val req = GeofencingRequest.Builder()
                    .setInitialTrigger(0)
                    .addGeofences(fences)
                    .build()
                geo.addGeofences(req, geoIntent(ctx))
                    .addOnSuccessListener {
                        prefs.edit().putString(KEY_GSIG, newSig).putInt("geo_count", fences.size).apply()
                        log(ctx, "Места включены: ${fences.size}" + if (bg) "" else " ⚠️ без «Разрешить всегда» — в фоне не сработают")
                    }
                    .addOnFailureListener { e ->
                        prefs.edit().remove(KEY_GSIG).putInt("geo_count", 0).apply()
                        log(ctx, "⚠️ Android не принял места: " + (e.message ?: e.javaClass.simpleName) +
                            " (включено ли местоположение и «Разрешить всегда»?)")
                    }
            } catch (e: SecurityException) {
                log(ctx, "⚠️ Нет разрешения на местоположение в фоне")
            } catch (e: Exception) {
                log(ctx, "⚠️ Ошибка мест: " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun resync(ctx: Context) {
        val json = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JSON, "[]") ?: "[]"
        sync(ctx, json, true)
    }

    /** Текст уведомления по месту с учётом того, вошли или вышли. */
    fun geoText(ctx: Context, id: String, exited: Boolean): Pair<String, String>? {
        val json = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("k") == "g" && o.optString("id") == id) {
                    val place = o.optString("place")
                    val body = if (o.optBoolean("both") && place.isNotEmpty())
                        (if (exited) "Вы уходите: " else "Вы на месте: ") + place
                    else o.optString("body")
                    return Pair(o.optString("title"), body)
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    fun titleFor(ctx: Context, id: String): Pair<String, String>? {
        val json = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("k") == "g" && o.optString("id") == id) return Pair(o.optString("title"), o.optString("body"))
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun scheduleExact(am: AlarmManager, at: Long, pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun alarmIntent(ctx: Context, id: String, title: String?, body: String?): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).setAction("rt.alarm.$id")
        if (title != null) i.putExtra("id", id).putExtra("title", title).putExtra("body", body ?: "")
        return PendingIntent.getBroadcast(ctx, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun geoIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, GeofenceReceiver::class.java).setAction("rt.geofence")
        return PendingIntent.getBroadcast(ctx, 7001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }
}
