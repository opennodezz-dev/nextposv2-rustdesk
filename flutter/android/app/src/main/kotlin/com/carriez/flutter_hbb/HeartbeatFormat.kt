package com.carriez.flutter_hbb

import java.math.BigInteger

/**
 * NextPOS: the heartbeat's exact form, contract section 8 (NXTPOSV2-358). Pure functions, so
 * they're unit-tested on the build machine. The Windows helper (client repo, helper.ps1) sends
 * the same thing.
 */
object HeartbeatFormat {
    const val PATH = "/v1/heartbeat"

    /** The body: exactly these four fields, in this order, and optionally rustdesk_key. */
    fun body(stationId: String, id: String, secret: String, secretMade: String, rustdeskKey: String? = null): String {
        val sb = StringBuilder("{")
        sb.append("\"station_id\":").append(quote(stationId))
        sb.append(",\"id\":").append(quote(id))
        sb.append(",\"secret\":").append(quote(secret))
        sb.append(",\"secret_made\":").append(quote(secretMade))
        if (rustdeskKey != null) sb.append(",\"rustdesk_key\":").append(quote(rustdeskKey))
        return sb.append("}").toString()
    }

    /** The seven signed lines: section 6's, with line 1 NEXTPOS-HB1. */
    fun signedLines(storeId: String, time: String, nonce: String, bodySha256Hex: String): String =
        listOf("NEXTPOS-HB1", "POST", PATH, storeId, time, nonce, bodySha256Hex).joinToString("\n")

    /** Java's ECDSA signature is DER; the contract wants raw r||s, 64 bytes, as 128 lowercase hex. */
    fun derToRawHex(der: ByteArray): String {
        require(der.size >= 8 && der[0] == 0x30.toByte()) { "not a DER signature" }
        var i = 2
        if (der[1].toInt() and 0x80 != 0) i += der[1].toInt() and 0x7f
        fun readInt(): BigInteger {
            require(der[i] == 0x02.toByte()) { "not a DER integer" }
            val len = der[i + 1].toInt() and 0xff
            val v = BigInteger(1, der.copyOfRange(i + 2, i + 2 + len))
            i += 2 + len
            return v
        }
        val r = readInt()
        val s = readInt()
        return fixed32Hex(r) + fixed32Hex(s)
    }

    /** The public key as the contract writes it: 04, then X and Y (32 bytes each), 130 lowercase hex. */
    fun publicKeyHex(x: BigInteger, y: BigInteger): String = "04" + fixed32Hex(x) + fixed32Hex(y)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun fixed32Hex(v: BigInteger): String {
        val h = v.toString(16)
        require(h.length <= 64) { "value longer than 32 bytes" }
        return h.padStart(64, '0')
    }

    /** JSON string with the escapes JSON needs. */
    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c < ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append("\"").toString()
    }

    /** What to do after an answer: wait an hour on "off" or 429, otherwise the next 5-minute cycle. */
    fun nextWaitMinutes(status: Int, body: String): Int =
        if (status == 429 || (status == 200 && body.replace(" ", "").contains("\"result\":\"off\""))) 60 else 5

    /**
     * Send now? When the wait is over; or at once for a new secret, unless the portal said "off"
     * or 429 (then the hour is kept). [lastTried] is the last secret_made tried, sent or not.
     */
    fun shouldSend(made: String, lastTried: String?, now: Long, nextAt: Long, holding: Boolean): Boolean =
        now >= nextAt || (made != lastTried && !holding)

    /** Store and Station IDs as sent in a header and signed: letters, digits and . _ : - only. */
    fun validId(v: String?): Boolean = v != null && Regex("[A-Za-z0-9._:-]{1,128}").matches(v)
}
