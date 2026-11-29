package com.regeona.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.GeofencingEvent

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val title = intent.getStringExtra("title") ?: "Напоминание"
        val body = intent.getStringExtra("body") ?: ""
        Notifs.show(ctx, id.hashCode(), title, body, id)
    }
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        if (ev.hasError()) {
            Reminders.log(ctx, "⚠️ Ошибка места, код ${ev.errorCode}" + if (ev.errorCode == 1000) " — местоположение выключено, места сброшены" else "")
            if (ev.errorCode == 1000) Reminders.resync(ctx)
            return
        }
        val exited = ev.geofenceTransition == com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_EXIT
        ev.triggeringGeofences?.forEach { g ->
            val t = Reminders.geoText(ctx, g.requestId, exited)
            Reminders.log(ctx, (if (exited) "Выход из зоны: " else "Вход в зону: ") + (t?.first ?: g.requestId))
            if (t == null) return@forEach
            Notifs.show(ctx, ("g" + g.requestId).hashCode(), t.first, t.second, g.requestId)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.resync(ctx)
    }
}
