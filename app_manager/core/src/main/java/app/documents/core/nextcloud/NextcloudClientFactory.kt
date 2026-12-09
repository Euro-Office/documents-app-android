package app.documents.core.nextcloud

import android.content.Context
import android.net.Uri
import com.nextcloud.common.NextcloudClient
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.OwnCloudCredentialsFactory
import okhttp3.Credentials

/** Clients of Nextcloud's Android library for one account, signed in with its app password */
class NextcloudClientFactory(
    private val context: Context,
    /** The server with scheme and base path, e.g. https://cloud.example/nextcloud */
    val serverUrl: String,
    private val loginName: String,
    private val password: () -> String?,
    private val userId: String,
    private val userAgent: String
) {

    /** The library's newer client, which its OCS operations (capabilities, locks) take */
    fun nextcloudClient(): NextcloudClient {
        OwnCloudClientManagerFactory.setUserAgent(userAgent)
        val credentials = Credentials.basic(loginName, password().orEmpty())
        return OwnCloudClientFactory.createNextcloudClient(Uri.parse(serverUrl), userId, credentials, context, true)
    }

    fun ownCloudClient(): OwnCloudClient {
        OwnCloudClientManagerFactory.setUserAgent(userAgent)
        val client = OwnCloudClientFactory.createOwnCloudClient(Uri.parse(serverUrl), context, true)
        client.credentials = OwnCloudCredentialsFactory.newBasicCredentials(loginName, password().orEmpty())
        // Not inside client.apply {}: there userId would be the client's own, still unset
        client.setUserId(userId)
        return client
    }
}
