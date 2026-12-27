package fr.ddcm.checkloc

import android.content.Context
import androidx.work.*
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

// Les données restent dans le stockage privé. WorkManager ne reçoit que l'identifiant.
object ParkingQueue {
    private fun store(c: Context) = c.getSharedPreferences("parking_queue", Context.MODE_PRIVATE)

    fun add(c: Context, body: JSONObject) {
        val id = UUID.randomUUID().toString()
        body.put("event_id", id)
        val event = body.getJSONObject("bluetooth")
        val item = JSONObject()
            .put("payload", Credentials.seal(body.toString()))
            .put("user", body.getString("user"))
            .put("title", event.getString("disconnected_at") + " · " + event.getString("name"))
        check(store(c).edit().putString(id, item.toString()).commit())
        schedule(c, id, false)
    }

    private fun schedule(c: Context, id: String, force: Boolean) {
        val work = OneTimeWorkRequest.Builder(ParkingWorker::class.java)
            .setInputData(Data.Builder().putString("id", id).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork("parking-$id",
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, work)
    }

    fun snapshot(c: Context) = store(c).all.mapValues { it.value as String }

    fun resume(c: Context, force: Boolean = false) {
        val user = c.settings.getString("user", null) ?: return
        for ((id, raw) in snapshot(c)) {
            val item = JSONObject(raw)
            if (item.getString("user") == user && (force || !item.optBoolean("blocked")))
                schedule(c, id, force)
        }
    }

    fun read(c: Context, id: String) = store(c).getString(id, null)?.let { JSONObject(it) }

    @Synchronized fun finish(c: Context, id: String, item: JSONObject, result: Delivery, text: String): Boolean {
        if (!store(c).contains(id)) return true
        val edit = store(c).edit()
        if (result == Delivery.CONFIRMED) edit.remove(id)
        else edit.putString(id, item.put("detail", text).put("blocked", result == Delivery.BLOCKED).toString())
        if (!edit.commit()) return false
        c.settings.edit().putString("sync", text).putString("status", text).apply()
        return true
    }

    @Synchronized fun clear(c: Context) {
        val ids = snapshot(c).keys
        store(c).edit().clear().commit()
        for (id in ids) WorkManager.getInstance(c).cancelUniqueWork("parking-$id")
    }
}

class ParkingWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val c = applicationContext
        val id = inputData.getString("id") ?: return Result.failure()
        val item = ParkingQueue.read(c, id) ?: return Result.success()
        val account = c.settings.all
        if (account["user"] != item.getString("user")) return Result.success()
        val code = try {
            val body = Credentials.open(item.getString("payload"))
            val token = Credentials.open(account["credential"] as String)
            if (isStopped) return Result.retry()
            send(body, token)
        } catch (_: IOException) { -1 }
          catch (_: Exception) { 0 }
        if (isStopped) return Result.retry()
        val delivery = Delivery.fromHttp(code)
        val text = when (code) {
            201 -> "Stationnement enregistré · " + item.getString("title")
            401, 403 -> "Accès refusé. Corrigez le jeton puis relancez."
            0 -> "Lecture sécurisée impossible. Vérifiez le compte."
            -1 -> "Réseau indisponible · nouvel essai automatique"
            else -> if (delivery == Delivery.RETRY) "HTTP $code · nouvel essai automatique"
                else "HTTP $code · envoi suspendu"
        }
        if (!ParkingQueue.finish(c, id, item, delivery, text)) return Result.retry()
        return if (delivery == Delivery.RETRY) Result.retry() else Result.success()
    }

    private fun send(body: String, token: String): Int {
        val connection = URL("$SITE/api/positions").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toByteArray()) }
            return connection.responseCode
        } finally { connection.disconnect() }
    }
}
