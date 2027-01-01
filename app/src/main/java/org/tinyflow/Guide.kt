// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun Guide(prefs: SharedPreferences, tick: () -> Unit) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    if (!persistentBubbleAvailable) {
        val appName = stringResource(R.string.app_name)
        val voiceInputName = stringResource(R.string.voice_input_method)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Using $appName", style = MaterialTheme.typography.headlineSmall)
            if (!BuildConfig.LITE_BUILD) {
                Text("The persistent bubble requires Android 13 or later. Use keyboard mic or Quick Settings on this device.",
                    color = colors.onSurfaceVariant)
            }
            Text("On Main, download a language and allow microphone access. Your speech is processed on this device.",
                color = colors.onSurfaceVariant)
            Text("Keyboard mic", style = MaterialTheme.typography.titleMedium)
            Text("Enable $voiceInputName in Android's keyboard settings. Keep your usual keyboard as the default. In a compatible keyboard such as HeliBoard, tap the microphone, speak, then confirm to insert your words or cancel to discard them.",
                color = colors.onSurfaceVariant)
            Text("Change languages", style = MaterialTheme.typography.titleMedium)
            Text("Choose languages on Main with Change. While recording, tap the language code beside the waveform to switch languages. Words already spoken are kept.",
                color = colors.onSurfaceVariant)
            Text("Quick Settings", style = MaterialTheme.typography.titleMedium)
            Text("Open Quick Settings, edit your tiles, and add $appName. Tap the tile, speak, then confirm to copy your words and paste them where you need them.",
                color = colors.onSurfaceVariant)
            if (Build.VERSION.SDK_INT == 28) {
                Text(stringResource(R.string.android_9_clipboard_warning), color = colors.onSurface)
            }
            Text("Neither option needs accessibility access.", color = colors.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }
        return
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Using the bubble", style = MaterialTheme.typography.headlineSmall)
        Text("On Main, download a language, allow microphone access and enable accessibility for the persistent bubble, then turn it on. Keyboard mic and Quick Settings do not need accessibility access. Tap a text field to bring up your keyboard.",
            color = colors.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segment(listOf("Move", "Tap", "Hold"), mode) { mode = it; tick() }
                Preview(prefs.getInt(FloatingBubble.SIZE, 52),
                    prefs.getInt(BubbleStyle.BUBBLE, android.graphics.Color.BLACK), BubbleStyle.opacity(prefs, false),
                    prefs.getInt(BubbleStyle.CONTROLS, android.graphics.Color.BLACK), BubbleStyle.opacity(prefs, true),
                    prefs.getFloat("screenX", .97f) >= .5f, mode)
                Text(listOf("Find a comfortable spot", "Record hands-free", "Talk while holding")[mode],
                    style = MaterialTheme.typography.titleMedium)
                Text(when (mode) {
                    0 -> "Drag right away to move the bubble. You can leave it over the keys. Next time the keyboard opens, TinyFlow lifts it just above the keys and remembers that spot."
                    1 -> "Tap once and speak. Tap ✓ to insert your words at the cursor or × to discard them. Drag the waveform to move the controls."
                    else -> "Hold until the waveform appears. Speak and release to insert. To cancel, slide down to the red × and release when the bubble snaps in."
                }, color = colors.onSurfaceVariant)
            }
        }
        listOf(
            "Switch to hands-free" to "While holding, slide toward the double arrow until the circle fills. Release and keep talking. Tap ✓ when you finish.",
            "Take a break" to "Drag the idle bubble to the sleep icon for a 10-minute pause. Shake your phone or tap Resume now on Main to wake it.",
            "Change languages" to "Choose languages on Main with Change. While recording hands-free, tap the code left of the waveform to switch languages. Words already spoken are kept.",
            "Recover your words" to "If an app misses your dictation, open Main and copy the last transcript within two minutes, before starting another recording.",
            "HeliBoard mic button" to "Enable TinyFlow Voice Input in Android's keyboard settings. Keep HeliBoard as your default. Tap its microphone to dictate with the floating bubble. Confirm to insert at the cursor or cancel to return without inserting.",
            "Quick Settings" to "Add the TinyFlow tile to Quick Settings. Tap it to start the floating bubble. Confirm to copy your words, then paste them anywhere."
        ).forEach { (name, detail) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(detail, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
