package app.documents.core.nextcloud

import android.content.Context
import app.documents.core.nextcloud.NextcloudTrust.trustKnownServers
import com.owncloud.android.lib.common.network.CertificateCombinedException
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSession

class NextcloudTrustTest {

    companion object {
        // Self-signed, for cloud.test
        private val PEM = """
-----BEGIN CERTIFICATE-----
MIIBgTCCASegAwIBAgIUJ1lNnltZnDfPa3snCij5HqnmCuswCgYIKoZIzj0EAwIw
FTETMBEGA1UEAwwKY2xvdWQudGVzdDAgFw0yNjEyMDkwNDQ0MTZaGA8yMTI2MTEx
NTA0NDQxNlowFTETMBEGA1UEAwwKY2xvdWQudGVzdDBZMBMGByqGSM49AgEGCCqG
SM49AwEHA0IABHPFYUeokkkQA45GdxAUeq4T1Z5WDYp27DwOSevQKiMjEpY8XDJY
k18bNU7F7/0U8YzlQ63p3Eks/qVPbAqXre6jUzBRMB0GA1UdDgQWBBQ8YrtRp9Tg
58/qR2Ck8YO427oXbzAfBgNVHSMEGDAWgBQ8YrtRp9Tg58/qR2Ck8YO427oXbzAP
BgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0gAMEUCIQDHoypQ6971E2lpU0Ic
mDGNaF0qZ7bhrGOoGvkuKwY8DgIgV1b06eNH6sWR7rss4lQV9t6vsEF67PzLIxLD
A0+xOJo=
-----END CERTIFICATE-----
        """.trimIndent()
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val certificate = CertificateFactory.getInstance("X.509")
        .generateCertificate(PEM.byteInputStream()) as X509Certificate

    @After
    fun tearDown() = unmockkAll()

    // The library keeps its store of known servers in the app's files
    private fun context(): Context {
        mockAndroidStubs()
        val files = temporaryFolder.newFolder()
        return mockk(relaxed = true) { every { filesDir } returns files }
    }

    private fun session(): SSLSession = mockk(relaxed = true) {
        every { peerCertificates } returns arrayOf(certificate)
    }

    @Test
    fun `a certificate the user trusted is trusted, also for another host's name`() {
        val context = context()
        val verifier = { OkHttpClient.Builder().trustKnownServers(context).build().hostnameVerifier }
        assertFalse(verifier().verify("10.0.0.1", session()))

        NextcloudTrust.trust(context, certificate)

        assertTrue(verifier().verify("10.0.0.1", session()))
    }

    @Test
    fun `a certificate's fingerprint is that of its encoding`() {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)

        assertEquals(digest.joinToString(":") { "%02X".format(it) }, NextcloudTrust.fingerprint(certificate))
    }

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
