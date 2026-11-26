package com.aaryan.jarvis

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Shell {
    fun check(): String? {
        if (!Shizuku.pingBinder()) return "Shizuku isn't running. Start it in the Shizuku app first."
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return "Allow Jarvis inside Shizuku first."
        return null
    }

    fun run(cmd: String): String {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
        p.waitFor()
        return out.trim()
    }
}

class Commands(private val ctx: Context, private val announce: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val timers = mutableListOf<Runnable>()
    @Volatile private var ringing = false

    /** Blocking: call off the main thread. */
    fun handle(raw: String, reply: (String) -> Unit) {
        val t = raw.lowercase(Locale.ROOT)
            .replace("wi-fi", "wifi").replace("wi fi", "wifi").replace("blue tooth", "bluetooth")
            .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
            .replace(Regex("^(hey |ok |okay )?(jarvis )?(please )?"), "")
        reply(try { dispatch(numbers(t)) } catch (e: Exception) { "That failed: ${e.message}" })
    }

    private fun has(t: String, re: String) = Regex(re).containsMatchIn(t)
    private fun wantsOn(t: String) = !has(t, "\\b(off|disable|stop|close|kill)\\b")

    private fun dispatch(t: String): String {
        if (ringing && has(t, "\\b(stop|dismiss|silence|quiet)\\b")) { ringing = false; return "Okay." }
        return when {
            "timer" in t -> timer(t)
            has(t, "\\b(torch|flashlight|flash light)\\b") -> torch(wantsOn(t))
            "wifi" in t -> shell("svc wifi " + if (wantsOn(t)) "enable" else "disable", "Wi-Fi ${onOff(t)}.")
            "bluetooth" in t -> shell(
                if (wantsOn(t)) "svc bluetooth enable || cmd bluetooth_manager enable"
                else "svc bluetooth disable || cmd bluetooth_manager disable", "Bluetooth ${onOff(t)}.")
            "mobile data" in t -> shell("svc data " + if (wantsOn(t)) "enable" else "disable", "Mobile data ${onOff(t)}.")
            "airplane mode" in t || "flight mode" in t ->
                shell("cmd connectivity airplane-mode " + if (wantsOn(t)) "enable" else "disable", "Airplane mode ${onOff(t)}.")
            "volume" in t || has(t, "^(mute|unmute)$") -> volume(t)
            has(t, "what time|time is it|current time") -> "It's " + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + "."
            has(t, "what day|today s date|what is the date|what s the date") ->
                "Today is " + SimpleDateFormat("EEEE, d MMMM", Locale.US).format(Date()) + "."
            "battery" in t -> {
                val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                "Battery is at ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent."
            }
            has(t, "^(open|launch|start) ") -> openApp(t.replace(Regex("^(open|launch|start) "), ""))
            else -> web(t)
        }
    }

    private fun onOff(t: String) = if (wantsOn(t)) "on" else "off"

    private fun shell(cmd: String, ok: String): String {
        Shell.check()?.let { return it }
        val out = Shell.run(cmd)
        return if (has(out.lowercase(), "exception|error|not found|denied")) "It didn't work: ${out.take(80)}" else ok
    }

    private fun torch(on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            val c = cm.getCameraCharacteristics(it)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "I can't find a flashlight."
        cm.setTorchMode(id, on)
        return if (on) "Torch on." else "Torch off."
    }

    private fun volume(t: String): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        Regex("\\d+").find(t)?.let {
            val p = it.value.toInt().coerceIn(0, 100)
            am.setStreamVolume(s, max * p / 100, 0); return "Volume $p percent."
        }
        when {
            "unmute" in t -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0)
            "mute" in t -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0)
            has(t, "max|full") -> am.setStreamVolume(s, max, 0)
            has(t, "up|increase|louder|raise") -> am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, 0)
            has(t, "down|decrease|lower|quiet") -> am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, 0)
            else -> return "Say volume up, down, mute, or a number."
        }
        return "Done."
    }

    private val words = mapOf("zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13,
        "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60)

    private fun numbers(t: String): String {
        var s = t.replace(Regex("\\b(a|an) (second|minute|hour)"), "1 $2").replace("half an hour", "30 minutes")
        s = s.replace(Regex("\\b(twenty|thirty|forty|fifty) (one|two|three|four|five|six|seven|eight|nine)\\b")) {
            (words[it.groupValues[1]]!! + words[it.groupValues[2]]!!).toString()
        }
        return s.split(" ").joinToString(" ") { words[it]?.toString() ?: it }
    }

    private fun timer(t: String): String {
        if (has(t, "\\b(cancel|stop|clear|delete)\\b")) {
            timers.forEach { main.removeCallbacks(it) }; timers.clear(); ringing = false
            return "Timers cancelled."
        }
        var secs = 0L
        Regex("(\\d+) (second|sec|minute|min|hour|hr)s?").findAll(t).forEach {
            secs += it.groupValues[1].toLong() * when (it.groupValues[2][0]) { 's' -> 1; 'm' -> 60; else -> 3600 }
        }
        if (secs <= 0) return "For how long should the timer be?"
        val label = listOf(secs / 3600 to "hour", secs % 3600 / 60 to "minute", secs % 60 to "second")
            .filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" + if (it.first > 1) "s" else "" }
        val r = object : Runnable {
            override fun run() { timers.remove(this); ring(); announce("Your $label timer is done.") }
        }
        timers.add(r); main.postDelayed(r, secs * 1000)
        return "Timer set for $label."
    }

    private fun ring() {
        ringing = true
        val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        var n = 0
        main.post(object : Runnable {
            override fun run() {
                if (!ringing || n++ >= 25) { ringing = false; tg.release(); return }
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
                main.postDelayed(this, 800)
            }
        })
    }

    private fun openApp(name: String): String {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        fun lab(i: Int) = apps[i].loadLabel(pm).toString().lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        val q = name.removeSuffix(" app").trim()
        val idx = apps.indices
        val hit = idx.firstOrNull { lab(it) == q } ?: idx.firstOrNull { lab(it).startsWith(q) }
            ?: idx.firstOrNull { lab(it).contains(q) } ?: idx.firstOrNull { lab(it).length > 2 && q.contains(lab(it)) }
            ?: return "I couldn't find an app called $q."
        val ai = apps[hit].activityInfo
        ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(ai.packageName, ai.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening ${lab(hit)}."
    }

    private fun web(t: String): String {
        val q = t.replace(Regex("^(what is|what s|what are|who is|who was|who are|tell me about|define|search for|search|google|look up|find)\\s+"), "")
        answer(q)?.let { return it }
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://duckduckgo.com/?q=" + URLEncoder.encode(q, "UTF-8"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "I opened a web search for $q."
        } catch (e: Exception) { "I have no browser to open results." }
    }

    private fun answer(q: String): String? = try {
        val c = URL("https://api.duckduckgo.com/?q=" + URLEncoder.encode(q, "UTF-8") +
            "&format=json&no_html=1&skip_disambig=1&t=jarvis").openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "JarvisAssistant/1.0")
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val a = j.optString("Answer").ifBlank { j.optString("AbstractText") }.ifBlank { j.optString("Definition") }
        if (a.isBlank() || a.startsWith("{") || a.startsWith("[")) null
        else a.take(320).let { s -> s.lastIndexOf('.').let { i -> if (i > 80) s.substring(0, i + 1) else s } }
    } catch (e: Exception) { null }
}
