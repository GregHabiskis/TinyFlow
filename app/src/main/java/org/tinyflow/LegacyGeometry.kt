// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

internal data class LegacyEdges(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal fun legacySafeArea(
    width: Int, height: Int, usableWidth: Int, usableHeight: Int,
    stable: LegacyEdges, cutout: LegacyEdges, frameTop: Int
): LegacyEdges {
    // A size difference has no side information. Use it only when stable bars
    // provide no navigation-bar edge, and assume the conventional right side.
    val fallback = stable.left == 0 && stable.right == 0 && stable.bottom == 0
    val left = maxOf(stable.left, cutout.left)
    val top = maxOf(stable.top, cutout.top, frameTop)
    val right = maxOf(stable.right, cutout.right, if (fallback) width - usableWidth else 0)
    val bottom = maxOf(stable.bottom, cutout.bottom, if (fallback) height - usableHeight else 0)
    return LegacyEdges(left, top, width - right, height - bottom)
}

internal fun legacyKeyboardTop(frameBottom: Int, insetTop: Int, safeBottom: Int, threshold: Int): Int {
    val top = minOf(frameBottom, insetTop)
    return if (top < safeBottom - threshold) top else Int.MAX_VALUE
}
