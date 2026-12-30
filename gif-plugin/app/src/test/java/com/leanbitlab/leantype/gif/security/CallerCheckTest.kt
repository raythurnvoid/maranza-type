package com.leanbitlab.leantype.gif.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerCheckTest {
    private val host = arrayOf("com.raythurnvoid.maranzatype.offline")
    private val cert = setOf("3f573c4d4916acf265008b59e9c4b1c071fe56867959305b22c4593695115ee2")

    @Test fun acceptsSignedMaranza() {
        assertTrue(CallerCheck.isTrustedHost(host, cert))
    }

    @Test fun rejectsOtherPackagesAndCertificates() {
        assertFalse(CallerCheck.isTrustedHost(arrayOf("com.leanbitlab.leantype.offline"), cert))
        assertFalse(CallerCheck.isTrustedHost(host, setOf("ac7360ae311a36f2cc1caf1dad4848e18e191c55aaf128838fc34c92c6838016")))
        assertFalse(CallerCheck.isTrustedHost(host, emptySet()))
    }
}
