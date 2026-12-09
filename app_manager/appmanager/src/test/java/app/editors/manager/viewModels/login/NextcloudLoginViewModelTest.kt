package app.editors.manager.viewModels.login

import app.documents.core.login.NextcloudLoginRepository
import app.documents.core.login.NextcloudLoginState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NextcloudLoginViewModelTest {

    private val repository = mockk<NextcloudLoginRepository>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `waits for the browser login, then succeeds`() {
        val states = MutableSharedFlow<NextcloudLoginState>(extraBufferCapacity = 1)
        every { repository.login("https://cloud.example") } returns states
        val viewModel = NextcloudLoginViewModel(repository)

        viewModel.start("https://cloud.example")
        assertEquals(NextcloudLogin.Starting, viewModel.state.value)

        states.tryEmit(NextcloudLoginState.OpenBrowser("https://cloud.example/login"))
        assertEquals(NextcloudLogin.Waiting("https://cloud.example/login"), viewModel.state.value)

        viewModel.onBrowserOpened()
        assertEquals(NextcloudLogin.Waiting("https://cloud.example/login", opened = true), viewModel.state.value)

        states.tryEmit(NextcloudLoginState.Success)
        assertEquals(NextcloudLogin.Success, viewModel.state.value)
    }

    @Test
    fun `a running login is not started twice`() {
        every { repository.login(any()) } returns MutableSharedFlow()
        val viewModel = NextcloudLoginViewModel(repository)

        viewModel.start("https://cloud.example")
        viewModel.start("https://cloud.example")

        verify(exactly = 1) { repository.login(any()) }
    }

    @Test
    fun `reports a timeout and an error`() {
        every { repository.login("timeout") } returns flowOf(NextcloudLoginState.Timeout)
        every { repository.login("error") } returns flow { throw IllegalStateException() }
        val viewModel = NextcloudLoginViewModel(repository)

        viewModel.start("timeout")
        assertEquals(NextcloudLogin.Timeout, viewModel.state.value)

        viewModel.start("error")
        assertTrue(viewModel.state.value is NextcloudLogin.Error)
    }

    @Test
    fun `onBrowserOpened does nothing before the login page is known`() {
        val viewModel = NextcloudLoginViewModel(repository)

        viewModel.onBrowserOpened()

        assertEquals(NextcloudLogin.Starting, viewModel.state.value)
    }
}
