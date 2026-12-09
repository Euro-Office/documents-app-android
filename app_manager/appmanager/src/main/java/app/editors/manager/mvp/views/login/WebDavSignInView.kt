package app.editors.manager.mvp.views.login

import app.documents.core.model.login.OidcConfiguration
import app.editors.manager.mvp.views.base.BaseView
import moxy.viewstate.strategy.OneExecutionStateStrategy
import moxy.viewstate.strategy.StateStrategyType
import java.security.cert.X509Certificate

@StateStrategyType(OneExecutionStateStrategy::class)
interface WebDavSignInView : BaseView {
    fun onLogin()
    fun onDialogWaiting()
    fun onDialogClose()
    fun onUrlError()
    fun onNextCloudLogin(url: String)
    fun onOwnCloudLogin(url:String, config: OidcConfiguration?)

    /** The server's certificate is not trusted: ask the user whether to trust it */
    fun onUntrustedCertificate(certificate: X509Certificate)

    /** The user trusted the certificate: connect again */
    fun onCertificateTrusted()
}