package app.documents.core.nextcloud

import android.content.Context
import android.net.Uri
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientFactory
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.OwnCloudCredentialsFactory

/** Clients of Nextcloud's Android library for one account, signed in with its app password */
class NextcloudClientFactory(
    private val context: Context,
    /** The server with scheme and base path, e.g. https://cloud.example/nextcloud */
    private val serverUrl: String,
    private val loginName: String,
    private val password: () -> String?,
    private val userId: String,
    private val userAgent: String
) {

    fun ownCloudClient(): OwnCloudClient {
        OwnCloudClientManagerFactory.setUserAgent(userAgent)
        val client = OwnCloudClientFactory.createOwnCloudClient(Uri.parse(serverUrl), context, true)
        client.credentials = OwnCloudCredentialsFactory.newBasicCredentials(loginName, password().orEmpty())
        // Not inside client.apply {}: there userId would be the client's own, still unset
        client.setUserId(userId)
        return client
    }
}
