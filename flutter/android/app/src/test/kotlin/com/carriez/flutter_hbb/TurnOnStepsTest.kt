package com.carriez.flutter_hbb

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "Turn on remote support" screen's four answers (contract section 8, v0.123; NXTPOSV2RS-75). */
class TurnOnStepsTest {
    private val refused = TurnOnSupportActivity.RESULT_REFUSED
    private val switchedOff = TurnOnSupportActivity.RESULT_SWITCHED_OFF
    private val staffSaidNo = TurnOnSupportActivity.RESULT_STAFF_SAID_NO
    private val done = Activity.RESULT_OK

    @Test
    fun theFourAnswersAreDistinctAndNoneIsNoAnswer() {
        val all = listOf(done, refused, switchedOff, staffSaidNo)
        assertEquals(4, all.toSet().size)
        // 0 is what NextPOS gets when the screen dies without answering: "not done", never one of these.
        assertTrue(Activity.RESULT_CANCELED !in all)
    }

    @Test
    fun aRefusedOpenerIsRefusedWithoutLookingAtTheSwitchOrScreenSharing() {
        var looked = false
        for (off in listOf(true, false)) for (ready in listOf(true, false)) {
            assertEquals(refused, TurnOnSteps.first(false, { looked = true; off }, { looked = true; ready }))
        }
        assertTrue("nothing about the tablet is read for a refused opener", !looked)
    }

    @Test
    fun switchedOffWinsOverEverythingButARefusal() {
        for (ready in listOf(true, false)) assertEquals(switchedOff, TurnOnSteps.first(true, { true }, { ready }))
    }

    @Test
    fun alreadySharingIsDoneWithoutAPrompt() {
        assertEquals(done, TurnOnSteps.first(true, { false }, { true }))
    }

    @Test
    fun otherwiseStaffAreAsked() {
        assertNull(TurnOnSteps.first(true, { false }, { false }))
    }

    @Test
    fun onlyAllowWithThePermissionIsDone() {
        assertEquals(done, TurnOnSteps.answer(Activity.RESULT_OK, true))
        assertEquals(staffSaidNo, TurnOnSteps.answer(Activity.RESULT_OK, false))
        assertEquals(staffSaidNo, TurnOnSteps.answer(Activity.RESULT_CANCELED, false))
        assertEquals(staffSaidNo, TurnOnSteps.answer(Activity.RESULT_CANCELED, true))
        assertEquals(staffSaidNo, TurnOnSteps.answer(42, true))
    }
}
