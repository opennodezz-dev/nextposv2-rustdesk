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

    @Test
    fun aRefusedStartIsNotDoneAndNotOneOfTheFourAnswers() {
        assertEquals(done, TurnOnSteps.afterStart(true))
        assertEquals(Activity.RESULT_CANCELED, TurnOnSteps.afterStart(false))
        assertTrue(TurnOnSteps.afterStart(false) !in listOf(done, refused, switchedOff, staffSaidNo))
    }

    // NXTPOSV2RS-87: Android refuses a foreground start once the prompt has been up about 10 seconds.
    @Test
    fun aRunningServiceGetsThePermissionWithAPlainStart() {
        assertEquals(false, TurnOnSteps.startAsForeground(serviceInForeground = true))
        assertEquals(true, TurnOnSteps.startAsForeground(serviceInForeground = false))
    }

    @Test
    fun theServiceStartsBeforeAndroidsPromptIsShown() {
        val src = java.io.File("src/main/kotlin/com/carriez/flutter_hbb/TurnOnSupportActivity.kt").readText()
        val early = src.indexOf("        startServiceEarly()\n")
        val ask = src.indexOf("startActivityForResult(ask, REQ_REQUEST_MEDIA_PROJECTION)")
        assertTrue("onCreate starts the service", early > 0)
        assertTrue("and does it before showing the prompt", ask > early)
        assertTrue("the hand-over after Allow asks TurnOnSteps how to start",
            src.contains("TurnOnSteps.startAsForeground(MainService.inForeground)"))
    }

    @Test
    fun aNoStopsTheServiceOnlyWhileItStillWaitsForAllow() {
        assertEquals(true, TurnOnSteps.stopOnNo(waitingForAllow = true))
        assertEquals(false, TurnOnSteps.stopOnNo(waitingForAllow = false))
        val src = java.io.File("src/main/kotlin/com/carriez/flutter_hbb/TurnOnSupportActivity.kt").readText()
        val no = src.indexOf("staff said no to screen sharing\")")
        assertTrue("a no undoes the early start", no > 0 && src.indexOf("undoEarlyStart()", no) in no..(no + 120))
        assertTrue("so does Allow that couldn't be used", src.contains("if (!started) undoEarlyStart()"))
        assertTrue("decided on the wait, not on who started it", src.contains("TurnOnSteps.stopOnNo(MainService.waitForAllow)"))
        val svc = java.io.File("src/main/kotlin/com/carriez/flutter_hbb/MainService.kt").readText()
        assertTrue("the support server waits for Allow when started early",
            svc.contains("if (!NextposSwitch.isOff(this) && !waitForAllow) startSupportServer()"))
        val start = svc.indexOf("fun startSupportServer()")
        assertTrue("any real start ends the wait", start > 0 && svc.indexOf("waitForAllow = false", start) in start..(start + 300))
    }

    @Test
    fun switchedOffWhileAskedIsNotDone() {
        assertEquals(switchedOff, TurnOnSteps.afterAllow { true })
        assertNull(TurnOnSteps.afterAllow { false })
    }

    @Test
    fun everyStartOfTheServiceReachesTheForeground() {
        val svc = java.io.File("src/main/kotlin/com/carriez/flutter_hbb/MainService.kt").readText()
        assertTrue("an early start to a service out of the foreground", svc.contains("if (intent?.action == null && !foreground) createForegroundNotification()"))
        assertTrue("a start that finds support switched off", svc.contains("if (!foreground) { createForegroundNotification(); destroy() }"))
    }
}
