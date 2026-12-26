// ffi.kt

package ffi

import android.content.Context
import java.nio.ByteBuffer

import com.carriez.flutter_hbb.RdClipboardManager

object FFI {
    init {
        System.loadLibrary("rustdesk")
    }

    external fun init(ctx: Context)
    external fun onAppStart(ctx: Context)
    external fun setClipboardManager(clipboardManager: RdClipboardManager)
    external fun startServer(app_dir: String, home_dir: String, custom_client_config: String)
    external fun startService()
    external fun onVideoFrameUpdate(buf: ByteBuffer)
    external fun onAudioFrameUpdate(buf: ByteBuffer)
    external fun translateLocale(localeName: String, input: String): String
    external fun refreshScreen()
    external fun closeAllSessions()
    external fun setFrameRawEnable(name: String, value: Boolean)
    external fun setCodecInfo(info: String)
    external fun getLocalOption(key: String): String
    external fun getBuildinOption(key: String): String
    external fun onClipboardUpdate(clips: ByteBuffer)
    external fun isServiceClipboardEnabled(): Boolean
    /** NextPOS: the RustDesk ID, signed-in sessions and whether a secret is set, as JSON. Never the secret. */
    external fun nextposStatus(): String
    /** NextPOS: the heartbeat's fields (RustDesk ID, secret, secret_made), for our own heartbeat only. */
    external fun nextposHeartbeatFields(): String
    /** NextPOS: the store's switch from the app in charge. False if the server hasn't started yet. */
    external fun nextposSwitch(on: Boolean): Boolean
}
