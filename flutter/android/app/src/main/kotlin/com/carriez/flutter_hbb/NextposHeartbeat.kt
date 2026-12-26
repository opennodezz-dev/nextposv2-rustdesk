package com.carriez.flutter_hbb

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import ffi.FFI
import org.json.JSONObject
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/**
 * NextPOS: the support app's own heartbeat to the portal, contract section 8 (NXTPOSV2-358).
 *
 * The same call as the Windows helper: POST /v1/heartbeat, signed by this tablet's own P-256 key,
 * with the Store ID and Station ID the app in charge gave, the RustDesk ID, the current secret
 * and when it was made. The key is made in Android's key store (in StrongBox where the tablet has
 * it) and can't be read out. Sent every 5 minutes while support runs and at once after a new
 * secret; an hour's wait after "off" or 429. Nothing listens; only outward HTTPS.
 */
object NextposHeartbeat {
    private const val TAG = "NextposHeartbeat"
    private const val KEY_ALIAS = "nextpos-heartbeat"
    private const val PREFS = "nextpos"
    const val PREF_STORE_ID = "store_id"
    const val PREF_STATION_ID = "station_id"

    private var executor: ScheduledExecutorService? = null
    // On the clock since boot, so setting the tablet's clock can't pause or hurry the heartbeat.
    @Volatile private var lastTried: String? = null
    @Volatile private var nextSendAt = 0L
    @Volatile private var holding = false
    private var refusalsLogged = 0

    // ---- The key ----

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun makeKey(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec.build())
            generateKeyPair()
        }
    }

    /** Makes the key the first time; the same key afterwards. Clearing the app's data makes a new one. */
    @Synchronized
    fun ensureKey() {
        if (keyStore().containsAlias(KEY_ALIAS)) return
        try {
            makeKey(strongBox = true)
        } catch (e: Exception) {
            // No StrongBox on this tablet: the key store's other secure hardware instead.
            makeKey(strongBox = false)
        }
        Log.i(TAG, "made the heartbeat key")
    }

    /** `helper_key`: 04, X, Y as 130 lowercase hex. */
    fun helperKeyHex(): String {
        ensureKey()
        val pub = keyStore().getCertificate(KEY_ALIAS).publicKey as ECPublicKey
        return HeartbeatFormat.publicKeyHex(pub.w.affineX, pub.w.affineY)
    }

    // ---- The Store ID and Station ID, from the app in charge ----

    /** Only new IDs send at once; the same IDs again (NextPOS sends them at every start) change nothing. */
    fun setIds(ctx: Context, storeId: String, stationId: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(PREF_STORE_ID, null) == storeId && prefs.getString(PREF_STATION_ID, null) == stationId) return
        prefs.edit().putString(PREF_STORE_ID, storeId).putString(PREF_STATION_ID, stationId).commit()
        holding = false
        nextSendAt = 0
    }

    // ---- Sending ----

    fun start(ctx: Context) {
        if (executor != null) return
        val app = ctx.applicationContext
        executor = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ tick(app) }, 15, 15, TimeUnit.SECONDS)
        }
    }

    fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    private fun tick(ctx: Context) {
        try {
            // Only while support is on (contract section 8).
            if (NextposSwitch.isOff(ctx)) return
            // A bench build with no test portal set sends nothing.
            if (BuildConfig.NEXTPOS_PORTAL.isEmpty()) return
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val storeId = prefs.getString(PREF_STORE_ID, null) ?: return
            val stationId = prefs.getString(PREF_STATION_ID, null) ?: return
            val f = JSONObject(FFI.nextposHeartbeatFields())
            if (!f.optBoolean("ready", false)) return
            val made = f.getString("secret_made")
            val now = SystemClock.elapsedRealtime()
            if (!HeartbeatFormat.shouldSend(made, lastTried, now, nextSendAt, holding)) return
            // Marked tried before sending: a failure waits for the next 5-minute cycle, not 15 s.
            lastTried = made
            nextSendAt = now + 5 * 60_000L
            holding = false
            val wait = send(storeId, stationId, f.getString("id"), f.getString("secret"), made)
            nextSendAt = now + wait * 60_000L
            holding = wait >= 60
        } catch (e: Throwable) {
            // Anything at all, so the schedule never stops; the next cycle tries again.
            if (refusalsLogged++ < 20) Log.w(TAG, "heartbeat not sent: ${e.javaClass.simpleName}")
        }
    }

    /** Sends one heartbeat; returns the minutes to wait. Never logs the secret or the body. */
    private fun send(storeId: String, stationId: String, id: String, secret: String, made: String): Int {
        ensureKey()
        val body = HeartbeatFormat.body(stationId, id, secret, made).toByteArray(Charsets.UTF_8)
        val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val nonce = HeartbeatFormat.hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
        val lines = HeartbeatFormat.signedLines(
            storeId, time, nonce, HeartbeatFormat.hex(MessageDigest.getInstance("SHA-256").digest(body))
        )
        val key = keyStore().getKey(KEY_ALIAS, null) as PrivateKey
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(lines.toByteArray(Charsets.US_ASCII))
            sign()
        }
        val conn = URL(BuildConfig.NEXTPOS_PORTAL + HeartbeatFormat.PATH).openConnection() as HttpsURLConnection
        try {
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-NextPOS-Store", storeId)
            conn.setRequestProperty("X-NextPOS-Time", time)
            conn.setRequestProperty("X-NextPOS-Nonce", nonce)
            conn.setRequestProperty("X-NextPOS-Signature", HeartbeatFormat.derToRawHex(der))
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            // At most 512 bytes of the answer are read, whatever the portal sends.
            val text = (if (status < 400) conn.inputStream else conn.errorStream)?.use { input ->
                val buf = ByteArray(512)
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                String(buf, 0, n, Charsets.UTF_8)
            } ?: ""
            Log.i(TAG, "heartbeat answer $status")
            return HeartbeatFormat.nextWaitMinutes(status, text)
        } finally {
            conn.disconnect()
        }
    }
}
