// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import org.tinyflow.BubbleGesture.Release

class BubbleGestureTest {
    private val touch = BubbleGesture(12)

    @Test fun shortTapStartsHandsFreeAndDoesNotFinish() {
        touch.down(true)
        touch.move(3f, -5f)
        assertEquals(Release.TAP, touch.release())
        assertFalse(touch.startHold())
        assertEquals(Release.NONE, touch.release())
    }

    @Test fun heldPressFinishesOnceEvenAfterFingerDrift() {
        touch.down(true)
        touch.move(-3f, 2f)
        assertTrue(touch.startHold())
        assertFalse(touch.startHold())
        touch.move(-200f, 73f)
        assertTrue(touch.holding)
        assertFalse(touch.dragging)
        assertEquals(Release.FINISH, touch.release())
        assertEquals(Release.NONE, touch.release())
    }

    @Test fun immediateDragCannotRecordEvenIfFingerReturns() {
        touch.down(true)
        touch.move(9f, 9f)
        touch.move(0f, 0f)
        assertTrue(touch.dragging)
        assertFalse(touch.startHold())
        assertEquals(Release.DROP, touch.release())
    }

    @Test fun interruptionInvalidatesTimerAndRelease() {
        touch.down(true)
        touch.reset()
        assertFalse(touch.startHold())
        touch.down(true)
        assertTrue(touch.startHold())
        touch.reset()
        assertEquals(Release.NONE, touch.release())
        touch.down(true)
        assertEquals(Release.TAP, touch.release())
    }

    @Test fun recordingHandleIsDragOnly() {
        touch.down(false)
        assertFalse(touch.startHold())
        assertEquals(Release.NONE, touch.release())
        touch.down(false)
        touch.move(0f, -25f)
        assertEquals(Release.DROP, touch.release())
    }

    @Test fun slidesHorizontallyToClosestSideAndPreservesFreePosition() {
        for (x in listOf(15, 173, 174, 326)) {
            val pos = BubblePosition.fromDrag(x, 671, 400, 800, 52, 52)
            val dock = pos.docked(true)
            assertEquals(if (x < 174) 0 else 348, dock.left(400, 52))
            assertEquals(671, dock.top(800, 52))
            assertEquals(x, pos.docked(false).left(400, 52))
        }
    }

    @Test fun widePanelDocksOnSameSideAsCollapsedButton() {
        val pos = BubblePosition.fromDrag(150, 509, 400, 800, 52, 188).docked(true)
        assertEquals(212, pos.left(400, 52, 188))
        assertEquals(348, pos.left(400, 52))
        assertEquals(509, pos.top(800, 52))
    }
}
