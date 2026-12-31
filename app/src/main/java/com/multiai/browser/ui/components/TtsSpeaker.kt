package com.multiai.browser.ui.components

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

@Stable
class TtsSpeakerState internal constructor(
    private val engine: TextToSpeech?,
    private val isReady: () -> Boolean
) {
    var activeId by mutableStateOf<String?>(null)
        internal set

    fun toggle(id: String, text: String) {
        val tts = engine ?: return
        if (!isReady()) return
        if (activeId == id) {
            tts.stop()
            activeId = null
            return
        }
        val clean = text.trim()
        if (clean.isEmpty()) return
        val hasArabic = clean.any { ch -> ch in '\u0600'..'\u06FF' }
        val locale = if (hasArabic) Locale("ar") else Locale.US
        runCatching { tts.setLanguage(locale) }
        activeId = id
        tts.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() {
        runCatching { engine?.stop() }
        activeId = null
    }
}

@Composable
fun rememberTtsSpeaker(): TtsSpeakerState {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var stateRef by remember { mutableStateOf<TtsSpeakerState?>(null) }

    val tts = remember(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
        }
        instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (stateRef?.activeId == utteranceId) stateRef?.activeId = null
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (stateRef?.activeId == utteranceId) stateRef?.activeId = null
            }
        })
        instance
    }

    val state = remember(tts) {
        TtsSpeakerState(tts) { ready }.also { stateRef = it }
    }

    DisposableEffect(tts) {
        onDispose {
            runCatching {
                tts.stop()
                tts.shutdown()
            }
        }
    }
    return state
}
