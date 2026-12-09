package app.editors.manager.mvp.presenters.login

import app.documents.core.login.WebdavLoginResult
import app.documents.core.model.cloud.WebdavProvider
import app.documents.core.nextcloud.NextcloudTrust
import app.documents.core.nextcloud.UntrustedCertificateException
import app.editors.manager.app.App
import app.editors.manager.mvp.views.login.WebDavSignInView
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebDavSignInPresenterTest {

    private val app = mockk<App>(relaxed = true)
    private val view = mockk<WebDavSignInView>(relaxed = true)
    private val certificate = mockk<X509Certificate>(relaxed = true)
    private lateinit var presenter: WebDavSignInPresenter

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // The presenter injects itself through the app's component: a relaxed mock injects nothing
        mockkObject(App.Companion)
        every { App.getApp() } returns app
        presenter = WebDavSignInPresenter().apply { context = mockk(relaxed = true) }
        presenter.attachView(view)
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `a server with an untrusted certificate asks the user`() {
        coEvery { app.loginComponent.webdavLoginRepository.signIn(any(), any(), any(), any()) } returns
            flowOf(WebdavLoginResult.Error(UntrustedCertificateException(certificate, SSLHandshakeException("x"))))

        presenter.checkPortal(WebdavProvider.NextCloud, "cloud.test", "jane", "secret")

        verify { view.onDialogClose() }
        verify { view.onUntrustedCertificate(certificate) }
    }

    @Test
    fun `a trusted certificate is kept, then the user signs in again`() {
        mockkObject(NextcloudTrust)
        every { NextcloudTrust.trust(any(), certificate) } just runs

        presenter.trustCertificate(certificate)

        verify(timeout = 5000) { view.onCertificateTrusted() }
        verify { NextcloudTrust.trust(any(), certificate) }
    }
}
