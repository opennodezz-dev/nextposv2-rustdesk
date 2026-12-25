package com.carriez.flutter_hbb

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.HandlerThread
import android.os.Message
import android.os.Messenger
import android.util.Log
import ffi.FFI
import org.json.JSONObject

/**
 * NextPOS: the support app's private service, for the NextPOS apps only (NXTPOSV2-358).
 *
 * Bound with a Messenger. Every call is checked: the caller's package (from the system, not
 * from the caller) must be in the built-in list and signed with a listed certificate. Nothing
 * here ever returns the access secret.
 *
 * Calls: [MSG_STATUS] (any listed app) answers with the RustDesk ID, whether screen sharing is
 * ready, how many sessions are signed in and since when, whether the store has support switched
 * off, and whether the app in charge is the caller. The app in charge alone may set the IDs, read
 * the heartbeat's key, and switch support on or off.
 */
class SupportControlService : Service() {
    companion object {
        private const val TAG = "NextposControl"
        const val MSG_STATUS = 1
        /** In charge only. data: store_id, station_id. */
        const val MSG_SET_IDS = 2
        /** In charge only. Answers helper_key (130 hex), for the app to report as section 8 says. */
        const val MSG_HELPER_KEY = 3
        /** In charge only. The store switched support on; the screen-sharing tap follows (turn-on screen). */
        const val MSG_SWITCH_ON = 4
        /** In charge only. The store switched support off: every session ends now, and nothing starts it again. */
        const val MSG_SWITCH_OFF = 5

        const val RESULT_OK = 0
        const val RESULT_REFUSED = 1
        const val RESULT_UNKNOWN_CALL = 2
        const val RESULT_BAD_REQUEST = 3
        /** The tablet couldn't do it (its key store failed); ask again later. */
        const val RESULT_FAILED = 4

        private val ALLOWED get() = NextposCallers.builtIn
    }

    private lateinit var messenger: Messenger
    private var refusalsLogged = 0

    override fun onCreate() {
        super.onCreate()
        // Calls are answered on their own thread, so a flood of them can't stall the app.
        val thread = HandlerThread("NextposControl").apply { start() }
        messenger = Messenger(Handler(thread.looper) { msg ->
            handle(msg)
            true
        })
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    /** The caller's package, from the uid the system stamped on the message. Shared uids are refused. */
    private fun callerPackage(msg: Message): String? {
        val uid = msg.sendingUid
        if (uid < 0) return null
        return packageManager.getPackagesForUid(uid)?.singleOrNull()
    }

    private fun certsOf(pkg: String): List<String> = NextposCallers.certsOf(packageManager, pkg)

    private fun handle(msg: Message) {
        val pkg = callerPackage(msg)
        val reply = Message.obtain(null, msg.what)
        // The whole decision is NextposCallers.decide, under unit test (NXTPOSV2RS-73).
        when (NextposCallers.decide(ALLOWED, pkg, msg.what, ::certsOf)) {
            NextposCallers.Verdict.REFUSED -> {
                if (refusalsLogged++ < 20) Log.w(TAG, "refused call ${msg.what} from ${pkg ?: "an unknown caller"}")
                reply.arg1 = RESULT_REFUSED
            }
            NextposCallers.Verdict.UNKNOWN_CALL -> reply.arg1 = RESULT_UNKNOWN_CALL
            NextposCallers.Verdict.STATUS -> {
                reply.arg1 = RESULT_OK
                reply.data = status(pkg!!)
            }
            NextposCallers.Verdict.IN_CHARGE_CALL -> {
                if (msg.what == MSG_SWITCH_ON || msg.what == MSG_SWITCH_OFF) {
                    NextposSwitch.set(applicationContext, msg.what == MSG_SWITCH_ON)
                    Log.i(TAG, "support switched ${if (msg.what == MSG_SWITCH_ON) "on" else "off"} by $pkg")
                    reply.arg1 = RESULT_OK
                } else if (msg.what == MSG_SET_IDS) {
                    val storeId = msg.data?.getString("store_id")
                    val stationId = msg.data?.getString("station_id")
                    if (!HeartbeatFormat.validId(storeId) || !HeartbeatFormat.validId(stationId)) {
                        reply.arg1 = RESULT_BAD_REQUEST
                    } else {
                        NextposHeartbeat.setIds(applicationContext, storeId!!, stationId!!)
                        reply.arg1 = RESULT_OK
                    }
                } else {
                    // A failing key store must not take the support app down with it.
                    val key = try {
                        NextposHeartbeat.helperKeyHex()
                    } catch (e: Throwable) {
                        Log.w(TAG, "helper key not available: ${e.javaClass.simpleName}")
                        null
                    }
                    reply.arg1 = if (key == null) RESULT_FAILED else RESULT_OK
                    if (key != null) reply.data = Bundle().apply { putString("helper_key", key) }
                }
            }
        }
        try {
            msg.replyTo?.send(reply)
        } catch (e: Exception) {
            Log.w(TAG, "couldn't answer ${pkg ?: "the caller"}: $e")
        }
    }

    private fun status(caller: String): Bundle {
        val native = try {
            JSONObject(FFI.nextposStatus())
        } catch (e: Exception) {
            JSONObject()
        }
        return Bundle().apply {
            putBoolean("started", native.optBoolean("started", false))
            putString("rustdesk_id", native.optString("rustdesk_id", ""))
            putInt("sessions", native.optInt("sessions", 0))
            putBoolean("secret_set", native.optBoolean("secret_set", false))
            putBoolean("screen_ready", MainService.isReady)
            putBoolean("in_charge", NextposCallers.mayTurnOn(ALLOWED, caller, ::certsOf))
            putBoolean("switched_off", NextposSwitch.isOff(applicationContext))
            // When the sessions now running began, as secret_made is written; empty when none.
            putString("session_since", native.optString("session_since", ""))
        }
    }
}
