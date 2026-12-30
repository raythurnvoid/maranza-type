package com.leanbitlab.leantype.gif.security

import android.content.Context
import android.os.Binder
import android.os.Process
import android.os.SystemClock
import com.leanbitlab.leantype.gif.SigningCerts
import java.util.concurrent.ConcurrentHashMap

object CallerCheck {
    private const val UID_CACHE_TTL_MS = 5_000L
    private val verifiedUids = ConcurrentHashMap<Int, Long>()

    private const val HOST = "com.raythurnvoid.maranzatype.offline"
    private const val HOST_CERT = "3f573c4d4916acf265008b59e9c4b1c071fe56867959305b22c4593695115ee2"

    internal fun isTrustedHost(packages: Array<String>, certs: Set<String>) =
        HOST in packages && HOST_CERT in certs

    fun enforceHost(context: Context) {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        val cachedUntil = verifiedUids[uid]
        if (cachedUntil != null && now < cachedUntil) {
            return
        }

        val pm = context.packageManager
        val packages = pm.getPackagesForUid(uid) ?: throw SecurityException("Caller UID has no packages")

        if (!isTrustedHost(packages, SigningCerts.sha256Digests(pm, HOST))) {
            verifiedUids.remove(uid)
            throw SecurityException("Only the signed Maranza keyboard can access GIFs")
        }
        verifiedUids[uid] = now + UID_CACHE_TTL_MS
    }
}
