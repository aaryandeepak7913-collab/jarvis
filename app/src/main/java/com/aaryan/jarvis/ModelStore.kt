package com.aaryan.jarvis

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads Whisper (sherpa-onnx int8 format) from Hugging Face into app storage. */
object ModelStore {
    val models = listOf("tiny.en", "base.en", "small.en")

    fun dir(ctx: Context, name: String) = File(ctx.filesDir, "whisper/$name")
    fun files(name: String) = listOf("$name-encoder.int8.onnx", "$name-decoder.int8.onnx", "$name-tokens.txt")

    /** Name of the downloaded model that is ready to use, or null. */
    fun installed(ctx: Context): String? {
        val n = ctx.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("whisperModel", null) ?: return null
        return if (files(n).all { File(dir(ctx, n), it).length() > 0 }) n else null
    }

    /** Blocking. Returns null on success, or an error message. */
    fun download(ctx: Context, name: String, progress: (String) -> Unit): String? {
        val d = dir(ctx, name); d.mkdirs()
        val base = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-$name/resolve/main/"
        try {
            for ((i, f) in files(name).withIndex()) {
                val out = File(d, f)
                if (out.length() > 0) continue
                val part = File(d, "$f.part")
                val c = URL(base + f).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "JarvisAssistant/1.0")
                if (c.responseCode != 200) return "Download failed (HTTP ${c.responseCode}) for $f"
                val total = c.contentLengthLong
                c.inputStream.use { inp ->
                    part.outputStream().use { o ->
                        val buf = ByteArray(65536)
                        var done = 0L; var n: Int; var last = 0L
                        while (inp.read(buf).also { n = it } > 0) {
                            o.write(buf, 0, n); done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 500) {
                                last = now
                                progress("File ${i + 1} of 3: ${done / 1_000_000} MB" + if (total > 0) " / ${total / 1_000_000} MB" else "")
                            }
                        }
                    }
                }
                if (!part.renameTo(out)) return "Couldn't save $f"
            }
        } catch (e: Exception) { return "Download error: ${e.message}" }
        ctx.getSharedPreferences("jarvis", Context.MODE_PRIVATE).edit().putString("whisperModel", name).apply()
        return null
    }
}
