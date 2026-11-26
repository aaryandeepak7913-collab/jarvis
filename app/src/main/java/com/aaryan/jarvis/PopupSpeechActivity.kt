package com.aaryan.jarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent

/** Fallback: uses any app that handles ACTION_RECOGNIZE_SPEECH (Whisper+, FUTO Voice Input...). */
class PopupSpeechActivity : Activity() {
    companion object { var callback: ((String?) -> Unit)? = null }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try {
            startActivityForResult(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true), 1)
        } catch (e: Exception) { callback?.invoke(null); callback = null; finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        callback?.invoke(if (res == RESULT_OK) text else null)
        callback = null
        finish()
    }
}
