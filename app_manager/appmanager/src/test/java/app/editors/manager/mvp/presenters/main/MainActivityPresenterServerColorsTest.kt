package app.editors.manager.mvp.presenters.main

import android.os.Environment
import android.util.Log
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.PortalSettings
import app.documents.core.model.cloud.WebdavProvider
import app.documents.core.providers.NextcloudFileProvider
import app.editors.manager.app.App
import app.editors.manager.mvp.views.main.MainActivityView
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import lib.bootstrap.snapshot.SnapshotCreator
import lib.toolkit.base.managers.utils.ServerColors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** On a cold start the app takes the colour of the account's Nextcloud */
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityPresenterServerColorsTest {

    private val app = mockk<App>(relaxed = true)
    private val view = mockk<MainActivityView>(relaxed = true)
    private lateinit var provider: NextcloudFileProvider
    private val nextcloud = CloudAccount(
        id = "jane",
        login = "jane",
        portal = CloudPortal(
            url = "cloud.test",
            provider = PortalProvider.Webdav(WebdavProvider.NextCloud, "/remote.php/dav/files/jane/"),
            settings = PortalSettings(themeColor = "#4A7A2C")
        )
    )
    private lateinit var presenter: MainActivityPresenter

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(App.Companion)
        every { App.getApp() } returns app
        // Attaching the view unpacks the editors' assets: not here. Loading the classes logs or
        // reads the storage directory.
        mockkStatic(Log::class, Environment::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Environment.getExternalStorageDirectory() } returns File("/")
        mockkObject(SnapshotCreator.Companion)
        every { SnapshotCreator.unpackAssets(any()) } returns ""
        every { SnapshotCreator.start(any(), any()) } just runs
        mockkObject(ServerColors)
        every { ServerColors.update(any(), any()) } returns false
        provider = mockk()
        every { app.appComponent.webDavFileProvider } returns provider
        presenter = MainActivityPresenter().apply {
            context = app
            preferenceTool = mockk(relaxed = true)
            accountPreferences = mockk(relaxed = true)
            accountRepository = mockk(relaxed = true)
        }
        presenter.attachView(view)
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    private fun start(account: CloudAccount?) {
        every { app.appComponent.accountOnline } returns account
        presenter.init()
    }

    @Test
    fun `the stored colour is applied at once`() {
        every { ServerColors.update(app, "#4A7A2C") } returns true

        start(nextcloud)

        verify { view.restartActivity(any()) }
        verify(exactly = 0) { provider.themeColor() }
    }

    @Test
    fun `the server's new colour is stored with the account and applied`() {
        every { provider.themeColor() } returns "#123456"
        every { ServerColors.update(app, "#123456") } returns true
        val update = slot<(CloudAccount) -> CloudAccount>()

        start(nextcloud)

        verify(timeout = 5000) { view.restartActivity(any()) }
        coVerify { presenter.accountRepository.updateAccount(id = "jane", block = capture(update)) }
        assertEquals("#123456", update.captured(nextcloud).portal.settings.themeColor)
    }

    @Test
    fun `an unreachable server keeps the stored colour`() {
        every { provider.themeColor() } throws IOException("offline")

        start(nextcloud)

        verify(timeout = 5000) { provider.themeColor() }
        coVerify(exactly = 0) { presenter.accountRepository.updateAccount(any(), any(), any(), any()) }
        verify(exactly = 0) { view.restartActivity(any()) }
    }

    @Test
    fun `other accounts have no server colour`() {
        start(nextcloud.copy(portal = CloudPortal(url = "portal.test")))

        verify { ServerColors.update(app, null) }
        verify(exactly = 0) { provider.themeColor() }
    }
}
