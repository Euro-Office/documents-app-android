package app.editors.manager.mvp.presenters.login

import app.documents.core.login.WebdavLoginResult
import app.documents.core.model.cloud.Scheme
import app.documents.core.model.cloud.WebdavProvider
import app.documents.core.nextcloud.NextcloudTrust
import app.documents.core.nextcloud.UntrustedCertificateException
import app.documents.core.nextcloud.sso.SsoApis
import app.editors.manager.app.App
import app.editors.manager.mvp.presenters.base.BasePresenter
import app.editors.manager.mvp.views.login.WebDavSignInView
import java.net.MalformedURLException
import com.nextcloud.android.sso.QueryParam
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.android.sso.model.SingleSignOnAccount
import java.security.cert.X509Certificate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lib.toolkit.base.managers.utils.StringUtils
import moxy.InjectViewState
import moxy.presenterScope
import org.json.JSONObject

@InjectViewState
class WebDavSignInPresenter : BasePresenter<WebDavSignInView>() {

    private var signInJob: Job? = null

    init {
        App.getApp().appComponent.inject(this)
    }

    override fun cancelRequest() {
        super.cancelRequest()
        signInJob?.cancel()
    }

    fun trustCertificate(certificate: X509Certificate) {
        presenterScope.launch {
            withContext(Dispatchers.IO) { NextcloudTrust.trust(context, certificate) }
            viewState.onCertificateTrusted()
        }
    }

    fun checkPortal(provider: WebdavProvider, url: String, login: String, password: String) {
        signInJob = presenterScope.launch {
            viewState.onDialogWaiting()
            App.getApp().loginComponent.webdavLoginRepository
                .signIn(
                    provider = provider,
                    url = url.takeIf(StringUtils::hasScheme) ?: (Scheme.Https.value + url),
                    login = login,
                    password = password
                )
                .collect { result ->
                    when (result) {
                        WebdavLoginResult.Success -> {
                            viewState.onLogin()
                        }
                        is WebdavLoginResult.NextCloudLogin -> {
                            viewState.onNextCloudLogin(result.url)
                        }
                        is WebdavLoginResult.OwnCloudLogin -> {
                            viewState.onOwnCloudLogin(url, result.config)
                        }
                        is WebdavLoginResult.Error -> {
                            viewState.onDialogClose()
                            val exception = result.exception
                            if (exception is MalformedURLException) {
                                viewState.onUrlError()
                            } else if (exception is UntrustedCertificateException) {
                                viewState.onUntrustedCertificate(exception.certificate)
                            } else {
                                fetchError(exception)
                            }
                        }
                    }
                }
        }
    }

    /** The user picked an account of the Nextcloud Files app: add it, signed in through the Files app */
    fun signInWithFilesApp(account: SingleSignOnAccount) {
        signInJob = presenterScope.launch {
            viewState.onDialogWaiting()
            try {
                withContext(Dispatchers.IO) {
                    App.getApp().loginComponent.nextcloudLoginRepository.addSsoAccount(account, displayName(account))
                }
                viewState.onLogin()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                viewState.onDialogClose()
                fetchError(error)
            }
        }
    }

    // Asked through the Files app; without it the account shows its login name
    private fun displayName(account: SingleSignOnAccount): String? = runCatching {
        val request = NextcloudRequest.Builder()
            .setMethod("GET")
            .setUrl("/ocs/v2.php/cloud/user")
            .setParameter(listOf(QueryParam("format", "json")))
            .build()
        val body = SsoApis.call(context, account.name).execute(request).body.use { it.reader().readText() }
        JSONObject(body).getJSONObject("ocs").getJSONObject("data").optString("displayname").ifBlank { null }
    }.getOrNull()
}
