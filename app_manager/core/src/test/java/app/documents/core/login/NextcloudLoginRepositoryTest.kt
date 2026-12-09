package app.documents.core.login

import app.documents.core.account.AccountRepository
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.login.response.NextcloudAppPasswordResponse
import app.documents.core.model.login.response.NextcloudLoginFlowResponse
import app.documents.core.model.login.response.NextcloudStatusResponse
import app.documents.core.model.login.response.NextcloudUserResponse
import app.documents.core.network.login.NextcloudLoginDataSource
import app.documents.core.nextcloud.UntrustedCertificateException
import com.nextcloud.android.sso.model.SingleSignOnAccount
import com.owncloud.android.lib.common.network.CertificateCombinedException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import java.net.ConnectException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class NextcloudLoginRepositoryTest {

    private val dataSource = mockk<NextcloudLoginDataSource>()
    private val accountRepository = mockk<AccountRepository>(relaxed = true)
    private val repository = NextcloudLoginRepositoryImpl(
        accountRepository = accountRepository,
        dataSource = dataSource,
        pollIntervalMillis = 10,
        timeoutMillis = 30
    )

    private val flow = NextcloudLoginFlowResponse(
        poll = NextcloudLoginFlowResponse.Poll(token = "token", endpoint = "https://cloud.example/login/v2/poll"),
        login = "https://cloud.example/login/v2/flow/abc"
    )

    @Test
    fun `login opens the browser, polls and adds the account by user ID`() = runTest {
        coEvery { dataSource.startLoginFlow("https://cloud.example/nc") } returns flow
        coEvery { dataSource.pollLoginFlow(flow.poll.endpoint, "token") } returnsMany listOf(
            null,
            NextcloudAppPasswordResponse("https://cloud.example/nc", "jane@example.org", "app-password")
        )
        coEvery {
            dataSource.user("https://cloud.example/nc", Credentials.basic("jane@example.org", "app-password"))
        } returns NextcloudUserResponse(NextcloudUserResponse.Ocs(NextcloudUserResponse.Data("jane", "Jane Doe")))
        val account = slot<CloudAccount>()

        val states = repository.login("https://cloud.example/nc").toList()

        assertEquals(listOf(NextcloudLoginState.OpenBrowser(flow.login), NextcloudLoginState.Success), states)
        coVerify { accountRepository.addAccount(capture(account), "app-password", any<suspend (CloudAccount) -> Unit>()) }
        assertEquals("jane@example.org", account.captured.login)
        assertEquals("Jane Doe", account.captured.name)
        assertEquals("cloud.example/nc", account.captured.portalUrl)
        assertEquals("https://", account.captured.portal.scheme.value)
        val provider = account.captured.portal.provider as PortalProvider.Webdav
        assertEquals("/nc/remote.php/dav/files/jane/", provider.path)
    }

    @Test
    fun `login gives up when the flow expires`() = runTest {
        coEvery { dataSource.startLoginFlow(any()) } returns flow
        coEvery { dataSource.pollLoginFlow(any(), any()) } returns null

        val states = repository.login("https://cloud.example").toList()

        assertEquals(NextcloudLoginState.Timeout, states.last())
        coVerify(exactly = 0) { accountRepository.addAccount(any(), any<String>(), any<suspend (CloudAccount) -> Unit>()) }
    }

    @Test
    fun `checkServer falls back to http and drops the trailing slash`() = runTest {
        coEvery { dataSource.status("https://cloud.example/") } throws ConnectException()
        coEvery { dataSource.status("http://cloud.example/") } returns NextcloudStatusResponse(installed = true)

        assertEquals("http://cloud.example", repository.checkServer("https://cloud.example/"))
    }

    @Test
    fun `checkServer refuses a server in maintenance`() = runTest {
        coEvery { dataSource.status(any()) } returns NextcloudStatusResponse(installed = true, maintenance = true)

        assertThrows(NotNextcloudException::class.java) {
            kotlinx.coroutines.runBlocking { repository.checkServer("https://cloud.example") }
        }
    }

    @Test
    fun `checkServer reports a certificate the user may trust, other TLS errors as they are`() = runTest {
        val certificate = mockk<X509Certificate>(relaxed = true)
        coEvery { dataSource.status("https://self-signed.example") } throws
            SSLHandshakeException("untrusted").apply { initCause(CertificateCombinedException(certificate)) }
        coEvery { dataSource.status("https://broken.example") } throws SSLHandshakeException("no shared cipher")

        val untrusted = assertThrows(UntrustedCertificateException::class.java) {
            kotlinx.coroutines.runBlocking { repository.checkServer("https://self-signed.example") }
        }
        assertSame(certificate, untrusted.certificate)
        assertThrows(SSLHandshakeException::class.java) {
            kotlinx.coroutines.runBlocking { repository.checkServer("https://broken.example") }
        }
    }

    @Test
    fun `an account from the Files app is added with its token, by user ID`() = runTest {
        val sso = SingleSignOnAccount("jane@example.org@cloud.example", "jane", "sso-token", "https://cloud.example/nc/", "nextcloud")
        val account = slot<CloudAccount>()

        repository.addSsoAccount(sso, "Jane Doe")

        coVerify { accountRepository.addAccount(capture(account), "sso-token", any<suspend (CloudAccount) -> Unit>()) }
        assertEquals("jane@example.org", account.captured.login)
        assertEquals("Jane Doe", account.captured.name)
        assertEquals("jane@example.org@cloud.example", account.captured.ssoAccount)
        assertEquals("/nc/remote.php/dav/files/jane/", (account.captured.portal.provider as PortalProvider.Webdav).path)
    }
}
