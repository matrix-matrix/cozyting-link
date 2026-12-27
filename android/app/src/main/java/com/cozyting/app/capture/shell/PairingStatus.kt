package com.cozyting.app.capture.shell

import java.io.File
import java.io.IOException
import java.util.Locale

/** Android may forget the pairing while Link still has its client identity.
 * A negative receipt blocks automatic retries. Keep the original identity
 * for verification or pairing again, including after an app update. */
internal class PairingStatus(dir: File) {
    private val flag = File(dir, "requires-verification")
    val rejected get() = flag.exists()
    fun ticket() = synchronized(lock) { revision }

    fun reset() = synchronized(lock) {
        revision++
        flag.delete()
        Unit
    }

    // Pairing, verification and capture use separate store instances in one process.
    // An old failure must not invalidate a newer verified pairing.
    fun record(ticket: Long, result: WirelessAdbShellClient.ShellResult) = synchronized(lock) {
        if (ticket != revision) return@synchronized
        when (result) {
            is WirelessAdbShellClient.ShellResult.Ok -> reset()
            is WirelessAdbShellClient.ShellResult.Error -> {
                if (result.pairingRejected) runCatching { flag.createNewFile() }
                Unit
            }
        }
    }

    companion object {
        private val lock = Any()
        private var revision = 0L

        // Conscrypt can deliver the peer alert on the first read after a TLS 1.3
        // handshake. Only explicit certificate alerts invalidate a pairing.
        fun isTrustAlert(error: Throwable): Boolean =
            generateSequence(error) { it.cause }.take(8).any {
                if (it !is IOException) return@any false
                val text = it.message.orEmpty().uppercase(Locale.ROOT).replace(' ', '_')
                "ALERT_CERTIFICATE_UNKNOWN" in text || "ALERT_BAD_CERTIFICATE" in text ||
                    "ALERT_CERTIFICATE_EXPIRED" in text || "ALERT_CERTIFICATE_REVOKED" in text ||
                    "FATAL_ALERT:_CERTIFICATE_UNKNOWN" in text || "FATAL_ALERT:_BAD_CERTIFICATE" in text
            }
    }
}
