package fr.ddcm.checkloc

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import org.json.JSONObject
import android.app.Dialog
import android.bluetooth.*
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color
import android.location.LocationManager
import android.os.*
import android.text.InputType
import android.view.*
import android.webkit.*
import android.widget.*

@SuppressLint("MissingPermission", "SetJavaScriptEnabled")
class MainActivity : Activity() {
    private lateinit var screen: LinearLayout
    private lateinit var devices: LinearLayout
    private lateinit var info: TextView
    private lateinit var queueInfo: TextView
    private lateinit var retry: Button
    private var displayedQueue: Map<String, String>? = null
    private lateinit var action: Button
    private lateinit var user: EditText
    private lateinit var token: EditText
    private lateinit var parking: Dialog
    private var web: WebView? = null
    private val selected = mutableSetOf<String>()
    private val handler = Handler(Looper.getMainLooper())
    private val manager get() = getSystemService(BluetoothManager::class.java)
    private fun allowed(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
    private fun dp(i: Int) = (resources.displayMetrics.density * i).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { click() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected.addAll(settings.getStringSet("devices", emptySet())!!)
        screen = column()
        screen.setOnApplyWindowInsetsListener { view, window ->
            val inset = window.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            view.setPadding(inset.left, inset.top, inset.right, inset.bottom)
            window
        }
        setContentView(screen)
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), 0)
        }
        header.addView(TextView(this).apply {
            text = "CheckLoc Web"
            textSize = 20f
            setTextColor(Color.rgb(12,65,68))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Paramètres") {
            parking.show()
            refreshDevices()
            tick.run()
        })
        screen.addView(header)
        loadWeb()

        val form = ScrollView(this)
        val page = column()
        page.setOnApplyWindowInsetsListener { view, window ->
            val inset = window.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            view.setPadding(inset.left, inset.top, inset.right, inset.bottom)
            window
        }
        page.addView(button("← Retour à CheckLoc Web") { parking.dismiss() })
        page.addView(form, LinearLayout.LayoutParams(-1, 0, 1f))
        parking = Dialog(this, android.R.style.Theme_Material_Light_NoActionBar).apply {
            setContentView(page)
            window?.setLayout(-1, -1)
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setOnDismissListener { handler.removeCallbacks(tick) }
        }
        val box = column().apply { setPadding(dp(20),dp(12),dp(20),dp(24)) }
        form.addView(box)
        fun textLine(value: String, size: Float = 16f) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.rgb(12,65,68))
            setPadding(0,dp(8),0,dp(8))
            box.addView(this)
        }
        textLine("Stationnement", 28f)
        info = textLine("")
        action = button("Démarrer la surveillance") {
            if (Monitor.running) stopService(Intent(this, Monitor::class.java)) else start()
        }
        box.addView(action)
        queueInfo = textLine("")
        retry = button("Synchroniser maintenant") {
            ParkingQueue.resume(this, force = true)
            message("Synchronisation demandée dès que le réseau est disponible.")
        }
        box.addView(retry)
        ParkingQueue.resume(this)
        textLine("Compte CheckLoc", 20f)
        user = EditText(this).apply {
            hint = "Identifiant Authentik (ex. JC)"
            setSingleLine()
            setText(settings.getString("user",""))
            box.addView(this)
        }
        token = EditText(this).apply {
            hint = if (settings.contains("credential")) "Jeton enregistré ••••" else "Jeton API personnel"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            box.addView(this)
        }
        textLine("Appareils associés", 20f)
        textLine("Choisissez les appareils à surveiller. Chaque perte de liaison déclenche un relevé GPS, même écran éteint. La position et le nom de l’appareil sont envoyés à checkloc.apps.ddcm.fr.")
        devices = column()
        box.addView(devices)
        box.addView(button("Autoriser et actualiser les appareils") {
            if (allowed(BLUETOOTH_CONNECT)) refreshDevices()
            else requestPermissions(arrayOf(BLUETOOTH_CONNECT), 1)
        })
        box.addView(button("Effacer le compte et le jeton") {
            if (Monitor.running) message("Arrêtez la surveillance avant d’effacer le compte.")
            else if (ParkingQueue.snapshot(this).isEmpty()) forgetAccount()
            else AlertDialog.Builder(this)
                .setTitle("Supprimer les positions en attente ?")
                .setMessage("Effacer ce compte supprimera aussi les points non synchronisés de ce téléphone.")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Tout effacer") { _, _ -> forgetAccount() }.show()
        })
    }

    private fun forgetAccount() {
        ParkingQueue.clear(this)
        settings.edit().clear().apply()
        selected.clear()
        user.setText("")
        token.setText("")
        token.hint = "Jeton API personnel"
        refreshDevices()
    }

    private fun refreshQueue() {
        val entries = ParkingQueue.snapshot(this)
        if (entries == displayedQueue) return
        displayedQueue = entries
        retry.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        val lines = entries.values.map { raw ->
            val item = JSONObject(raw)
            item.getString("title") + "\n" + item.optString("detail", "En attente du réseau ou de l’envoi")
        }.sortedDescending()
        queueInfo.text = if (entries.isEmpty()) "Aucune position en attente"
            else "Positions en attente (UTC) · ${entries.size}\n" + lines.joinToString("\n")
    }

    private fun refreshDevices() {
        devices.removeAllViews()
        fun note(label: String) { devices.addView(TextView(this).apply { text = label }) }
        if (!allowed(BLUETOOTH_CONNECT)) return note("Autorisez les appareils à proximité.")
        val adapter = manager.adapter
        if (adapter?.isEnabled != true) return note("Activez le Bluetooth puis actualisez.")
        val paired = adapter.bondedDevices
        selected.retainAll(paired.map { it.address }.toSet())
        if (paired.isEmpty()) return note("Associez votre voiture dans les paramètres Android.")
        val connected = manager.getConnectedDevices(BluetoothProfile.GATT).map { it.address }.toMutableSet()
        val rows = mutableMapOf<String, CheckBox>()
        fun update() {
            for (device in paired) {
                val suffix = if (device.address in connected) " · connecté" else ""
                rows[device.address]?.text = (device.name ?: "Bluetooth") + suffix + "\n" + device.address
            }
        }
        for (device in paired.sortedBy { it.name }) {
            val check = CheckBox(this).apply {
                isChecked = device.address in selected
                isEnabled = !Monitor.running
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(device.address) else selected.remove(device.address)
                }
            }
            rows[device.address] = check
            devices.addView(check)
        }
        update()
        for (profile in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
                    try {
                        if (allowed(BLUETOOTH_CONNECT) && !isDestroyed) {
                            connected.addAll(proxy.connectedDevices.map { it.address })
                            update()
                        }
                    } finally { adapter.closeProfileProxy(id, proxy) }
                }
                override fun onServiceDisconnected(id: Int) {}
            }, profile)
        }
    }

    private fun start() {
        if (!allowed(BLUETOOTH_CONNECT)) return requestPermissions(arrayOf(BLUETOOTH_CONNECT),1)
        if (manager.adapter?.isEnabled != true) return message("Activez le Bluetooth.")
        if (selected.isEmpty()) return message("Choisissez au moins un appareil.")
        val account = user.text.toString().trim()
        val secret = token.text.toString().trim()
        if (account != settings.getString("user","") && ParkingQueue.snapshot(this).isNotEmpty())
            return message("Synchronisez les positions avant de changer de compte.")
        if (account.isEmpty()) return message("Saisissez votre identifiant.")
        if (secret.isEmpty() && (account != settings.getString("user","") || !settings.contains("credential")))
            return message("Saisissez le jeton du compte.")
        if (!allowed(ACCESS_FINE_LOCATION)) return requestPermissions(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION),2)
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS))
            return requestPermissions(arrayOf(POST_NOTIFICATIONS),3)
        if (!getSystemService(LocationManager::class.java).isLocationEnabled)
            return message("Activez la localisation du téléphone.")
        val editor = settings.edit().putString("user",account).putStringSet("devices",selected.toSet())
        if (secret.isNotEmpty()) {
            try { editor.putString("credential", Credentials.seal(secret)) }
            catch (_: Exception) { return message("Stockage sécurisé indisponible.") }
        }
        editor.apply()
        ParkingQueue.resume(this, force = secret.isNotEmpty())
        token.setText("")
        token.hint = "Jeton enregistré ••••"
        startForegroundService(Intent(this, Monitor::class.java))
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (results.firstOrNull() != PERMISSION_GRANTED) {
            message("Vérifiez les autorisations dans les paramètres de CheckLoc.")
        } else if (code == 1) refreshDevices() else if (code == 2 || code == 3) start()
        else if (code == 4) web?.reload()
    }

    private fun loadWeb() {
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (r.url.scheme != "https") return true
                    if (!r.isForMainFrame || r.url.host != "www.openstreetmap.org") return false
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, r.url))
                    } catch (_: ActivityNotFoundException) {
                        message("Aucune application disponible pour ouvrir la carte.")
                    }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
                    val trusted = origin.trimEnd('/') == SITE
                    cb.invoke(origin, trusted && allowed(ACCESS_FINE_LOCATION), false)
                    if (trusted && !allowed(ACCESS_FINE_LOCATION))
                        requestPermissions(arrayOf(ACCESS_FINE_LOCATION,ACCESS_COARSE_LOCATION),4)
                }
            }
            screen.addView(this, LinearLayout.LayoutParams(-1,0,1f))
            loadUrl(SITE)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshQueue()
            val active = Monitor.running
            info.text = (if (active) "● " + settings.getString("status","") else "Surveillance arrêtée") +
                (settings.getString("last",null)?.let { "\nDernière déconnexion (UTC)\n$it" } ?: "")
            action.text = if (active) "Arrêter la surveillance" else "Démarrer la surveillance"
            user.isEnabled = !active
            token.isEnabled = !active
            for (i in 0 until devices.childCount) devices.getChildAt(i).isEnabled = !active
            handler.postDelayed(this, 1000)
        }
    }
    override fun onResume() {
        super.onResume()
        if (parking.isShowing) {
            refreshDevices()
            tick.run()
        }
    }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() {
        parking.dismiss()
        web?.destroy()
        super.onDestroy()
    }
}
