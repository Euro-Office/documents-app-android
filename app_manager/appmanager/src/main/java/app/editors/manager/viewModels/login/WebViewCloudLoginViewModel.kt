package app.editors.manager.viewModels.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.documents.core.login.OwnCloudLoginRepository
import app.documents.core.model.login.OidcConfiguration
import app.documents.core.network.common.NetworkResult
import app.editors.manager.app.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class WebViewCloudLogin {

    data object Success : WebViewCloudLogin()
    data object Error : WebViewCloudLogin()
    data object None : WebViewCloudLogin()
}

class WebViewCloudLoginViewModel(
    private val ownCloudLoginRepository: OwnCloudLoginRepository
) : ViewModel() {

    private val _state: MutableStateFlow<WebViewCloudLogin> =
        MutableStateFlow(WebViewCloudLogin.None)
    val state: StateFlow<WebViewCloudLogin> = _state.asStateFlow()

    fun saveOwnCloudUser(code: String, configuration: OidcConfiguration) {
        viewModelScope.launch(Dispatchers.IO) {
            ownCloudLoginRepository.signIn(code, configuration).collect { result ->
                withContext(Dispatchers.Main) {
                    when (result) {
                        is NetworkResult.Success -> _state.value = WebViewCloudLogin.Success
                        is NetworkResult.Error -> _state.value = WebViewCloudLogin.Error
                        else -> Unit
                    }
                }

            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = (this[APPLICATION_KEY] as App)
                WebViewCloudLoginViewModel(
                    ownCloudLoginRepository = app.loginComponent.owncloudLoginRepository
                )
            }
        }
    }
}