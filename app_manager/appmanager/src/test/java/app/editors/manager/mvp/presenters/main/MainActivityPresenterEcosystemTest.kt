package app.editors.manager.mvp.presenters.main

import android.util.Log
import app.documents.core.login.CheckLoginResult
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.WebdavProvider
import app.editors.manager.app.App
import app.editors.manager.mvp.views.main.MainActivityView
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import lib.bootstrap.snapshot.SnapshotCreator
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

/** Another Nextcloud app opens this one with one of its accounts */
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityPresenterEcosystemTest {

    private val app = mockk<App>(relaxed = true)
    private val view = mockk<MainActivityView>(relaxed = true)
    private val jane = CloudAccount(
        id = "jane",
        login = "jane",
        portal = CloudPortal(
            url = "cloud.test",
            provider = PortalProvider.Webdav(WebdavProvider.NextCloud, "/remote.php/dav/files/jane/")
        )
    )
    private val joe = jane.copy(id = "joe", login = "joe", portal = jane.portal.copy(provider = PortalProvider.Webdav(WebdavProvider.NextCloud, "/remote.php/dav/files/joe/")))
    private lateinit var presenter: MainActivityPresenter

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // The presenter injects itself through the app's component: a relaxed mock injects nothing
        mockkObject(App.Companion)
        every { App.getApp() } returns app
        every { app.appComponent.accountOnline } returns joe
        // Attaching the view unpacks the editors' assets: not here. Loading the class logs.
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        mockkObject(SnapshotCreator.Companion)
        every { SnapshotCreator.unpackAssets(any()) } returns ""
        every { SnapshotCreator.start(any(), any()) } just runs
        presenter = MainActivityPresenter().apply {
            context = app
            preferenceTool = mockk(relaxed = true)
            cloudDataSource = mockk { coEvery { getAccounts() } returns listOf(jane, joe) }
            accountRepository = mockk()
        }
        presenter.attachView(view)
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `the same user's account is switched to`() {
        coEvery { presenter.accountRepository.checkLogin("jane") } returns
            CheckLoginResult.Success(jane.portal.provider, "", "joe")

        presenter.openEcosystemAccount("jane@cloud.test")

        verify(timeout = 5000) { view.restartActivity(any()) }
    }

    @Test
    fun `the account already in use stays`() {
        presenter.openEcosystemAccount("joe@https://cloud.test")

        verify(timeout = 1000, exactly = 0) { view.restartActivity(any()) }
        verify(exactly = 0) { view.onError(any()) }
    }

    @Test
    fun `without an account for the user, the user is told`() {
        presenter.openEcosystemAccount("ann@cloud.test")

        verify(timeout = 5000) { view.onError(any()) }
        verify(exactly = 0) { view.restartActivity(any()) }
    }

    @Test
    fun `if the account must sign in again, the user is told`() {
        coEvery { presenter.accountRepository.checkLogin("jane") } returns CheckLoginResult.NeedLogin

        presenter.openEcosystemAccount("jane@cloud.test")

        verify(timeout = 5000) { view.onError(any()) }
        verify(exactly = 0) { view.restartActivity(any()) }
    }

    @Test
    fun `a failed sign-in check is an error`() {
        coEvery { presenter.accountRepository.checkLogin("jane") } returns CheckLoginResult.Error(UnknownHostException("cloud.test"))

        presenter.openEcosystemAccount("jane@cloud.test")

        verify(timeout = 5000) { view.onError(any()) }
    }
}
