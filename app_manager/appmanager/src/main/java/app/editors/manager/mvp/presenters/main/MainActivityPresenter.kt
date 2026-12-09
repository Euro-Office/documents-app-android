package app.editors.manager.mvp.presenters.main

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import app.documents.core.account.AccountPreferences
import app.documents.core.account.AccountRepository
import app.documents.core.database.datasource.RecentDataSource
import app.documents.core.login.CheckLoginResult
import app.documents.core.login.PortalResult
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.Recent
import app.documents.core.model.cloud.Scheme
import app.documents.core.model.cloud.isDocSpace
import app.documents.core.network.common.NetworkResult
import app.documents.core.nextcloud.NextcloudAccountName
import app.documents.core.providers.FileOpenResult
import app.documents.core.providers.NextcloudFileProvider
import app.editors.manager.BuildConfig
import app.editors.manager.R
import app.editors.manager.app.App
import app.editors.manager.app.accountOnline
import app.editors.manager.app.appComponent
import app.editors.manager.app.cloudFileProvider
import app.editors.manager.app.webDavFileProvider
import app.editors.manager.mvp.models.models.OpenDataModel
import app.editors.manager.mvp.presenters.base.BasePresenter
import app.editors.manager.mvp.views.main.MainActivityView
import io.reactivex.disposables.CompositeDisposable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import lib.bootstrap.snapshot.SnapshotCreator
import lib.toolkit.base.managers.utils.CryptUtils
import lib.toolkit.base.managers.utils.FileUtils
import lib.toolkit.base.managers.utils.ServerColors
import moxy.InjectViewState
import moxy.presenterScope
import javax.inject.Inject

@InjectViewState
class MainActivityPresenter : BasePresenter<MainActivityView>() {

    companion object {
        val TAG: String = MainActivityPresenter::class.java.simpleName
        const val TAG_DIALOG_REMOTE_PLAY_MARKET = "TAG_DIALOG_REMOTE_PLAY_MARKET"
        const val TAG_DIALOG_REMOTE_APP = "TAG_DIALOG_REMOTE_APP"
        const val TAG_DIALOG_RATE_FIRST = "TAG_DIALOG_RATE_FIRST"
        private const val TAG_DIALOG_RATE_SECOND = "TAG_DIALOG_RATE_SECOND"
        private const val TAG_DIALOG_RATE_FEEDBACK = "TAG_DIALOG_RATE_FEEDBACK"
        private const val DEFAULT_RATE_SESSIONS: Long = 5
    }

    init {
        App.getApp().appComponent.inject(this)
    }

    @Inject
    lateinit var accountPreferences: AccountPreferences

    @Inject
    lateinit var accountRepository: AccountRepository

    @Inject
    lateinit var recentDataSource: RecentDataSource

    private val disposable = CompositeDisposable()

    var isAppColdStart = true
        private set

    var isDialogOpen: Boolean = false
    val isVPNChecked: Boolean
        get() = preferenceTool.isVpnChecked

    override fun onFirstViewAttach() {
        super.onFirstViewAttach()
        preferenceTool.setUserSession()
        checkSdk()
    }

