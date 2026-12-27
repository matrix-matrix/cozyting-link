package com.cozyting.app.capture.shell

import com.cozyting.app.capture.shell.WirelessAdbShellClient.ShellResult
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class PairingStatusTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun peerCertificateAlertOnFirstReadIsRecognized() {
        val alert = SSLException("Read error: failure in SSL library, usually a protocol error error:10000416:SSL routines:OPENSSL_internal:SSLV3_ALERT_CERTIFICATE_UNKNOWN")
        assertTrue(PairingStatus.isTrustAlert(alert))
        assertTrue(PairingStatus.isTrustAlert(IOException("read failed",alert)))
        assertTrue(PairingStatus.isTrustAlert(SSLException("Received fatal alert: bad_certificate")))
    }
    @Test fun transportErrorsAndOtherHandshakeFailuresAreNotDenials() {
        for (e in listOf(ConnectException("refused"), SocketTimeoutException("timeout"),
            SSLException("transport closed"), SSLException("TLSV1_ALERT_PROTOCOL_VERSION"),
            IOException("connection reset"), IOException("certificate not found"))) {
            assertFalse(PairingStatus.isTrustAlert(e))
        }
    }
    @Test fun rejectionPreservesIdentityAndAllowsOriginalPairingToBeVerified() {
        val a = WirelessAdbKeyStore(tmp.root)
        val id = a.getOrCreateIdentity()
        a.markPaired()
        a.trust.record(a.trust.ticket(),ShellResult.Error(pairingRejected = true))
        val b = WirelessAdbKeyStore(tmp.root)
        assertFalse(b.isPaired())
        assertTrue(b.hasSavedPairing())
        assertTrue(b.trust.rejected)
        assertArrayEquals(id.certificate.encoded,b.getOrCreateIdentity().certificate.encoded)
        b.trust.record(b.trust.ticket(),ShellResult.Error(SocketTimeoutException()))
        assertTrue(b.trust.rejected)
        b.trust.record(b.trust.ticket(),ShellResult.Ok("uid=2000(shell)"))
        assertTrue(a.isPaired())
    }
    @Test fun freshPairingOrManualResetWinsOverOldFailure() {
        val a = WirelessAdbKeyStore(tmp.root)
        a.getOrCreateIdentity()
        a.markPaired()
        val ticket = a.trust.ticket()
        val failed = ShellResult.Error(pairingRejected = true)
        a.trust.record(ticket,failed)
        val b = WirelessAdbKeyStore(tmp.root)
        b.markPaired()
        a.trust.record(ticket,failed)
        assertTrue(b.isPaired())
        val afterPair = a.trust.ticket()
        b.clearPairing()
        a.trust.record(afterPair,failed)
        assertFalse(a.trust.rejected)
        assertFalse(a.hasSavedPairing())
    }
}
