package com.carriez.flutter_hbb

import android.content.Context
import android.os.Handler
import android.os.Looper
import ffi.FFI

/**
 * NextPOS: the store owner's switch for remote support, given only by the app in charge
 * (contract section 8, v0.117; NXTPOSV2-358).
 *
 * Kept here, where it can be read before the support server starts, and in the server's own
 * settings, where RustDesk's own start checks it. While it's off: no sessions, no screen-sharing
 * question, no heartbeat, and nothing on the tablet can start support again but the app in charge.
 */
object NextposSwitch {
    private const val PREFS = "nextpos"
    private const val PREF_OFF = "switched_off"

    fun isOff(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_OFF, false)

    /** From the app in charge. Off ends every session at once and stops screen sharing. */
    fun set(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_OFF, !on).commit()
        // False when the server hasn't started yet (it doesn't while off): switching on starts it,
        // and it follows the stored switch when it does.
        val applied = FFI.nextposSwitch(on)
        Handler(Looper.getMainLooper()).post {
            if (!on) MainService.running?.destroy()
            else if (!applied) MainService.running?.startSupportServer()
        }
    }

    /**
     * Called once the support server has started: the server follows the stored switch, both
     * ways, in case it was changed while the server wasn't running.
     */
    fun applyAtStart(ctx: Context) {
        FFI.nextposSwitch(!isOff(ctx))
    }
}
