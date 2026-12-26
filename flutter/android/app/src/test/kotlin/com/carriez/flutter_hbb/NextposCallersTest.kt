package com.carriez.flutter_hbb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextposCallersTest {
    private val pos = "a".repeat(64)
    private val kds = "b".repeat(64)
    private val other = "c".repeat(64)
    private val list = NextposCallers.parse(
        """
        # comment
        ca.nextpos.pos=$pos
        ca.nextpos.kds = ${kds.uppercase().chunked(2).joinToString(":")}  # colons and capitals are fine
        bad line
        ca.nextpos.kiosk=tooshort
        """.trimIndent()
    )

    @Test
    fun parsesGoodLinesAndDropsBadOnes() {
        assertEquals(setOf("ca.nextpos.pos", "ca.nextpos.kds"), list.keys)
        assertEquals(setOf(kds), list["ca.nextpos.kds"])
        assertTrue(NextposCallers.parse("").isEmpty())
    }

    @Test
    fun anEmptyListRefusesEveryone() {
        assertFalse(NextposCallers.isAllowed(emptyMap(), "ca.nextpos.pos", listOf(pos)))
    }

    @Test
    fun onlyListedAppsWithTheirOwnCertificate() {
        assertTrue(NextposCallers.isAllowed(list, "ca.nextpos.pos", listOf(pos)))
        assertTrue(NextposCallers.isAllowed(list, "ca.nextpos.kds", listOf(kds.uppercase())))
        // Another certificate, another app's certificate, an extra signer, none, or no package.
        assertFalse(NextposCallers.isAllowed(list, "ca.nextpos.pos", listOf(other)))
        assertFalse(NextposCallers.isAllowed(list, "ca.nextpos.pos", listOf(kds)))
        assertFalse(NextposCallers.isAllowed(list, "ca.nextpos.pos", listOf(pos, other)))
        assertFalse(NextposCallers.isAllowed(list, "ca.nextpos.pos", emptyList()))
        assertFalse(NextposCallers.isAllowed(list, "com.example.app", listOf(pos)))
        assertFalse(NextposCallers.isAllowed(list, null, listOf(pos)))
    }

    @Test
    fun nextposIsInChargeWhenInstalledOtherwiseTheOneScreenApp() {
        assertEquals("ca.nextpos.pos", NextposCallers.inCharge(setOf("ca.nextpos.kds", "ca.nextpos.pos")))
        assertEquals("ca.nextpos.kds", NextposCallers.inCharge(setOf("ca.nextpos.kds")))
        assertNull(NextposCallers.inCharge(setOf("ca.nextpos.kds", "ca.nextpos.kiosk")))
        assertNull(NextposCallers.inCharge(emptySet()))
    }

    @Test
    fun onlyTheAppInChargeMayTurnSupportOn() {
        // Both NextPOS and the kitchen screen installed with their own certificates: NextPOS only.
        val both = mapOf("ca.nextpos.pos" to listOf(pos), "ca.nextpos.kds" to listOf(kds))
        val certs = { p: String -> both[p] ?: emptyList() }
        assertTrue(NextposCallers.mayTurnOn(list, "ca.nextpos.pos", certs))
        assertFalse(NextposCallers.mayTurnOn(list, "ca.nextpos.kds", certs))
        // The kitchen screen alone on the device: it's in charge.
        assertTrue(NextposCallers.mayTurnOn(list, "ca.nextpos.kds") { p -> if (p == "ca.nextpos.kds") listOf(kds) else emptyList() })
        // NextPOS installed but signed by someone else doesn't count, and doesn't get in.
        val fake = { p: String -> if (p == "ca.nextpos.pos") listOf(other) else if (p == "ca.nextpos.kds") listOf(kds) else emptyList() }
        assertFalse(NextposCallers.mayTurnOn(list, "ca.nextpos.pos", fake))
        assertTrue(NextposCallers.mayTurnOn(list, "ca.nextpos.kds", fake))
        // Nobody known, or an empty list.
        assertFalse(NextposCallers.mayTurnOn(list, null, certs))
        assertFalse(NextposCallers.mayTurnOn(emptyMap(), "ca.nextpos.pos", certs))
    }

    @Test
    fun theSharedReleaseCertificateAloneLetsNoOtherAppIn() {
        // The support app is signed with NextPOS's own release certificate (owner, 2026-12-25). Any other app with that
        // certificate, the support app itself included, is still refused: the list pairs the certificate with
        // NextPOS's package name, and only NextPOS's package with it gets in.
        val sameSigner = { _: String -> listOf(pos) }
        for (app in listOf("ca.nextpos.support", "ca.nextpos.support.bench", "com.example.trial", "ca.nextpos.pos.extra")) {
            assertFalse(app, NextposCallers.isAllowed(list, app, listOf(pos)))
            assertFalse(app, NextposCallers.mayTurnOn(list, app, sameSigner))
        }
        assertTrue(NextposCallers.mayTurnOn(list, "ca.nextpos.pos", sameSigner))
    }

    // ---- The private service's decision for each call (NXTPOSV2RS-73) ----
    private val inChargeCalls = listOf(SupportControlService.MSG_SET_IDS, SupportControlService.MSG_HELPER_KEY, SupportControlService.MSG_SWITCH_ON, SupportControlService.MSG_SWITCH_OFF)
    private val everyCall = listOf(SupportControlService.MSG_STATUS) + inChargeCalls + listOf(0, 6, 99, -1)
    private val R = NextposCallers.Verdict.REFUSED

    /** Certificates as the device would report them: each listed app with its own, plus whatever `extra` says. */
    private fun device(vararg installed: String, extra: Map<String, List<String>> = emptyMap()): (String) -> List<String> = { p ->
        extra[p] ?: when {
            p !in installed -> emptyList()
            p == "ca.nextpos.pos" -> listOf(pos)
            p == "ca.nextpos.kds" -> listOf(kds)
            else -> listOf(other)
        }
    }

    @Test
    fun strangersAreRefusedOnEveryCallBeforeAnyCertificateIsRead() {
        val read = mutableListOf<String>()
        val spy: (String) -> List<String> = { read += it; listOf(pos) }
        for (call in everyCall) {
            assertEquals(R, NextposCallers.decide(list, null, call, spy))
            assertEquals(R, NextposCallers.decide(list, "com.example.app", call, spy))
            assertEquals(R, NextposCallers.decide(list, "ca.nextpos.support", call, spy))
            assertEquals(R, NextposCallers.decide(emptyMap(), "ca.nextpos.pos", call, spy))
        }
        assertTrue("no certificate read for an unlisted caller: $read", read.isEmpty())
    }

    @Test
    fun aListedAppWithTheWrongCertificateIsRefusedOnEveryCall() {
        for (certs in listOf(listOf(other), listOf(kds), listOf(pos, other), emptyList())) {
            val dev = device("ca.nextpos.pos", extra = mapOf("ca.nextpos.pos" to certs))
            for (call in everyCall) assertEquals("$certs $call", R, NextposCallers.decide(list, "ca.nextpos.pos", call, dev))
        }
    }

    @Test
    fun aListedAppNotInChargeMayOnlyAskForStatus() {
        val dev = device("ca.nextpos.pos", "ca.nextpos.kds")   // NextPOS is installed, so it is in charge
        assertEquals(NextposCallers.Verdict.STATUS, NextposCallers.decide(list, "ca.nextpos.kds", SupportControlService.MSG_STATUS, dev))
        for (call in inChargeCalls) assertEquals("$call", R, NextposCallers.decide(list, "ca.nextpos.kds", call, dev))
    }

    @Test
    fun theAppInChargeMayMakeEveryCallAndAnythingElseIsUnknown() {
        for ((app, dev) in listOf("ca.nextpos.pos" to device("ca.nextpos.pos", "ca.nextpos.kds"), "ca.nextpos.kds" to device("ca.nextpos.kds"))) {
            assertEquals(NextposCallers.Verdict.STATUS, NextposCallers.decide(list, app, SupportControlService.MSG_STATUS, dev))
            for (call in inChargeCalls) assertEquals("$app $call", NextposCallers.Verdict.IN_CHARGE_CALL, NextposCallers.decide(list, app, call, dev))
            for (call in listOf(0, 6, 99, -1)) assertEquals("$app $call", NextposCallers.Verdict.UNKNOWN_CALL, NextposCallers.decide(list, app, call, dev))
        }
    }

    @Test
    fun noAppIsInChargeWhenNextposIsMissingAndTwoScreenAppsAreThere() {
        val two = NextposCallers.parse("ca.nextpos.kds=$kds\nca.nextpos.kiosk=$other")
        val dev = device("ca.nextpos.kds", "ca.nextpos.kiosk")
        for (app in two.keys) {
            assertEquals(NextposCallers.Verdict.STATUS, NextposCallers.decide(two, app, SupportControlService.MSG_STATUS, dev))
            for (call in inChargeCalls) assertEquals("$app $call", R, NextposCallers.decide(two, app, call, dev))
        }
    }
}
