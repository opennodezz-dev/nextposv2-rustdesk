package com.carriez.flutter_hbb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

class HeartbeatFormatTest {
    @Test
    fun bodyHasExactlyTheContractFieldsInOrder() {
        assertEquals(
            """{"station_id":"st-1","id":"123456789","secret":"abc","secret_made":"2026-12-24T22:00:00Z"}""",
            HeartbeatFormat.body("st-1", "123456789", "abc", "2026-12-24T22:00:00Z")
        )
        assertTrue(HeartbeatFormat.body("s", "i", "x", "t", "k=").endsWith(""","rustdesk_key":"k="}"""))
        assertEquals("\"a\\\"b\\\\c\\u000a\"", HeartbeatFormat.quote("a\"b\\c\n"))
    }

    @Test
    fun signedLinesAreSectionSixWithHb1() {
        assertEquals(
            "NEXTPOS-HB1\nPOST\n/v1/heartbeat\nstore\n2026-12-24T22:00:00Z\nnonce\nsha",
            HeartbeatFormat.signedLines("store", "2026-12-24T22:00:00Z", "nonce", "sha")
        )
    }

    @Test
    fun derSignatureBecomesRawRsThatVerifies() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val data = "NEXTPOS-HB1\nPOST\n/v1/heartbeat".toByteArray()
        repeat(50) {
            val der = Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(data); sign() }
            val raw = HeartbeatFormat.derToRawHex(der)
            assertEquals(128, raw.length)
            assertTrue(raw.all { it in '0'..'9' || it in 'a'..'f' })
            val ok = Signature.getInstance("SHA256withECDSAinP1363Format").run {
                initVerify(kp.public); update(data); verify(BigInteger(raw, 16).toByteArray().let { b ->
                    // back to exactly 64 bytes
                    val out = ByteArray(64); val src = if (b.size > 64) b.copyOfRange(b.size - 64, b.size) else b
                    System.arraycopy(src, 0, out, 64 - src.size, src.size); out
                })
            }
            assertTrue(ok)
        }
    }

    @Test
    fun publicKeyIsUncompressedPointAs130Hex() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val pub = kp.public as ECPublicKey
        val hex = HeartbeatFormat.publicKeyHex(pub.w.affineX, pub.w.affineY)
        assertEquals(130, hex.length)
        assertTrue(hex.startsWith("04"))
        assertEquals("04" + "0".repeat(63) + "1" + "0".repeat(63) + "2", HeartbeatFormat.publicKeyHex(BigInteger.ONE, BigInteger.TWO))
    }

    @Test
    fun waitsAnHourOnOffOr429OtherwiseFiveMinutes() {
        assertEquals(60, HeartbeatFormat.nextWaitMinutes(200, """{"result": "off"}"""))
        assertEquals(60, HeartbeatFormat.nextWaitMinutes(429, ""))
        assertEquals(5, HeartbeatFormat.nextWaitMinutes(200, """{"result":"recorded"}"""))
        assertEquals(5, HeartbeatFormat.nextWaitMinutes(401, "refused"))
        assertEquals(5, HeartbeatFormat.nextWaitMinutes(0, ""))
    }

    @Test
    fun sendsOnTheCycleAtOnceForANewSecretButKeepsTheHour() {
        // The wait is over.
        assertTrue(HeartbeatFormat.shouldSend("a", "a", 1000, 1000, holding = false))
        // Same secret, waiting: no.
        assertFalse(HeartbeatFormat.shouldSend("a", "a", 999, 1000, holding = false))
        // A new secret: at once.
        assertTrue(HeartbeatFormat.shouldSend("b", "a", 999, 1000, holding = false))
        // Never tried yet: at once.
        assertTrue(HeartbeatFormat.shouldSend("a", null, 0, 0, holding = false))
        // After "off" or 429, even a new secret waits the hour.
        assertFalse(HeartbeatFormat.shouldSend("b", "a", 999, 1000, holding = true))
    }

    @Test
    fun idsAreOnlyTheSafeCharacters() {
        assertTrue(HeartbeatFormat.validId("store-12_a.b:c"))
        assertFalse(HeartbeatFormat.validId(""))
        assertFalse(HeartbeatFormat.validId(null))
        assertFalse(HeartbeatFormat.validId("a\nb"))
        assertFalse(HeartbeatFormat.validId("caf\u00e9"))
        assertFalse(HeartbeatFormat.validId("x".repeat(129)))
    }
}
