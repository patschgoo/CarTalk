package com.cartalk.app

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
    private lateinit var btnAppInfo: MaterialButton
    private lateinit var btnMic: MaterialButton
    private lateinit var tvMic: TextView
    private lateinit var btnNotif: MaterialButton
    private lateinit var tvNotif: TextView
    private lateinit var btnOverlay: MaterialButton
    private lateinit var tvOverlay: TextView
    private lateinit var appsContainer: LinearLayout
    private lateinit var btnShowAll: MaterialButton
    private var showAll = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Notifications.ensureChannels(this)

        switchEnabled = findViewById(R.id.switchEnabled)
        tvStatus = findViewById(R.id.tvStatus)
        btnAccess = findViewById(R.id.btnAccess)
        tvAccess = findViewById(R.id.tvAccess)
        tvRestricted = findViewById(R.id.tvRestricted)
        btnAppInfo = findViewById(R.id.btnAppInfo)
        btnMic = findViewById(R.id.btnMic)
        tvMic = findViewById(R.id.tvMic)
        btnNotif = findViewById(R.id.btnNotif)
        tvNotif = findViewById(R.id.tvNotif)
        btnOverlay = findViewById(R.id.btnOverlay)
        tvOverlay = findViewById(R.id.tvOverlay)
        appsContainer = findViewById(R.id.appsContainer)
        btnShowAll = findViewById(R.id.btnShowAll)

        switchEnabled.setOnCheckedChangeListener { _, checked ->
            if (checked != Prefs.isEnabled(this)) Prefs.setEnabled(this, checked)
            refresh()
        }
        btnAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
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
            startActivity(ReplyActivity.intent(this, -1))
        }
    }

    override fun onResume() {
        super.onResume()
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this)
        refresh()
        buildAppList()
        Notifications.updateStatus(this)
    }

    override fun onPause() {
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == Prefs.KEY_ENABLED) refresh()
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
        tvRestricted.visibility = if (access) View.GONE else View.VISIBLE
        btnAppInfo.visibility = if (access) View.GONE else View.VISIBLE
        setRow(tvMic, btnMic, "Microphone (for voice replies)", granted(Manifest.permission.RECORD_AUDIO))
        val notifOk = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
        setRow(tvNotif, btnNotif, "Show reply buttons", notifOk)
        setRow(tvOverlay, btnOverlay, "Big mic button on top of Maps", FloatingButton.canShow(this))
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
