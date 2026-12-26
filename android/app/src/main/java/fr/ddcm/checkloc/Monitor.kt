package fr.ddcm.checkloc

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.location.*
import android.os.*
import android.util.Log
import org.json.JSONObject
import java.net.URL
import java.time.Instant
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

const val SITE = "https://checkloc.apps.ddcm.fr"

@SuppressLint("MissingPermission")
class Monitor : Service() {
    companion object {
        @Volatile var running = false
            private set
    }
    private val worker = Executors.newSingleThreadExecutor()
    private val requests = mutableSetOf<CancellationSignal>()
    private lateinit var events: Events
    private lateinit var user: String
    private lateinit var credential: String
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
            credential = settings.getString("credential", "")!!
            events = Events(settings.getStringSet("devices", emptySet())!!.toSet())
            val filter = IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED).apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            // Ces deux broadcasts protégés proviennent du service Bluetooth système.
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
            else registerReceiver(receiver, filter)
            running = true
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
            worker.execute {
                val result = try {
                    when (val code = send(body)) {
                        201 -> "Stationnement enregistré · $name"
                        401, 403 -> "Accès refusé. Vérifiez le compte et le jeton."
                        else -> "Enregistrement non confirmé (HTTP $code)."
                    }
                } catch (_: Exception) { "Envoi non confirmé. Vérifiez le réseau et le jeton." }
                mainExecutor.execute { if (!worker.isShutdown) status(result) }
            }
        }
    }

    private fun send(body: JSONObject): Int {
        val connection = URL("$SITE/api/positions").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + Credentials.open(credential))
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            return connection.responseCode
        } finally { connection.disconnect() }
    }

    override fun onDestroy() {
        if (running) unregisterReceiver(receiver)
        running = false
        requests.forEach { it.cancel() }
        requests.clear()
        worker.shutdownNow()
        settings.edit().putString("status", "Surveillance arrêtée").apply()
        super.onDestroy()
    }
}
