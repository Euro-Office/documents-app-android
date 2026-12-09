package app.documents.core.nextcloud.sso

import android.content.Context
import android.util.Log
import com.google.gson.GsonBuilder
import com.nextcloud.android.sso.AccountImporter
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.android.sso.api.NextcloudAPI
import com.nextcloud.android.sso.api.Response
import java.util.concurrent.ConcurrentHashMap

/** Sends a request through the Files app; blocks, so never on the main thread */
fun interface SsoCall {
    fun execute(request: NextcloudRequest): Response
}

/**
 * The connections to the Files app, one per account it shares with this app, opened on first use
 * and kept for the process: the app's components are created per screen, the connection is not.
 */
object SsoApis {

    private const val TAG = "SsoApis"

    private val apis = ConcurrentHashMap<String, NextcloudAPI>()

    fun call(context: Context, accountName: String): SsoCall = SsoCall { request ->
        api(context.applicationContext, accountName).performNetworkRequestV2(request)
    }

    /** After the account was removed, or the Files app gave it a new token */
    fun close(accountName: String) {
        apis.remove(accountName)?.close()
    }

    private fun api(context: Context, accountName: String): NextcloudAPI = apis.getOrPut(accountName) {
        val account = AccountImporter.getSingleSignOnAccount(context, accountName)
        NextcloudAPI(context, account, GsonBuilder().create(), object : NextcloudAPI.ApiConnectedListener {
            override fun onError(e: Exception) {
                Log.w(TAG, "No connection to the Files app for $accountName", e)
                apis.remove(accountName)
            }
        })
    }
}
