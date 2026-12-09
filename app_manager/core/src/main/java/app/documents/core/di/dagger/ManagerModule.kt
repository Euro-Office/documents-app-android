package app.documents.core.di.dagger

import app.documents.core.account.AccountManager
import app.documents.core.account.AccountRepository
import app.documents.core.database.datasource.CloudDataSource
import app.documents.core.manager.ManagerRepository
import app.documents.core.manager.ManagerRepositoryImpl
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.PortalSettings
import app.documents.core.model.cloud.WebdavProvider
import app.documents.core.network.common.NetworkClient
import app.documents.core.network.common.authenticators.OwnCloudTokenAuthenticator
import app.documents.core.network.common.interceptors.WebDavInterceptor
import app.documents.core.network.login.owncloud.OwnCloudTokenDataSource
import app.documents.core.network.manager.ManagerService
import app.documents.core.network.room.RoomService
import app.documents.core.network.webdav.ConverterFactory
import app.documents.core.network.webdav.WebDavService
import android.content.Context
import app.documents.core.network.login.appUserAgent
import app.documents.core.nextcloud.LibraryTransport
import app.documents.core.nextcloud.NextcloudClientFactory
import app.documents.core.nextcloud.NextcloudPaths
import app.documents.core.nextcloud.NextcloudTrust.trustKnownServers
import app.documents.core.nextcloud.sso.SsoApis
import app.documents.core.nextcloud.sso.SsoInterceptor
import app.documents.core.nextcloud.sso.SsoTransport
import app.documents.core.providers.NextcloudFileProvider
import app.documents.core.providers.WebDavFileProvider
import dagger.Module
import dagger.Provides
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.adapter.rxjava2.RxJava2CallAdapterFactory
import retrofit2.converter.gson.GsonConverterFactory

private const val stubBaseUrl: String = "https://localhost"

@Module
class ManagerModule {

    @Provides
    fun provideManagerRepository(
        cloudAccount: CloudAccount?,
        managerService: ManagerService,
        cloudDataSource: CloudDataSource,
    ): ManagerRepository {
        return ManagerRepositoryImpl(
            cloudPortal = cloudAccount?.portal,
            managerService = managerService,
            cloudDataSource = cloudDataSource
        )
    }

    @Provides
    fun provideApi(factory: GsonConverterFactory, client: OkHttpClient, cloudAccount: CloudAccount?): ManagerService {
        return Retrofit.Builder()
            .baseUrl(cloudAccount?.portal?.urlWithScheme ?: stubBaseUrl)
            .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
            .addConverterFactory(factory)
            .client(client)
            .build()
            .create(ManagerService::class.java)
    }

    @Provides
    fun provideRoomService(
        cloudAccount: CloudAccount?,
        factory: GsonConverterFactory,
        okHttpClient: OkHttpClient
    ): RoomService {
        return Retrofit.Builder()
            .client(okHttpClient)
            .baseUrl(cloudAccount?.portal?.urlWithScheme ?: stubBaseUrl)
            .addConverterFactory(factory)
            .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
            .build()
            .create(RoomService::class.java)
    }

    @Provides
    fun provideWebDavService(
        cloudAccount: CloudAccount?,
        accountManager: AccountManager,
        authenticator: OwnCloudTokenAuthenticator?,
        context: Context
    ): WebDavService {
        val provider = (cloudAccount?.portal?.provider as? PortalProvider.Webdav)?.provider
        val isOwnCloud = provider == WebdavProvider.OwnCloud
        val ssoAccount = cloudAccount?.ssoAccount
        val okHttpClient = if (cloudAccount != null && ssoAccount != null) {
            ssoClient(context, cloudAccount, ssoAccount)
        } else {
            NetworkClient.getOkHttpBuilder(
                portalSettings = cloudAccount?.portal?.settings ?: PortalSettings(),
                authenticator = authenticator.takeIf { isOwnCloud },
                WebDavInterceptor(
                    login = cloudAccount?.login.orEmpty(),
                    password = cloudAccount?.accountName?.let { accountManager.getPassword(it) },
                    accessTokenProvider = { accountManager.getToken(cloudAccount?.accountName.orEmpty()) }
                )
            )
                // The certificate the user accepted when logging in
                .apply { if (provider == WebdavProvider.NextCloud) trustKnownServers(context) }
                .build()
        }

        return Retrofit.Builder()
            .baseUrl(cloudAccount?.portal?.urlWithScheme ?: stubBaseUrl)
            .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
            .addConverterFactory(ConverterFactory())
            .client(okHttpClient)
            .build()
            .create(WebDavService::class.java)
    }

    @Provides
    fun provideOwnCloudAuthenticator(
        cloudAccount: CloudAccount?,
        accountRepository: AccountRepository,
        ownCloudTokenDataSource: OwnCloudTokenDataSource,
    ): OwnCloudTokenAuthenticator? {
        return OwnCloudTokenAuthenticator(
            ownCloudTokenDataSource = ownCloudTokenDataSource,
            accountRepository = accountRepository,
            serverUrl = cloudAccount?.portal?.urlWithScheme.orEmpty()
        )
    }

    /** Nextcloud accounts get the provider on Nextcloud's library, other WebDAV servers plain WebDAV */
    @Provides
    fun provideWebDavFileProvider(
        cloudAccount: CloudAccount?,
        accountManager: AccountManager,
        webDavService: WebDavService,
        context: Context
    ): WebDavFileProvider {
        val provider = cloudAccount?.portal?.provider as? PortalProvider.Webdav
        if (cloudAccount == null || provider?.provider != WebdavProvider.NextCloud) {
            return WebDavFileProvider(webDavService, context)
        }
        val paths = NextcloudPaths(provider.path)
        val serverUrl = cloudAccount.portal.urlWithScheme.removeSuffix("/")
        val ssoAccount = provider.ssoAccount
        val transport = if (ssoAccount != null) {
            SsoTransport(ssoClient(context, cloudAccount, ssoAccount), serverUrl, paths.userId)
        } else {
            LibraryTransport(
                NextcloudClientFactory(
                    context = context,
                    serverUrl = serverUrl,
                    loginName = cloudAccount.login,
                    password = { accountManager.getPassword(cloudAccount.accountName) },
                    userId = paths.userId,
                    userAgent = appUserAgent(context)
                )
            )
        }
        return NextcloudFileProvider(webDavService = webDavService, context = context, paths = paths, transport = transport)
    }

    /** Requests of an account signed in through the Nextcloud Files app go through it, not the network */
    private fun ssoClient(context: Context, cloudAccount: CloudAccount, ssoAccount: String): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(
                SsoInterceptor(
                    serverUrl = cloudAccount.portal.urlWithScheme,
                    call = SsoApis.call(context, ssoAccount),
                    cacheDir = context.cacheDir
                )
            )
            .build()
    }
}
