package com.cartalk.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.bluetooth.BluetoothManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import java.util.Locale

class MainActivity : AppCompatActivity(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var switchEnabled: MaterialSwitch
    private lateinit var tvStatus: TextView
    private lateinit var btnAccess: MaterialButton
    private lateinit var tvAccess: TextView
    private lateinit var tvRestricted: TextView
    private lateinit var cardRestricted: View
    private lateinit var btnAppInfo: MaterialButton
    private lateinit var btnMic: MaterialButton
    private lateinit var tvMic: TextView
    private lateinit var btnNotif: MaterialButton
    private lateinit var tvNotif: TextView
    private lateinit var btnOverlay: MaterialButton
    private lateinit var tvOverlay: TextView
    private lateinit var btnContacts: MaterialButton
    private lateinit var tvContacts: TextView
    private lateinit var btnBattery: MaterialButton
    private lateinit var tvBattery: TextView
    private lateinit var tvOemHint: TextView
    private lateinit var btnOem: MaterialButton
    private lateinit var appsContainer: LinearLayout
    private lateinit var btnShowAll: MaterialButton
    private var showAll = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val multiLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val btLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) chooseCar() else Toast.makeText(this, "CarTalk needs Nearby devices permission to see your car.", Toast.LENGTH_LONG).show()
    }
    private val callPermissions = arrayOf(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Notifications.ensureChannels(this)

        switchEnabled = findViewById(R.id.switchEnabled)
        tvStatus = findViewById(R.id.tvStatus)
        btnAccess = findViewById(R.id.btnAccess)
        tvAccess = findViewById(R.id.tvAccess)
        tvRestricted = findViewById(R.id.tvRestricted)
        cardRestricted = findViewById(R.id.cardRestricted)
        // Keep the bold step names from the string resource.
        tvRestricted.text = getText(R.string.restricted_steps)
        findViewById<View>(R.id.btnAccessAgain).setOnClickListener {
            Prefs.setAccessTried(this)
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btnAppInfo = findViewById(R.id.btnAppInfo)
        btnMic = findViewById(R.id.btnMic)
        tvMic = findViewById(R.id.tvMic)
        btnNotif = findViewById(R.id.btnNotif)
        tvNotif = findViewById(R.id.tvNotif)
        btnOverlay = findViewById(R.id.btnOverlay)
        tvOverlay = findViewById(R.id.tvOverlay)
        btnContacts = findViewById(R.id.btnContacts)
        tvContacts = findViewById(R.id.tvContacts)
        btnBattery = findViewById(R.id.btnBattery)
        tvBattery = findViewById(R.id.tvBattery)
        tvOemHint = findViewById(R.id.tvOemHint)
        btnOem = findViewById(R.id.btnOem)
        appsContainer = findViewById(R.id.appsContainer)
        btnShowAll = findViewById(R.id.btnShowAll)

        switchEnabled.setOnCheckedChangeListener { _, checked ->
            if (checked != Prefs.isEnabled(this)) Prefs.setEnabled(this, checked)
            refresh()
        }
        btnAccess.setOnClickListener {
            Prefs.setAccessTried(this)
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btnBattery.setOnClickListener {
            @Suppress("BatteryLife")
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            try { startActivity(i) } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        setupOemHint()
        findViewById<View>(R.id.btnClearActivity).setOnClickListener { ActivityLog.clear(this); showActivity() }
        btnContacts.setOnClickListener { multiLauncher.launch(callPermissions) }
        findViewById<View>(R.id.btnCompose).setOnClickListener { startActivity(ComposeActivity.intent(this)) }
        val switchAlways = findViewById<MaterialSwitch>(R.id.switchAlwaysBubble)
        switchAlways.isChecked = Prefs.alwaysBubble(this)
        switchAlways.setOnCheckedChangeListener { _, v ->
            Prefs.setAlwaysBubble(this, v)
            if (v) FloatingButton.showIdle(this, force = true) else FloatingButton.hide()
        }
        val switchCar = findViewById<MaterialSwitch>(R.id.switchCar)
        switchCar.isChecked = Prefs.carAuto(this)
        switchCar.setOnCheckedChangeListener { _, v ->
            Prefs.setCarAuto(this, v)
            if (v && Prefs.carDevices(this).isEmpty()) chooseCar()
        }
        findViewById<View>(R.id.btnCar).setOnClickListener { chooseCar() }
        val switchAsk = findViewById<MaterialSwitch>(R.id.switchAsk)
        switchAsk.isChecked = Prefs.askToReply(this)
        switchAsk.setOnCheckedChangeListener { _, v -> Prefs.setAskToReply(this, v) }
        val switchGroups = findViewById<MaterialSwitch>(R.id.switchGroups)
        switchGroups.isChecked = Prefs.readGroups(this)
        switchGroups.setOnCheckedChangeListener { _, v -> Prefs.setReadGroups(this, v) }

        val switchAutoSend = findViewById<MaterialSwitch>(R.id.switchAutoSend)
        switchAutoSend.isChecked = Prefs.autoSend(this)
        switchAutoSend.setOnCheckedChangeListener { _, v ->
            Prefs.setAutoSend(this, v)
            if (v && !AutoSendService.isEnabled(this)) explainAutoSend()
            refresh()
        }
        val switchBack = findViewById<MaterialSwitch>(R.id.switchBackToMaps)
        switchBack.isChecked = Prefs.backToMaps(this)
        switchBack.setOnCheckedChangeListener { _, v -> Prefs.setBackToMaps(this, v) }
        findViewById<TextView>(R.id.tvAutoSend).setOnClickListener { explainAutoSend() }

        val switchCalls = findViewById<MaterialSwitch>(R.id.switchCalls)
        switchCalls.isChecked = Prefs.announceCalls(this)
        switchCalls.setOnCheckedChangeListener { _, v -> Prefs.setAnnounceCalls(this, v) }
        btnAppInfo.setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        btnMic.setOnClickListener { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        btnOverlay.setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        findViewById<View>(R.id.btnAddTile).setOnClickListener { addTile() }

        val switchAuto = findViewById<MaterialSwitch>(R.id.switchAuto)
        switchAuto.isChecked = Prefs.autoDetect(this)
        switchAuto.setOnCheckedChangeListener { _, v -> Prefs.setAutoDetect(this, v) }

        btnShowAll.setOnClickListener { showAll = !showAll; buildAppList() }

        val switchRead = findViewById<MaterialSwitch>(R.id.switchReadContent)
        switchRead.isChecked = Prefs.readContent(this)
        switchRead.setOnCheckedChangeListener { _, v -> Prefs.setReadContent(this, v) }

        val switchOnDevice = findViewById<MaterialSwitch>(R.id.switchOnDevice)
        switchOnDevice.isChecked = Prefs.preferOnDevice(this)
        switchOnDevice.setOnCheckedChangeListener { _, v -> Prefs.setPreferOnDevice(this, v) }

        val tvRate = findViewById<TextView>(R.id.tvRate)
        val sliderRate = findViewById<Slider>(R.id.sliderRate)
        sliderRate.value = (Math.round(Prefs.speechRate(this) * 10) / 10f).coerceIn(0.5f, 2.0f)
        tvRate.text = "Speaking speed: ${"%.1f".format(Locale.US, sliderRate.value)}×"
        sliderRate.addOnChangeListener { _, value, _ ->
            Prefs.setSpeechRate(this, value)
            tvRate.text = "Speaking speed: ${"%.1f".format(Locale.US, value)}×"
        }

        val tvDelay = findViewById<TextView>(R.id.tvDelay)
        val sliderDelay = findViewById<Slider>(R.id.sliderDelay)
        sliderDelay.value = Prefs.autoSendSeconds(this).coerceIn(0, 10).toFloat()
        fun delayText(v: Int) = if (v == 0) "Auto-send: off (tap Send yourself)" else "Auto-send reply after $v seconds"
        tvDelay.text = delayText(sliderDelay.value.toInt())
        sliderDelay.addOnChangeListener { _, value, _ ->
            Prefs.setAutoSendSeconds(this, value.toInt())
            tvDelay.text = delayText(value.toInt())
        }

        findViewById<View>(R.id.btnTest).setOnClickListener {
            Speaker.get(this).announce(
                IncomingMessage(
                    pkg = "com.whatsapp", appLabel = "WhatsApp", sender = "Anna", group = null,
                    text = "Hey, are we still meeting at 6? I'm running a bit late.",
                    conversationKey = "test", reply = null, openChat = null,
                )
            )
        }
        findViewById<View>(R.id.btnReplyLast).setOnClickListener {
            startActivity(ReplyActivity.intent(this, -1, null))
        }
    }

    override fun onResume() {
        super.onResume()
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this)
        refresh()
        buildAppList()
        showActivity()
        Notifications.updateStatus(this)
    }

    override fun onPause() {
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == Prefs.KEY_ENABLED) refresh()
        if (key == "activity_log" || key == Prefs.KEY_ENABLED) showActivity()
    }

    /** What CarTalk did with recent notifications (app and outcome only, never message text). */
    private fun showActivity() {
        val header = buildString {
            append(if (MessageListenerService.connected) "Notification access: connected" else "Notification access: NOT connected")
            append("\nCarTalk: ").append(if (Prefs.isEnabled(this@MainActivity)) "on" else "off")
        }
        val lines = ActivityLog.lines(this)
        findViewById<TextView>(R.id.tvActivity).text =
            header + "\n\n" + (if (lines.isEmpty()) "Nothing yet. Ask someone to send you a message." else lines.joinToString("\n"))
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val on = Prefs.isEnabled(this)
        val access = Notifications.hasListenerAccess(this)
        if (switchEnabled.isChecked != on) switchEnabled.isChecked = on
        tvStatus.text = when {
            !on -> "Off"
            !access -> "On, but notification access is missing"
            else -> "On: new messages will be read out loud"
        }

        setRow(tvAccess, btnAccess, "Notification access (to see new messages)", access)
        // Android 13+ blocks notification access for apps installed outside the Play Store until
        // "Allow restricted settings" is turned on in App info. Show the guide from the start.
        val showRestricted = !access && Build.VERSION.SDK_INT >= 33
        cardRestricted.visibility = if (showRestricted) View.VISIBLE else View.GONE
        btnAccess.visibility = if (access || showRestricted) View.GONE else View.VISIBLE
        val pm = getSystemService(PowerManager::class.java)
        findViewById<TextView>(R.id.tvCar).text = carLabel()
        findViewById<TextView>(R.id.tvAutoSend).text = when {
            !Prefs.autoSend(this) -> "Off: CarTalk opens the chat with your text and you tap Send."
            AutoSendService.isEnabled(this) -> "✓ On: CarTalk presses Send for you."
            else -> "Needs the auto-send helper switched on in Android's Accessibility settings. Tap here for steps."
        }
        setRow(tvContacts, btnContacts, "Contacts and calls (new messages, calls by voice)", callPermissions.all { granted(it) })
        setRow(tvBattery, btnBattery, "Keep running in the background", pm.isIgnoringBatteryOptimizations(packageName))
        setRow(tvMic, btnMic, "Microphone (for voice replies)", granted(Manifest.permission.RECORD_AUDIO))
        val notifOk = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
        setRow(tvNotif, btnNotif, "Notifications (backup Reply button)", notifOk)
        setRow(tvOverlay, btnOverlay, "Floating mic button over Maps (\"Display over other apps\")", FloatingButton.canShow(this))
    }

    /** Auto-send needs Android's Accessibility switch for the CarTalk helper. Explain, then open the settings. */
    private fun explainAutoSend() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Turn on the auto-send helper")
            .setMessage(
                "WhatsApp and Telegram don't let apps send messages for you, so CarTalk uses a small " +
                    "Accessibility helper that taps Send right after it opens the chat with your message.\n\n" +
                    "It can only see WhatsApp and Telegram, and only acts in the 15 seconds after you send a message with CarTalk.\n\n" +
                    "1. Tap Open settings.\n2. Find \"CarTalk auto-send\" (sometimes under Installed apps or Downloaded apps) and switch it on.\n" +
                    "3. If Android says it's restricted, use App info → ⋮ → Allow restricted settings first, just like for notification access."
            )
            .setPositiveButton("Open settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNeutralButton("Open App info") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun chooseCar() {
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val devices = try { adapter?.bondedDevices?.toList() } catch (e: SecurityException) { null }.orEmpty()
            .sortedBy { (it.name ?: it.address).lowercase() }
        if (devices.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices. Pair your car first in Bluetooth settings.", Toast.LENGTH_LONG).show()
            return
        }
        val chosen = Prefs.carDevices(this).toMutableSet()
        val names = devices.map { it.name ?: it.address }.toTypedArray()
        val checked = devices.map { it.address in chosen }.toBooleanArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Which one is your car?")
            .setMultiChoiceItems(names, checked) { _, i, on ->
                if (on) chosen.add(devices[i].address) else chosen.remove(devices[i].address)
            }
            .setPositiveButton("Done") { _, _ ->
                Prefs.setCarDevices(this, chosen)
                if (chosen.isNotEmpty()) Prefs.setCarAuto(this, true)
                findViewById<MaterialSwitch>(R.id.switchCar).isChecked = Prefs.carAuto(this)
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun carLabel(): String {
        val chosen = Prefs.carDevices(this)
        if (chosen.isEmpty()) return "No car chosen"
        val canRead = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
        val names = if (canRead) try {
            getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices
                ?.filter { it.address in chosen }?.mapNotNull { it.name }
        } catch (e: SecurityException) { null } else null
        return "Car: " + (names?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "${chosen.size} device(s)")
    }

    /** Extra steps for phone brands that stop background apps on their own. */
    private fun setupOemHint() {
        val brand = Build.MANUFACTURER.lowercase(Locale.ROOT)
        val (hint, action) = when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "Xiaomi phones: also allow Autostart and \"Display pop-up windows while running in the background\" for CarTalk, or the mic button may do nothing." to
                    Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", packageName)
            brand.contains("samsung") ->
                "Samsung phones: in Settings > Battery > Background usage limits, make sure CarTalk is not in Sleeping or Deep sleeping apps." to null
            brand.contains("huawei") || brand.contains("honor") || brand.contains("oppo") ||
                brand.contains("vivo") || brand.contains("realme") || brand.contains("oneplus") ->
                "Your phone may stop apps in the background. In the battery settings, allow CarTalk to run in the background and to start automatically." to null
            else -> return
        }
        tvOemHint.text = hint
        tvOemHint.visibility = View.VISIBLE
        if (action != null) {
            btnOem.text = "Open Xiaomi permissions"
            btnOem.visibility = View.VISIBLE
            btnOem.setOnClickListener {
                try { startActivity(action) } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
            }
        }
    }

    private fun setRow(label: TextView, button: MaterialButton, text: String, ok: Boolean) {
        label.text = if (ok) "✓  $text" else text
        button.visibility = if (ok) View.GONE else View.VISIBLE
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(this, ToggleTileService::class.java),
                getString(R.string.app_name),
                Icon.createWithResource(this, R.drawable.ic_tile),
                mainExecutor
            ) { }
        } else {
            Toast.makeText(
                this,
                "Swipe down twice from the top, tap the pencil (edit) icon, and drag the CarTalk tile into your buttons.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun buildAppList() {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed = pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != packageName }
        val selected = Prefs.selectedApps(this)
        val seen = Prefs.seenChatApps(this)
        val known = KnownApps.packages.keys.toList()

        fun label(pkg: String) = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }

        val suggested = installed
            .filter { it in KnownApps.packages || it in seen || it in selected }
            .sortedWith(compareBy({ known.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { label(it).lowercase() }))
        val others = installed.filter { it !in suggested }.sortedBy { label(it).lowercase() }

        appsContainer.removeAllViews()
        if (suggested.isEmpty()) {
            appsContainer.addView(TextView(this).apply {
                text = "No chat apps found yet. Install WhatsApp or Telegram, or tap Show all apps."
                setPadding(0, 16, 0, 16)
            })
        }
        val inflater = LayoutInflater.from(this)
        val list = if (showAll) suggested + others else suggested
        for (pkg in list) {
            val row = inflater.inflate(R.layout.item_app, appsContainer, false)
            val check = row.findViewById<MaterialCheckBox>(R.id.check)
            row.findViewById<TextView>(R.id.label).text = label(pkg)
            try {
                row.findViewById<ImageView>(R.id.icon).setImageDrawable(pm.getApplicationIcon(pkg))
            } catch (_: PackageManager.NameNotFoundException) {
            }
            check.isChecked = pkg in selected
            check.setOnCheckedChangeListener { _, v -> Prefs.setAppSelected(this, pkg, v) }
            row.setOnClickListener { check.toggle() }
            appsContainer.addView(row)
        }
        btnShowAll.text = if (showAll) "Show only chat apps" else "Show all apps"
    }
}
