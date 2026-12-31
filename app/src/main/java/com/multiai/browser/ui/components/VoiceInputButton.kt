package com.multiai.browser.ui.components

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.multiai.browser.data.settings.AppLanguage
import com.multiai.browser.data.settings.AppStrings

/**
 * Speech-to-text microphone button using Android's system [RecognizerIntent].
 * Fails gracefully with a Toast when no speech engine is present.
 */
@Composable
fun VoiceInputButton(
    language: AppLanguage,
    enabled: Boolean = true,
    onResult: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                onResult(spoken)
            }
        }
    }

    IconButton(
        onClick = {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    if (language == AppLanguage.ARABIC) "ar-EG" else "en-US"
                )
                putExtra(
                    RecognizerIntent.EXTRA_PROMPT,
                    AppStrings.tr(language, "Speak your prompt", "تحدث لإدخال رسالتك")
                )
            }
            try {
                launcher.launch(intent)
            } catch (_: Exception) {
                Toast.makeText(
                    context,
                    AppStrings.tr(
                        language,
                        "No voice recognition service available on this device.",
                        "خدمة التعرف على الصوت غير متوفرة على هذا الجهاز."
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }
        },
        enabled = enabled,
        modifier = modifier.size(34.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = AppStrings.tr(language, "Voice input", "إدخال صوتي"),
            modifier = Modifier.size(18.dp)
        )
    }
}
