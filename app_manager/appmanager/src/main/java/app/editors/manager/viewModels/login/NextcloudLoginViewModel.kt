package app.editors.manager.viewModels.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.documents.core.login.NextcloudLoginRepository
import app.documents.core.login.NextcloudLoginState
import app.editors.manager.app.App
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

sealed class NextcloudLogin {

    data object Starting : NextcloudLogin()

    /** [opened]: the browser was shown once; the fragment opens it only for a new login */
    data class Waiting(val loginUrl: String, val opened: Boolean = false) : NextcloudLogin()
    data object Success : NextcloudLogin()
    data object Timeout : NextcloudLogin()
    data class Error(val exception: Throwable) : NextcloudLogin()
}

class NextcloudLoginViewModel(private val repository: NextcloudLoginRepository) : ViewModel() {

    private val _state = MutableStateFlow<NextcloudLogin>(NextcloudLogin.Starting)
    val state: StateFlow<NextcloudLogin> = _state.asStateFlow()

    private var job: Job? = null

    fun start(serverUrl: String) {
        if (job?.isActive == true) return
        _state.value = NextcloudLogin.Starting
        job = viewModelScope.launch {
            repository.login(serverUrl)
                .catch { cause -> _state.value = NextcloudLogin.Error(cause) }
                .collect { state ->
                    _state.value = when (state) {
                        is NextcloudLoginState.OpenBrowser -> NextcloudLogin.Waiting(state.loginUrl)
                        NextcloudLoginState.Success -> NextcloudLogin.Success
                        NextcloudLoginState.Timeout -> NextcloudLogin.Timeout
                    }
                }
        }
    }

    fun onBrowserOpened() {
        (_state.value as? NextcloudLogin.Waiting)?.let { _state.value = it.copy(opened = true) }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as App
                NextcloudLoginViewModel(app.loginComponent.nextcloudLoginRepository)
            }
        }
    }
}
