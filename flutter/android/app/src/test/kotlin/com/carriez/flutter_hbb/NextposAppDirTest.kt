package com.carriez.flutter_hbb

import org.junit.Assert.assertEquals
import org.junit.Test

/** The service finds RustDesk's folder even when the app's own screen has never been opened (NXTPOSV2RS-82). */
class NextposAppDirTest {
    private val flutter = "/data/user/0/ca.nextpos.support/app_flutter"

    @Test
    fun neverToldUsesFlutterOwnFolder() {
        assertEquals(flutter, NextposAppDir.resolve(null) { flutter })
        assertEquals(flutter, NextposAppDir.resolve("") { flutter })
    }

    @Test
    fun toldKeepsWhatTheScreenSent() {
        var asked = false
        assertEquals("/somewhere/else", NextposAppDir.resolve("/somewhere/else") { asked = true; flutter })
        assertEquals(false, asked)
    }
}