    private fun checkSdk() {
        presenterScope.launch(Dispatchers.IO) {
            createSnapshots()

            val version = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()
            }

            if (preferenceTool.appVersion != BuildConfig.VERSION_NAME + "." + version) {
                context.externalCacheDir?.let(FileUtils::deletePath)
                context.cacheDir?.let(FileUtils::deletePath)
            }
            preferenceTool.appVersion = BuildConfig.VERSION_NAME + "." + version
        }
    }

    private fun createSnapshots() {
        val assetsPath = SnapshotCreator.unpackAssets(context)
        try {
            SnapshotCreator.start("${assetsPath}/../snapshots", assetsPath)
        } catch (error: UnsatisfiedLinkError) {
            Log.e(TAG, "createSnapshots: ", error)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        disposable.dispose()
    }

    fun init(isPortal: Boolean = false) {
        presenterScope.launch {
            if (isAppColdStart) updateServerColors(context.accountOnline)
            context.accountOnline?.let { account ->
                if (isAppColdStart) {
                    App.getApp().refreshLoginComponent(account.portal)
                    if (account.isDocSpace) {
                        val isRegular = App.getApp().loginComponent.cloudLoginRepository.checkUserRegular()
                        accountPreferences.isRegularUser = isRegular
                    } else {
                        accountPreferences.isRegularUser = false
                    }
                    App.getApp().loginComponent.cloudLoginRepository.updatePortalSettings()
                    isAppColdStart = false
                }
            }
        }
        checkAppLocale()
    }

    /**
     * The account's server colour as the app's accents: the one stored with the account at once, then
     * the server's current one. Restarts the activity when it changes.
     */
    private suspend fun updateServerColors(account: CloudAccount?) {
        val stored = account?.takeIf { it.isNextcloud }?.portal?.settings?.themeColor
        if (ServerColors.update(context, stored)) {
            viewState.restartActivity()
            return
        }
        if (account?.isNextcloud != true) return

        // Null as well when the server cannot be reached: keep the stored colour then
        val color = withContext(Dispatchers.IO) {
            runCatching { (context.webDavFileProvider as? NextcloudFileProvider)?.themeColor() }.getOrNull()
        } ?: return
        if (color != stored) {
            accountRepository.updateAccount(id = account.id) { cloudAccount ->
                cloudAccount.copy(
                    portal = cloudAccount.portal.copy(
                        settings = cloudAccount.portal.settings.copy(themeColor = color)
                    )
                )
            }
        }
        if (ServerColors.update(context, color)) viewState.restartActivity()
    }

    private fun checkAppLocale() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.appComponent.appLocaleHelper.checkAppLocale(true)) {
                viewState.onLocaleConfirmation()
            }
        }
    }

    fun getRemoteConfigRate() {
        if (!BuildConfig.DEBUG) {
            if (preferenceTool.isRateOn && preferenceTool.userSession % DEFAULT_RATE_SESSIONS == 0L) {
                viewState.onRatingApp()
            }
        }
    }

    fun onAcceptClick(value: String?, tag: String?) {
        tag?.let {
            when (tag) {
                TAG_DIALOG_REMOTE_PLAY_MARKET -> {
                    viewState.onShowPlayMarket(BuildConfig.RELEASE_ID)
                    viewState.onDialogClose()
                }

                TAG_DIALOG_REMOTE_APP -> {
                    viewState.onShowApp(BuildConfig.RELEASE_ID)
                    viewState.onDialogClose()
                }

                TAG_DIALOG_RATE_FIRST -> {
                    viewState.onQuestionDialog(
                        context.getString(R.string.dialogs_question_rate_second_info), TAG_DIALOG_RATE_SECOND,
                        context.getString(R.string.dialogs_question_accept_sure),
                        context.getString(R.string.dialogs_question_accept_no_thanks), null
                    )
                }

                TAG_DIALOG_RATE_SECOND -> {
                    viewState.onDialogClose()
                    viewState.onShowPlayMarket(BuildConfig.RELEASE_ID)
                }

                TAG_DIALOG_RATE_FEEDBACK -> {
                    if (value != null) {
                        viewState.onShowEmailClientTemplate(value)
                    }
                    viewState.onDialogClose()
                }
            }
        }
    }

    fun onCancelClick(tag: String?) {
        tag?.let {
            when (tag) {
                TAG_DIALOG_RATE_FIRST -> {
                    preferenceTool.isRateOn = false
                    viewState.onDialogClose()
                    viewState.onShowEditMultilineDialog(
                        context.getString(R.string.dialogs_edit_feedback_rate_title),
                        context.getString(R.string.dialogs_edit_feedback_rate_hint),
                        context.getString(R.string.dialogs_edit_feedback_rate_accept),
                        context.getString(R.string.dialogs_question_accept_no_thanks), TAG_DIALOG_RATE_FEEDBACK
                    )
                }

                TAG_DIALOG_RATE_SECOND -> {
                    preferenceTool.isRateOn = false
                    viewState.onDialogClose()
                }
            }
        }
    }

    fun clear() {
        accountPreferences.onlineAccountId = null
    }

    fun onRateOff() {
        preferenceTool.isRateOn = false
    }

    fun checkOnBoardingShowed() {
        if (!preferenceTool.onBoarding) {
            viewState.onShowOnBoarding()
        }
    }

    /** Another Nextcloud app opened this one with [accountName]: switch to our account for the same user */
    fun openEcosystemAccount(accountName: String) {
        presenterScope.launch(Dispatchers.Default) {
            val account = NextcloudAccountName.find(accountName, cloudDataSource.getAccounts())
            when {
                account == null -> showError(R.string.nextcloud_ecosystem_no_account, accountName)
                account.id == context.accountOnline?.id -> Unit
                else -> when (val result = accountRepository.checkLogin(account.id)) {
                    is CheckLoginResult.Success -> withContext(Dispatchers.Main) { viewState.restartActivity() }
                    is CheckLoginResult.Error -> fetchError(result.exception)
                    else -> showError(R.string.nextcloud_ecosystem_sign_in, accountName)
                }
            }
        }
    }

    private suspend fun showError(message: Int, vararg args: Any) = withContext(Dispatchers.Main) {
        viewState.onError(context.getString(message, *args))
    }

    fun openDeeplink(uri: Uri) {
        val data = Json.decodeFromString<OpenDataModel>(CryptUtils.decodeUri(uri.query))
        val hasToken = data.share.isNotEmpty()
        val account = context.accountOnline

        val isAccountOnline = account?.portal?.urlWithScheme == data.getCorrectPortal() &&
                account?.login == data.email

        presenterScope.launch(Dispatchers.Default) {
            if (isAccountOnline || hasToken) {
                openFile(data)
                return@launch
            }

            when (val result = accountRepository.checkLoginWithEmailAndPortal(email = data.email.orEmpty(), portalUrl = data.getCorrectPortal())) {
                is CheckLoginResult.Success -> {
                    viewState.restartActivity(deeplink = uri)
                }
                is CheckLoginResult.NeedLogin -> {
                    signInAndOpenDeeplink(data, uri)
                }
                is CheckLoginResult.Error -> fetchError(result.exception)
                else -> Unit
            }
        }
    }

    private suspend fun signInAndOpenDeeplink(data: OpenDataModel, uri: Uri) {
        val portalUri = data.portal?.toUri() ?: return
        val portalScheme = portalUri.scheme?.let { Scheme.valueOf("$it://") }
            ?: data.originalUrl?.toUri()?.scheme?.let { Scheme.valueOf("$it://") }
            ?: Scheme.Https

        val portalUrl = portalUri.host.takeIf { !it.isNullOrEmpty() } ?: portalUri.toString()
        App.getApp().refreshLoginComponent(
            CloudPortal(url = portalUrl, scheme = portalScheme)
        )

        App.getApp().loginComponent.cloudLoginRepository
            .checkPortal(portalUrl, portalScheme)
            .collect { result ->
                withContext(Dispatchers.Main) {
                    when (result) {
                        is PortalResult.Error -> {
                            viewState.onError(context.getString(R.string.errors_unknown_error))
                        }

                        is PortalResult.Success -> {
                            App.getApp().refreshLoginComponent(result.cloudPortal)
                            viewState.signInAndOpenDeeplink(
                                portal = data.portal,
                                email = data.email.orEmpty(),
                                uri = uri
                            )
                        }

                        else -> Unit
                    }
                }
            }
    }

    private suspend fun openFile(data: OpenDataModel) {
        presenterScope.launch {
//            if (data.folder != null) return@launch

            recentDataSource.insertOrUpdate(Recent(
                fileId = data.file?.id.orEmpty(),
                name = data.file?.title.orEmpty(),
                source = data.portal,
                token = data.share
            ))
        }

        context.cloudFileProvider
            .openDeeplink(
                portal = data.getCorrectPortal().orEmpty(),
                token = data.share,
                login = data.email.orEmpty(),
                id = data.file?.id.orEmpty(),
                extension = data.file?.extension.orEmpty(),
                title = data.file?.title.orEmpty()
            )
            .collect { result ->
                when (result) {
                    is NetworkResult.Error -> fetchError(result.exception)
                    is NetworkResult.Success<FileOpenResult> -> {
                        handleFileOpenResult(result.data)
                    }
                    else -> Unit
                }
            }
    }

    private fun handleFileOpenResult(result: FileOpenResult) {
        when (result) {
            is FileOpenResult.OpenDocumentServer -> with(result) {
                viewState.onDialogClose()
                viewState.showEditors(
                    data = info,
                    extension = cloudFile.fileExst,
                    access = cloudFile.access,
                    editType = editType,
                    onResultListener = null
                )
            }

            is FileOpenResult.OpenLocally -> with(result) {
                viewState.onDialogClose()
                viewState.showEditors(
                    uri = file.toUri(),
                    extension = file.extension,
                    editType = editType,
                    access = access,
                    onResultListener = null
                )
            }

            else -> Unit
        }
    }

    fun setCheckVPN(checked: Boolean) {
        preferenceTool.isVpnChecked = checked
    }

}