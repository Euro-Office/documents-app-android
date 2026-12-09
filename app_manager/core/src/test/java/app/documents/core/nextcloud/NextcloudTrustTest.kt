package app.documents.core.nextcloud

import com.owncloud.android.lib.common.network.CertificateCombinedException
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException

class NextcloudTrustTest {

    @Test
    fun `fingerprints are SHA-256 in colon-separated hex`() {
        // SHA-256 of "abc"
        assertEquals(
            "BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD",
            NextcloudTrust.fingerprint("abc".toByteArray())
        )
    }

    @Test
    fun `the untrusted certificate is found below the TLS error`() {
        val certificate = mockk<X509Certificate>()
        val error = IOException("request failed", SSLHandshakeException("handshake").apply {
            initCause(CertificateCombinedException(certificate))
        })

        assertSame(certificate, NextcloudTrust.untrustedCertificate(error))
        assertNull(NextcloudTrust.untrustedCertificate(SSLHandshakeException("no shared cipher")))
    }
}
