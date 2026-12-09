package app.documents.core.nextcloud

import android.content.Context
import com.owncloud.android.lib.common.network.AdvancedX509TrustManager
import com.owncloud.android.lib.common.network.CertificateCombinedException
import com.owncloud.android.lib.common.network.NetworkUtils
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext

/** The server's certificate is not trusted (self-signed, expired, another host's): the user may trust it */
class UntrustedCertificateException(val certificate: X509Certificate, cause: Throwable) :
    Exception("Untrusted certificate: ${certificate.subjectX500Principal.name}", cause)

/**
 * Certificates the user chose to trust for a Nextcloud, kept in the Nextcloud library's store of
 * known servers, so that the app's own requests and the library's trust the same servers
 */
object NextcloudTrust {

    /** Trusts what the system trusts, and the certificates the user accepted */
    fun OkHttpClient.Builder.trustKnownServers(context: Context): OkHttpClient.Builder {
        val trustManager = AdvancedX509TrustManager(NetworkUtils.getKnownServersStore(context))
        val sslContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), SecureRandom()) }
        val hostnames = HttpsURLConnection.getDefaultHostnameVerifier()
        return sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { host, session ->
                // An accepted certificate may name another host, e.g. a server reached by its IP address
                hostnames.verify(host, session) ||
                    (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(trustManager::isKnownServer) == true
            }
    }

    /** The certificate a request failed on because it is not trusted, if that was the reason */
    fun untrustedCertificate(error: Throwable): X509Certificate? {
        return generateSequence(error) { it.cause }
            .take(MAX_CAUSES)
            .filterIsInstance<CertificateCombinedException>()
            .firstOrNull()
            ?.serverCertificate
    }

    /** SHA-256 of the certificate, as browsers show it: AB:CD:… */
    fun fingerprint(certificate: X509Certificate): String = fingerprint(certificate.encoded)

    internal fun fingerprint(encoded: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(encoded).joinToString(":") { "%02X".format(it) }
    }

    fun trust(context: Context, certificate: X509Certificate) {
        NetworkUtils.addCertToKnownServersStore(certificate, context)
    }

    private const val MAX_CAUSES = 10
}
