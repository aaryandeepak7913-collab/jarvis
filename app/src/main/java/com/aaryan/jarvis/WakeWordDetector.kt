package com.aaryan.jarvis

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** openWakeWord pipeline: 1280-sample chunks -> mel -> embedding -> wake model score. */
class WakeWordDetector(private val ctx: Context, model: String = "hey_jarvis_v0.1.onnx") {
    private val env = OrtEnvironment.getEnvironment()
    private fun load(n: String) = env.createSession(ctx.assets.open(n).readBytes())
    private val mel = load("melspectrogram.onnx")
    private val emb = load("embedding_model.onnx")
    private val ww = load(model)
    private val raw = FloatArray(1760)
    private val melFrames = ArrayList<FloatArray>()
    private val feats = ArrayList<FloatArray>()

    init { reset() }

    fun reset() {
        raw.fill(0f); melFrames.clear(); feats.clear()
        repeat(76) { melFrames.add(FloatArray(32) { 1f }) }
    }

    private fun tensor(data: FloatArray, vararg shape: Long): OnnxTensor {
        val fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data); fb.rewind()
        return OnnxTensor.createTensor(env, fb, shape)
    }

    private fun run(s: OrtSession, t: OnnxTensor): FloatArray =
        s.run(mapOf(s.inputNames.first() to t)).use { r ->
            val fb = (r[0] as OnnxTensor).floatBuffer
            FloatArray(fb.remaining()).also { fb.get(it) }
        }

    /** pcm must hold exactly 1280 samples (80 ms at 16 kHz). Returns wake score 0..1. */
    fun process(pcm: ShortArray): Float {
        System.arraycopy(raw, 1280, raw, 0, 480)
        for (i in 0 until 1280) raw[480 + i] = pcm[i].toFloat()
        val m = tensor(raw, 1, 1760).use { run(mel, it) }
        var o = 0
        while (o + 32 <= m.size) { val k = o; melFrames.add(FloatArray(32) { m[k + it] / 10f + 2f }); o += 32 }
        while (melFrames.size > 200) melFrames.removeAt(0)
        val win = FloatArray(76 * 32)
        val st = melFrames.size - 76
        for (i in 0 until 76) System.arraycopy(melFrames[st + i], 0, win, i * 32, 32)
        feats.add(tensor(win, 1, 76, 32, 1).use { run(emb, it) })
        while (feats.size > 32) feats.removeAt(0)
        if (feats.size < 16) return 0f
        val f = FloatArray(16 * 96)
        for (i in 0 until 16) System.arraycopy(feats[feats.size - 16 + i], 0, f, i * 96, 96)
        return tensor(f, 1, 16, 96).use { run(ww, it) }[0]
    }

    fun close() { mel.close(); emb.close(); ww.close() }
}
