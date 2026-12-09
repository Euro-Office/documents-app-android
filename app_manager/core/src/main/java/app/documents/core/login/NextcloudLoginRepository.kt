package app.documents.core.login

import app.documents.core.account.AccountRepository
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.Scheme
import app.documents.core.model.cloud.WebdavProvider
import app.documents.core.model.login.response.NextcloudAppPasswordResponse
import app.documents.core.network.login.NextcloudLoginDataSource
import app.documents.core.nextcloud.NextcloudTrust
import app.documents.core.nextcloud.UntrustedCertificateException
import app.documents.core.nextcloud.sso.SsoApis
import com.nextcloud.android.sso.model.SingleSignOnAccount
import java.net.ConnectException
import java.net.URL
import java.util.UUID
import javax.net.ssl.SSLException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okhttp3.Credentials

sealed class NextcloudLoginState {

    /** The user logs in on this page in the browser, while the app waits for the result */
    data class OpenBrowser(val loginUrl: String) : NextcloudLoginState()
    data object Success : NextcloudLoginState()
    data object Timeout : NextcloudLoginState()
}

class NotNextcloudException(url: String) : Exception("No Nextcloud server at $url")

interface NextcloudLoginRepository {

    /** The server's URL with the scheme that answers (https, else http); throws if it is no Nextcloud */
    suspend fun checkServer(url: String): String

    /** Login Flow v2: asks the browser to log in, polls for the app password, then adds the account */
    fun login(serverUrl: String): Flow<NextcloudLoginState>

    /**
     * Adds an account the Nextcloud Files app shares with this app (single sign-on): requests go
     * through the Files app. It replaces an account for the same user that logged in with a password.
     */
    suspend fun addSsoAccount(account: SingleSignOnAccount, displayName: String?)
}

internal class NextcloudLoginRepositoryImpl(
    private val accountRepository: AccountRepository,
    private val dataSource: NextcloudLoginDataSource,
    private val pollIntervalMillis: Long = POLL_INTERVAL_MILLIS,
    private val timeoutMillis: Long = TIMEOUT_MILLIS
) : NextcloudLoginRepository {

    override suspend fun checkServer(url: String): String {
        val (checkedUrl, status) = try {
            url to dataSource.status(url)
        } catch (_: ConnectException) {
            val httpUrl = url.replace(Scheme.Https.value, Scheme.Http.value)
            httpUrl to dataSource.status(httpUrl)
        } catch (error: SSLException) {
            // Self-signed, expired or another host's: the user may choose to trust it
            throw NextcloudTrust.untrustedCertificate(error)?.let { UntrustedCertificateException(it, error) } ?: error
        }
        if (!status.installed || status.maintenance) throw NotNextcloudException(url)
        return checkedUrl.removeSuffix("/")
    }

    override fun login(serverUrl: String): Flow<NextcloudLoginState> = flow {
        val loginFlow = dataSource.startLoginFlow(serverUrl)
        emit(NextcloudLoginState.OpenBrowser(loginFlow.login))

        var waited = 0L
        while (waited < timeoutMillis) {
            delay(pollIntervalMillis)
            waited += pollIntervalMillis
            val result = dataSource.pollLoginFlow(loginFlow.poll.endpoint, loginFlow.poll.token)
            if (result != null) {
                addAccount(result)
                emit(NextcloudLoginState.Success)
                return@flow
            }
        }
        emit(NextcloudLoginState.Timeout)
    }

    override suspend fun addSsoAccount(account: SingleSignOnAccount, displayName: String?) {
        SsoApis.close(account.name)
        val cloudAccount = createAccount(
            url = URL(account.url.removeSuffix("/")),
            loginName = account.name.substringBeforeLast('@'),
            userId = account.userId,
            displayName = displayName,
            ssoAccount = account.name
        )
        // The Files app's token for this app: only valid through the Files app
        accountRepository.addAccount(cloudAccount = cloudAccount, password = account.token)
    }

    private suspend fun addAccount(result: NextcloudAppPasswordResponse) {
        val server = result.server.removeSuffix("/")
        val credentials = Credentials.basic(result.loginName, result.appPassword)
        val user = dataSource.user(server, credentials).ocs.data
        accountRepository.addAccount(
            cloudAccount = createAccount(URL(server), result.loginName, user.id, user.displayname),
            password = result.appPassword
        )
    }

    companion object {

        private const val POLL_INTERVAL_MILLIS = 2_000L

        // Nextcloud keeps a login flow for 20 minutes
        private const val TIMEOUT_MILLIS = 20 * 60_000L

        /**
         * The login name authenticates (with the app password); the user ID, which may differ
         * (e.g. an e-mail address or LDAP name as login), names the WebDAV folder
         */
        fun createAccount(
            url: URL,
            loginName: String,
            userId: String,
            displayName: String?,
            ssoAccount: String? = null
        ): CloudAccount {
            val portal = url.toString().replace(".*://".toRegex(), "")
            return CloudAccount(
                id = UUID.nameUUIDFromBytes("$loginName@$portal".toByteArray()).toString(),
                portalUrl = portal,
                login = loginName,
                name = displayName?.takeIf { it.isNotBlank() } ?: loginName,
                portal = CloudPortal(
                    url = portal,
                    scheme = Scheme.Custom(url.protocol + "://"),
                    provider = PortalProvider.Webdav(
                        provider = WebdavProvider.NextCloud,
                        path = url.path.orEmpty() + WebdavProvider.DEFAULT_NEXT_CLOUD_PATH + "$userId/",
                        ssoAccount = ssoAccount
                    )
                )
            )
        }
    }
}
