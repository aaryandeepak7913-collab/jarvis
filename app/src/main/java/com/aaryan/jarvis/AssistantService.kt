package com.aaryan.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

class AssistantService : Service() {
    companion object {
        @Volatile var instance: AssistantService? = null
        val lines = ConcurrentLinkedDeque<String>()
        @Volatile var listener: (() -> Unit)? = null
        fun log(s: String) { lines.addFirst(s); while (lines.size > 30) lines.removeLast(); listener?.invoke() }
    }

    private val main = Handler(Looper.getMainLooper())
    private var detector: WakeWordDetector? = null
    @Volatile private var loopRun = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var pendingResume = false
    private var tts: TextToSpeech? = null
    private var whisper: Whisper? = null
    private var ttsReady = false
    private lateinit var commands: Commands
    private var overlay: TextView? = null
    private val timeout = Runnable { finishHeard(null) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("jarvis", "Assistant", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "jarvis").setContentTitle("Jarvis")
            .setContentText("Listening for \"Hey Jarvis\"").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
        commands = Commands(this) { main.post { say(it, false) } }
        tts = TextToSpeech(this) { st ->
            ttsReady = st == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale("en", "IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { main.post { resumeOnce() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { main.post { resumeOnce() } }
                })
            } else log("No text-to-speech engine installed; replies show on screen only.")
        }
        reloadWhisper()
        Thread {
            try { detector = WakeWordDetector(this); main.post { startLoop() } }
            catch (e: Throwable) { log("Wake word model failed to load: ${e.message}") }
        }.start()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        instance = null; loopRun = false
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy(); tts?.shutdown(); hideOverlay(); detector?.close(); whisper?.release()
        super.onDestroy()
    }

    // ---------- wake word loop ----------
    private fun startLoop() {
        val det = detector ?: return
        if (loopRun) return
        loopRun = true
        Thread {
            val rate = 16000; val chunk = 1280
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, chunk * 8))
            } catch (e: Exception) { log("Mic error: ${e.message}"); loopRun = false; return@Thread }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { log("Mic not available."); loopRun = false; return@Thread }
            rec.startRecording(); det.reset()
            val buf = ShortArray(chunk); var filled = 0
            val armed = System.currentTimeMillis() + 1500
            while (loopRun) {
                val n = rec.read(buf, filled, chunk - filled)
                if (n <= 0) continue
                filled += n; if (filled < chunk) continue
                filled = 0
                if (det.process(buf) > 0.5f && System.currentTimeMillis() > armed) {
                    loopRun = false; main.post { onWake() }
                }
            }
            rec.stop(); rec.release()
        }.start()
    }

    fun reloadWhisper() {
        Thread {
            val name = ModelStore.installed(this) ?: return@Thread
            try {
                val w = Whisper(this, name)
                main.post { whisper?.release(); whisper = w; log("Whisper $name loaded") }
            } catch (e: Throwable) { log("Whisper failed to load: ${e.message}") }
        }.start()
    }

    private fun resumeOnce() {
        if (!pendingResume) return
        pendingResume = false; hideOverlay(); startLoop()
    }

    // ---------- listening ----------
    private fun onWake() {
        log("Wake word heard")
        try { ToneGenerator(AudioManager.STREAM_MUSIC, 80).startTone(ToneGenerator.TONE_PROP_ACK, 150) } catch (_: Exception) {}
        showOverlay("Listening…")
        listening = true
        val w = whisper
        if (w != null && getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("whisper", true)) {
            main.postDelayed(timeout, 40000)
            Thread {
                Thread.sleep(250)
                val t = try { w.listenAndTranscribe() } catch (e: Throwable) { log("Whisper error: ${e.message}"); null }
                main.post { finishHeard(t) }
            }.start()
            return
        }
        main.postDelayed(timeout, 15000)
        val popup = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("popup", false)
        val comp = pickRecognizer()
        if (popup || comp == null) {
            PopupSpeechActivity.callback = { t -> main.post { finishHeard(t) } }
            try {
                startActivity(Intent(this, PopupSpeechActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { finishHeard(null) }
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(this, comp)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(p: Bundle?) {}
            override fun onEvent(t: Int, p: Bundle?) {}
            override fun onError(e: Int) { log("Speech error $e"); finishHeard(null) }
            override fun onResults(res: Bundle?) {
                finishHeard(res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            }
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
    }

    private fun pickRecognizer(): ComponentName? {
        val svcs = packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        val def = Settings.Secure.getString(contentResolver, "voice_recognition_service")
            ?.let { ComponentName.unflattenFromString(it) }
        if (def != null && svcs.any { it.serviceInfo.packageName == def.packageName }) return def
        return svcs.firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
    }

    private fun finishHeard(text: String?) {
        if (!listening) return
        listening = false
        main.removeCallbacks(timeout)
        recognizer?.destroy(); recognizer = null
        handleHeard(text)
    }

    fun runText(text: String) { pendingResume = true; handleHeard(text) }

    private fun handleHeard(text: String?) {
        pendingResume = true
        if (text.isNullOrBlank()) { say("I didn't catch that.", true); return }
        log("Heard: $text"); showOverlay(text)
        Thread { commands.handle(text) { r -> main.post { say(r, true) } } }.start()
    }

    // ---------- speaking + overlay ----------
    private fun say(text: String, resume: Boolean) {
        log("Jarvis: $text"); showOverlay(text)
        if (resume) pendingResume = true
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u")
            main.postDelayed({ if (resume) resumeOnce() }, 15000)
        } else main.postDelayed({ if (resume) resumeOnce() else hideOverlay() }, 3000)
        if (!resume) main.postDelayed({ hideOverlay() }, 5000)
    }

    private fun showOverlay(text: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlay == null) {
            val tv = TextView(this).apply {
                setTextColor(Color.WHITE); textSize = 16f; setPadding(48, 28, 48, 28)
                background = GradientDrawable().apply { setColor(0xE6101820.toInt()); cornerRadius = 56f }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 180 }
            try { getSystemService(WindowManager::class.java).addView(tv, lp); overlay = tv } catch (_: Exception) {}
        }
        overlay?.text = text
    }

    private fun hideOverlay() {
        overlay?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }
        overlay = null
    }
}
