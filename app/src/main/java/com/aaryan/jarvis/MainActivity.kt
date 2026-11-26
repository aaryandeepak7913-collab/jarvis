package com.aaryan.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var input: EditText
    private lateinit var modelStatus: TextView
    @Volatile private var downloading = false
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 90, 40, 40) }
        root.addView(TextView(this).apply { text = "Jarvis"; textSize = 30f })
        status = TextView(this).apply { textSize = 14f; setPadding(0, 20, 0, 20) }
        root.addView(status)
        root.addView(btn("1. Allow microphone + notifications") {
            val p = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        })
        root.addView(btn("2. Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(btn("3. Battery: set Jarvis to unrestricted") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
        root.addView(btn("4. Connect Shizuku (Wi-Fi / Bluetooth)") {
            try {
                if (!Shizuku.pingBinder()) toast("Start Shizuku first")
                else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) Shizuku.requestPermission(100)
                else toast("Already connected")
            } catch (e: Exception) { toast("Shizuku not available") }
        })
        root.addView(Switch(this).apply {
            text = "Use popup speech engine (Whisper+ etc.) instead"
            isChecked = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("popup", false)
            setOnCheckedChangeListener { _, c -> getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("popup", c).apply() }
        })
        root.addView(Switch(this).apply {
            text = "Use downloaded Whisper model"
            isChecked = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("whisper", true)
            setOnCheckedChangeListener { _, c -> getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("whisper", c).apply() }
        })
        val spin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, ModelStore.models)
            setSelection(1)
        }
        root.addView(spin)
        modelStatus = TextView(this).apply { textSize = 13f }
        root.addView(btn("5. Download speech model from Hugging Face") {
            if (downloading) { toast("Already downloading"); return@btn }
            downloading = true
            val name = spin.selectedItem as String
            Thread {
                val err = ModelStore.download(this, name) { p -> runOnUiThread { modelStatus.text = "Downloading $name: $p" } }
                downloading = false
                runOnUiThread {
                    modelStatus.text = err ?: "Downloaded $name. Loading it now."
                    if (err == null) AssistantService.instance?.reloadWhisper()
                    refresh()
                }
            }.start()
        })
        root.addView(modelStatus)
        root.addView(btn("Start assistant") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) toast("Do step 1 first")
            else { startForegroundService(Intent(this, AssistantService::class.java)); root.postDelayed({ refresh() }, 600) }
        })
        root.addView(btn("Stop assistant") {
            stopService(Intent(this, AssistantService::class.java)); root.postDelayed({ refresh() }, 600)
        })
        input = EditText(this).apply { hint = "Type a command to test, e.g. torch on" }
        root.addView(input)
        root.addView(btn("Run") {
            val t = input.text.toString()
            val svc = AssistantService.instance
            if (svc == null) toast("Start the assistant first") else if (t.isNotBlank()) { svc.runText(t); input.setText("") }
        })
        logView = TextView(this).apply { textSize = 13f; setPadding(0, 24, 0, 0) }
        root.addView(logView)
        setContentView(ScrollView(this).apply { addView(root) })
        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        AssistantService.listener = { runOnUiThread { logView.text = AssistantService.lines.joinToString("\n") } }
        refresh()
    }

    override fun onPause() { AssistantService.listener = null; super.onPause() }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (_: Throwable) {}
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r); refresh()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun refresh() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val shz = try {
            if (!Shizuku.pingBinder()) "not running"
            else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) "connected" else "running, not allowed yet"
        } catch (e: Throwable) { "not available" }
        status.text = "Microphone: ${if (mic) "OK" else "missing"}\n" +
            "Overlay: ${if (Settings.canDrawOverlays(this)) "OK" else "missing"}\n" +
            "Shizuku: $shz\n" +
            "Speech model: ${ModelStore.installed(this) ?: "none yet, do step 5"}\n" +
            "Assistant: ${if (AssistantService.instance != null) "running, say \"Hey Jarvis\"" else "stopped"}"
        logView.text = AssistantService.lines.joinToString("\n")
    }
}
