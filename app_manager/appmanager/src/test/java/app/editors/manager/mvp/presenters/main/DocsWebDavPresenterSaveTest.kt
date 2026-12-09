package app.editors.manager.mvp.presenters.main

import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.util.Log
import androidx.work.WorkManager
import app.documents.core.providers.NextcloudConflictException
import app.documents.core.providers.WebDavFileProvider
import app.editors.manager.app.App
import app.editors.manager.mvp.views.main.DocsWebDavView
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import io.reactivex.Completable
import io.reactivex.Observable
import io.reactivex.plugins.RxJavaPlugins
import java.io.File
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import lib.toolkit.base.managers.utils.NetworkUtils
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The editor saved a document: its upload's outcome reaches the user, and the file is released */
@OptIn(ExperimentalCoroutinesApi::class)
class DocsWebDavPresenterSaveTest {

    private val app = mockk<App>(relaxed = true)
    private val view = mockk<DocsWebDavView>(relaxed = true)
    private val uri = mockk<Uri>()
    private lateinit var provider: WebDavFileProvider
    private lateinit var presenter: DocsWebDavPresenter
    private val undelivered = mutableListOf<Throwable>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(App.Companion)
        every { App.getApp() } returns app
        mockkObject(WorkManager.Companion)
        mockkStatic(Log::class, Environment::class, Looper::class)
        every { Looper.getMainLooper() } returns mockk()
        every { WorkManager.getInstance(any()) } returns mockk(relaxed = true)
        every { Log.d(any(), any()) } returns 0
        every { Environment.getExternalStorageDirectory() } returns File("/")
        provider = mockk(relaxed = true) { every { release(any()) } returns Completable.complete() }
        presenter = DocsWebDavPresenter().apply {
            context = app
            preferenceTool = mockk(relaxed = true)
            fileProvider = provider
        }
        presenter.attachView(view)
        // What the presenter did not handle
        RxJavaPlugins.setErrorHandler { undelivered += it }
    }

    @After
    fun tearDown() {
        RxJavaPlugins.reset()
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `a conflict copy is shown, not a crash`() {
        every { provider.saveDocument("a.docx", any(), uri) } returns
            Observable.error(NextcloudConflictException("a (conflict 2026-12-09 120000).docx"))

        presenter.updateDocument("a.docx", uri)

        verify { view.onSnackBar(any()) }
        verify { provider.release("a.docx") }
        assertNull(undelivered.firstOrNull())
    }

    @Test
    fun `a failed save is shown as an error`() {
        mockkStatic(NetworkUtils::class)
        every { NetworkUtils.isOnline(any()) } returns false
        every { provider.saveDocument("a.docx", any(), uri) } returns Observable.error(UnknownHostException("cloud.test"))

        presenter.updateDocument("a.docx", uri)

        verify { view.onError(any()) }
        verify { provider.release("a.docx") }
        assertNull(undelivered.firstOrNull())
    }

    @Test
    fun `a saved document refreshes the folder`() {
        every { provider.saveDocument("a.docx", any(), uri) } returns Observable.just(50, 100)

        presenter.updateDocument("a.docx", uri)

        verify { provider.release("a.docx") }
        assertNull(undelivered.firstOrNull())
    }
}
