// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import kotlinx.coroutines.flow.MutableStateFlow

/** Shared UI observes an inactive controller; this variant has no foreground service. */
internal object MicService {
    val running = MutableStateFlow<DictationController?>(null)
}
