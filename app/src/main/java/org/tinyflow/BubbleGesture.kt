// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

/** A press can become a drag or a hold, never both. Only idle-button presses start recording. */
internal class BubbleGesture(private val slop: Int) {
    companion object {
        const val HOLD_MS = 170L
    }

    enum class Release { NONE, TAP, DROP, FINISH }
    private enum class State { IDLE, PENDING, DRAG_HANDLE, DRAGGING, HOLDING }
    private var state = State.IDLE
    val holding get() = state == State.HOLDING
    val dragging get() = state == State.DRAGGING

    fun down(onButton: Boolean) {
        state = if (onButton) State.PENDING else State.DRAG_HANDLE
    }

    fun startHold(): Boolean {
        if (state != State.PENDING) return false
        state = State.HOLDING
        return true
    }

    fun move(dx: Float, dy: Float) {
        if ((state == State.PENDING || state == State.DRAG_HANDLE) &&
            dx * dx + dy * dy > slop.toFloat() * slop) state = State.DRAGGING
    }

    fun release(): Release {
        val result = when (state) {
            State.PENDING -> Release.TAP
            State.DRAGGING -> Release.DROP
            State.HOLDING -> Release.FINISH
            else -> Release.NONE
        }
        reset()
        return result
    }

    fun reset() { state = State.IDLE }
}
