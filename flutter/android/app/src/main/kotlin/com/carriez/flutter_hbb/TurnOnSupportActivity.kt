package com.carriez.flutter_hbb

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * NextPOS: "Turn on remote support" (owner, 2026-12-24; NXTPOSV2-358).
 *
 * After a restart, screen sharing needs one tap from staff. NextPOS's button opens this with
 * an explicit intent (action [ACTION_TURN_ON]); it checks the app that opened it is a listed
 * NextPOS app signed with its listed certificate, then shows Android's screen-sharing prompt.
 * Staff tap Allow and support is ready. Only the app in charge may open it; anything else
 * is refused and nothing happens. It has no screen of its own. It answers once staff have
 * chosen: done (RESULT_OK), staff said no, refused, or switched off (contract section 8).
 */
class TurnOnSupportActivity : Activity() {
    companion object {
        private const val TAG = "NextposTurnOn"
        const val ACTION_TURN_ON = "ca.nextpos.support.action.TURN_ON"
        const val RESULT_REFUSED = 2
        /** The store has support switched off; only the app in charge's switch-on call changes that. */
        const val RESULT_SWITCHED_OFF = 3
        /** Staff tapped Cancel (or went back) on Android's screen-sharing prompt. */
        const val RESULT_STAFF_SAID_NO = 4
        private const val ASKING = "nextpos-asking"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreated while the prompt is open (a turn of the screen): the answer still comes
        // to onActivityResult, so ask nothing again.
        if (savedInstanceState?.getBoolean(ASKING) == true) { asking = true; return }
        // Who opened it, as the system tells it: the opener's uid when it shares its identity
        // (Android 14+, ActivityOptions.setShareIdentityEnabled(true)), otherwise the calling
        // package when opened with startActivityForResult. Neither can be set by the opener.
        val uid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) launchedFromUid else -1
        val opener = NextposCallers.packageOf(packageManager, uid) ?: callingPackage
        // Only the app in charge switches support on (contract section 8, v0.117).
        val allowed = NextposCallers.mayTurnOn(NextposCallers.builtIn, opener) { NextposCallers.certsOf(packageManager, it) }
        // The whole choice is TurnOnSteps.first, under unit test (NXTPOSV2RS-75). The switch and
        // screen sharing are read only for an allowed opener.
        val step = TurnOnSteps.first(intent?.action == ACTION_TURN_ON && allowed,
            { NextposSwitch.isOff(this) }, { MainService.isReady })
        if (step != null) {
            when (step) {
                RESULT_REFUSED -> Log.w(TAG, "refused: opened by ${opener ?: "an unknown app"}")
                RESULT_SWITCHED_OFF -> Log.w(TAG, "not turned on: the store has support switched off")
                else -> Log.i(TAG, "turn on, asked by $opener: screen sharing is already on")
            }
            setResult(step)
            finish()
            return
        }
        Log.i(TAG, "turn on, asked by $opener")
        // Ask here rather than through PermissionRequestTransparentActivity, so the answer
        // comes back to us and on to NextPOS.
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val ask = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        asking = true
        startActivityForResult(ask, REQ_REQUEST_MEDIA_PROJECTION)
    }

    private var asking = false

    /**
     * NXTPOSV2RS-87: starts the support service now, while Android still lets this app start one: it has just opened a
     * screen. This screen is transparent, so once Android's prompt has been up for about 10 seconds Android counts the
     * app as in the background and refuses (measured on the T60 Pro, Android 16). Started with no action, the service
     * only comes to the foreground, as at boot, and starts the support server, as switching support on does (support
     * is on here: TurnOnSteps.first checked it). Screen sharing waits for staff's answer. A refusal here is only
     * logged: the start after Allow is still tried, as before.
     */
    private fun startServiceEarly() {
        if (MainService.running != null) return
        try {
            val idle = Intent(this, MainService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(idle) else startService(idle)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Android didn't let the support service start before asking: $e")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKING, asking)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_REQUEST_MEDIA_PROJECTION) return
        asking = false
        if (TurnOnSteps.answer(resultCode, data != null) == RESULT_OK) {
            Log.i(TAG, "staff allowed screen sharing")
            // Started from onResume, which comes next: only then is this screen surely in the foreground. From here,
            // Android at times refused to start the service and the app crashed (NXTPOSV2RS-83, seen on the T60 Pro).
            staffPermission = data
            return
        }
        Log.i(TAG, "staff said no to screen sharing")   // TurnOnSteps.answer said RESULT_STAFF_SAID_NO
        setResult(RESULT_STAFF_SAID_NO)
        finish()
    }

    /** Staff's Allow, waiting for onResume to start screen sharing with it. */
    private var staffPermission: Intent? = null

    override fun onResume() {
        super.onResume()
        val data = staffPermission ?: return
        staffPermission = null
        val start = Intent(this, MainService::class.java).apply {
            action = ACT_INIT_MEDIA_PROJECTION_AND_SERVICE
            putExtra(EXT_MEDIA_PROJECTION_RES_INTENT, data)
        }
        val started = try {
            // Already running in the foreground (started before asking): hand it the permission with a plain start,
            // which Android allows an app with a service in the foreground. Otherwise start it as before.
            if (TurnOnSteps.startAsForeground(MainService.running != null) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(start)
            } else {
                startService(start)
            }
            true
        } catch (e: IllegalStateException) {   // Android 12+ ForegroundServiceStartNotAllowedException
            Log.w(TAG, "Android didn't let screen sharing start: $e")
            false
        }
        setResult(TurnOnSteps.afterStart(started))
        finish()
    }
}

/**
 * The turn-on screen's choices, kept apart from Android so they can be unit tested
 * (NXTPOSV2RS-75; contract section 8, v0.123: done, refused, switched off, staff said no).
 */
object TurnOnSteps {
    /**
     * The answer before Android's prompt, or null to show the prompt. A refused opener is
     * answered before the switch or screen sharing is even looked at.
     */
    fun first(allowedOpener: Boolean, switchedOff: () -> Boolean, ready: () -> Boolean): Int? = when {
        !allowedOpener -> TurnOnSupportActivity.RESULT_REFUSED
        switchedOff() -> TurnOnSupportActivity.RESULT_SWITCHED_OFF
        ready() -> Activity.RESULT_OK
        else -> null
    }

    /**
     * After staff allowed it: done once screen sharing started. If Android refused to start it, "no answer"
     * (RESULT_CANCELED, 0), which NextPOS treats as not done and checks status, never a crash (NXTPOSV2RS-83).
     */
    /**
     * How the permission reaches the service after Allow (NXTPOSV2RS-87): a service already running in the foreground
     * gets it with a plain start; only a service not running yet is started as a foreground service, which Android
     * refuses once the app counts as in the background.
     */
    fun startAsForeground(serviceRunning: Boolean): Boolean = !serviceRunning

    fun afterStart(started: Boolean): Int = if (started) Activity.RESULT_OK else Activity.RESULT_CANCELED

    /** Android's prompt answered: done only when staff allowed it and Android gave the permission. */
    fun answer(promptResult: Int, gotPermission: Boolean): Int =
        if (promptResult == Activity.RESULT_OK && gotPermission) Activity.RESULT_OK
        else TurnOnSupportActivity.RESULT_STAFF_SAID_NO
}
