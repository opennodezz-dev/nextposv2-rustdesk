package com.carriez.flutter_hbb

import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * NextPOS: who may call the support app's private service (NXTPOSV2-358).
 *
 * The list is built in from `nextpos/android-callers.txt`: each NextPOS app's package name and
 * the SHA-256 of its release signing certificate. A caller must be listed, and every certificate
 * it's signed with must be one listed for it. Anything else is refused.
 */
object NextposCallers {
    const val NEXTPOS_PACKAGE = "ca.nextpos.pos"

    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** The list built into this app. */
    val builtIn: Map<String, Set<String>> by lazy { parse(BuildConfig.NEXTPOS_CALLERS) }

    /** SHA-256 of each certificate `pkg` is signed with now; empty when it can't be read. */
    fun certsOf(pm: PackageManager, pkg: String): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return emptyList()
        return try {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            val signers = info.signingInfo?.apkContentsSigners ?: return emptyList()
            signers.map { s ->
                MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }
        } catch (e: PackageManager.NameNotFoundException) {
            emptyList()
        }
    }

    /** The package of `uid`, as the system knows it; null for unknown or shared uids. */
    fun packageOf(pm: PackageManager, uid: Int): String? =
        if (uid < 0) null else pm.getPackagesForUid(uid)?.singleOrNull()

    /** True when the app running as `uid` is listed and signed with its listed certificate. */
    fun isAllowedUid(pm: PackageManager, uid: Int): Boolean {
        val pkg = packageOf(pm, uid) ?: return false
        return isAllowed(builtIn, pkg, certsOf(pm, pkg))
    }

    /** Reads "package=sha256" lines; `#` starts a comment; anything malformed is dropped. */
    fun parse(text: String): Map<String, Set<String>> {
        val out = mutableMapOf<String, MutableSet<String>>()
        for (raw in text.split('\n', ';')) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split('=')
            if (parts.size != 2) continue
            val pkg = parts[0].trim()
            val cert = parts[1].trim().lowercase().replace(":", "")
            if (pkg.isEmpty() || !HEX64.matches(cert)) continue
            out.getOrPut(pkg) { mutableSetOf() }.add(cert)
        }
        return out
    }

    /** True when `pkg` is listed and it's signed only with certificates listed for it. */
    fun isAllowed(allowed: Map<String, Set<String>>, pkg: String?, certs: List<String>): Boolean {
        if (pkg == null) return false
        val listed = allowed[pkg] ?: return false
        return certs.isNotEmpty() && certs.all { it.lowercase() in listed }
    }

    /**
     * May this opener turn support on? It must be listed with its own certificates, and be the
     * app in charge among the listed apps whose certificates check out on this device.
     */
    fun mayTurnOn(allowed: Map<String, Set<String>>, opener: String?, certsOf: (String) -> List<String>): Boolean {
        if (opener == null || !isAllowed(allowed, opener, certsOf(opener))) return false
        val verified = allowed.keys.filter { isAllowed(allowed, it, certsOf(it)) }.toSet()
        return inCharge(verified) == opener
    }

    /**
     * The app in charge, from the listed apps installed with the right certificate: NextPOS if
     * it's there, otherwise the one screen app. None when two screen apps are there.
     */
    fun inCharge(verifiedInstalled: Set<String>): String? {
        if (NEXTPOS_PACKAGE in verifiedInstalled) return NEXTPOS_PACKAGE
        return verifiedInstalled.singleOrNull()
    }

    /** What the private service does with one call (NXTPOSV2RS-73). */
    enum class Verdict { REFUSED, STATUS, IN_CHARGE_CALL, UNKNOWN_CALL }

    /**
     * The private service's whole decision for one call from `pkg` (null: the system named no
     * single package). Unlisted apps are refused before any certificate is read. A listed app
     * with its own certificates may ask for status; only the app in charge may set the IDs,
     * read the helper key, or switch support on or off. Any other call is unknown.
     */
    fun decide(allowed: Map<String, Set<String>>, pkg: String?, call: Int, certsOf: (String) -> List<String>): Verdict {
        if (pkg == null || pkg !in allowed) return Verdict.REFUSED
        if (!isAllowed(allowed, pkg, certsOf(pkg))) return Verdict.REFUSED
        return when (call) {
            SupportControlService.MSG_STATUS -> Verdict.STATUS
            SupportControlService.MSG_SET_IDS, SupportControlService.MSG_HELPER_KEY,
            SupportControlService.MSG_SWITCH_ON, SupportControlService.MSG_SWITCH_OFF ->
                if (mayTurnOn(allowed, pkg, certsOf)) Verdict.IN_CHARGE_CALL else Verdict.REFUSED
            else -> Verdict.UNKNOWN_CALL
        }
    }
}
