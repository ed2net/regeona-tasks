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

object Reminders {
    private const val PREF = "reminders"
    private const val KEY_JSON = "json"
    private const val KEY_IDS = "ids"

    @SuppressLint("MissingPermission")
    fun sync(ctx: Context, json: String) {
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

        val geo = LocationServices.getGeofencingClient(ctx)
        geo.removeGeofences(geoIntent(ctx))
        if (fences.isNotEmpty() &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val req = GeofencingRequest.Builder()
                    .setInitialTrigger(0)
                    .addGeofences(fences)
                    .build()
                geo.addGeofences(req, geoIntent(ctx))
            } catch (e: SecurityException) {
            } catch (e: Exception) {
            }
        }
    }

    fun resync(ctx: Context) {
        val json = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JSON, "[]") ?: "[]"
        sync(ctx, json)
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
