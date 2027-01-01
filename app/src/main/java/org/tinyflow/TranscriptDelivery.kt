// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

internal fun Context.copySensitiveText(text: String): Boolean {
    if (text.isBlank() || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
    val clip = ClipData.newPlainText("TinyFlow", text)
    clip.description.extras = PersistableBundle().apply {
        // ClipDescription.EXTRA_IS_SENSITIVE's compatibility key for SDKs before 33.
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    return try {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        true
    } catch (_: SecurityException) {
        false
    }
}

/** A rejected insertion must never silently become a clipboard write. */
internal enum class Delivery { DONE, INVALID, OFFER_COPY, RETRY_COPY }

internal fun deliverVoice(
    eligible: Boolean, copyInstead: Boolean, insert: () -> Boolean, copy: () -> Boolean
): Delivery = when {
    !eligible -> Delivery.INVALID
    copyInstead -> if (copy()) Delivery.DONE else Delivery.RETRY_COPY
    insert() -> Delivery.DONE
    else -> Delivery.OFFER_COPY
}
