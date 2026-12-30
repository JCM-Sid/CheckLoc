package fr.ddcm.checkloc

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.location.*
import android.os.*
import android.util.Log
import org.json.JSONObject
import java.time.Instant

const val SITE = "https://checkloc.apps.ddcm.fr"

@SuppressLint("MissingPermission")
class Monitor : Service() {
    companion object {
        @Volatile var running = false
            private set
    }
    private val requests = mutableSetOf<CancellationSignal>()
    private lateinit var events: Events
    private lateinit var user: String
    private val syncListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (running && key == "sync") {
            val text = prefs.getString("sync", "")!!
            getSystemService(NotificationManager::class.java).notify(1, notification(text))
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            device ?: return
            try {
                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> events.connected(device.address)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        if (events.disconnected(device.address, SystemClock.elapsedRealtime()))
                            locate(device.name?.take(248) ?: "Appareil Bluetooth")
                    }
                }
            } catch (_: SecurityException) {
                status("Autorisation retirée. Relancez la surveillance.")
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("parking", "Stationnement",
            NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(1, notification("Surveillance Bluetooth active"))
            user = settings.getString("user", "")!!
            events = Events(settings.getStringSet("devices", emptySet())!!.toSet())
            val filter = IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED).apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            // Ces deux broadcasts protégés proviennent du service Bluetooth système.
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
            else registerReceiver(receiver, filter)
            running = true
            settings.registerOnSharedPreferenceChangeListener(syncListener)
            status("Surveillance active")
        } catch (_: SecurityException) {
            settings.edit().putString("status", "Vérifiez les autorisations Android.").apply()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, 1, Intent(this, Monitor::class.java).setAction("STOP"), flags)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        return Notification.Builder(this, "parking").setSmallIcon(fr.ddcm.checkloc.R.drawable.marker)
            .setContentTitle("CheckLoc · Stationnement").setContentText(text)
            .setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Arrêter", stop).build()).build()
    }

    private fun status(text: String) {
        settings.edit().putString("status", text).apply()
        if (running) getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun locate(name: String) {
        val at = Instant.now().toString()
        val bluetooth = JSONObject().put("name", name).put("disconnected_at", at)
        val log = JSONObject(bluetooth.toString()).put("user", user).toString()
        Log.i("CheckLoc", "Déconnexion $log")
        settings.edit().putString("last", "$at · $user · $name").apply()
        status("Déconnexion de $name · localisation…")
        val manager = getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER).firstOrNull { manager.isProviderEnabled(it) }
        if (provider == null || !manager.isLocationEnabled) {
            status("Localisation désactivée. Aucun enregistrement.")
            return
        }
        val cancel = CancellationSignal()
        requests.add(cancel)
        val request = LocationRequest.Builder(0).setDurationMillis(30000)
            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
        manager.getCurrentLocation(provider, request, cancel, mainExecutor) { fix ->
            if (!requests.remove(cancel)) return@getCurrentLocation
            if (fix == null || SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos > 30_000_000_000L) {
                status("Aucune position récente disponible.")
                return@getCurrentLocation
            }
            val body = JSONObject().put("user", user).put("label", "Stationnement")
                .put("status", "one").put("latitude", fix.latitude).put("longitude", fix.longitude)
                .put("bluetooth", bluetooth)
            if (fix.hasAccuracy()) body.put("accuracy", fix.accuracy.toDouble())
            status("Position en attente de synchronisation · $name")
            try {
                ParkingQueue.add(this, body)
            } catch (_: Exception) {
                status("Erreur de sauvegarde locale. Vérifiez la file dans Paramètres.")
            }
        }
    }

    override fun onDestroy() {
        if (running) unregisterReceiver(receiver)
        settings.unregisterOnSharedPreferenceChangeListener(syncListener)
        running = false
        requests.forEach { it.cancel() }
        requests.clear()
        settings.edit().putString("status", "Surveillance arrêtée").apply()
        super.onDestroy()
    }
}
