package com.aaryan.jarvis

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlin.math.max
import kotlin.math.sqrt

/** Offline Whisper via sherpa-onnx: records one utterance (simple silence detection) and transcribes it. */
class Whisper(ctx: Context, name: String) {
    private val rec: OfflineRecognizer

    init {
        val d = ModelStore.dir(ctx, name).absolutePath
        rec = OfflineRecognizer(null, OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = "$d/$name-encoder.int8.onnx",
                    decoder = "$d/$name-decoder.int8.onnx",
                    language = "en", task = "transcribe"),
                tokens = "$d/$name-tokens.txt",
                numThreads = 4, modelType = "whisper")))
    }

    fun release() = rec.release()

    /** Blocking. Returns the transcript, or null if nothing was said. */
    fun listenAndTranscribe(): String? {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, max(min, 32000))
        if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); return null }
        ar.startRecording()
        val pcm = ShortArray(rate * 14); var len = 0
        val frame = ShortArray(320)
        var quiet = Double.MAX_VALUE; var cal = 0; var started = false; var loud = 0; var silentMs = 0; var ms = 0
        while (ms < 12000 && len + 320 <= pcm.size) {
            var got = 0
            while (got < 320) { val n = ar.read(frame, got, 320 - got); if (n <= 0) break; got += n }
            if (got < 320) break
            System.arraycopy(frame, 0, pcm, len, 320); len += 320; ms += 20
            var s = 0.0; for (x in frame) s += x.toDouble() * x
            val rms = sqrt(s / 320)
            if (cal < 15) { quiet = minOf(quiet, rms); cal++; continue }
            if (rms > max(450.0, quiet * 3)) { loud++; silentMs = 0; if (loud >= 3) started = true }
            else { loud = 0; if (started) silentMs += 20 }
            if (started && silentMs >= 900) break
            if (!started && ms > 6000) break
        }
        ar.stop(); ar.release()
        if (!started) return null
        val f = FloatArray(len) { pcm[it] / 32768f }
        val st = rec.createStream()
        st.acceptWaveform(f, rate)
        rec.decode(st)
        val text = rec.getResult(st).text
        st.release()
        return text.replace(Regex("\\[.*?\\]|\\(.*?\\)"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { null }
    }
}
