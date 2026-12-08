package app.documents.core.model.login.response

import kotlinx.serialization.Serializable

/** status.php of a Nextcloud server */
@Serializable
data class NextcloudStatusResponse(
    val installed: Boolean = false,
    val maintenance: Boolean = false,
    val version: String = "",
    val productname: String = ""
)

/** The start of Login Flow v2: the page the user logs in on and where to poll for the result */
@Serializable
data class NextcloudLoginFlowResponse(
    val poll: Poll,
    val login: String
) {

    @Serializable
    data class Poll(val token: String, val endpoint: String)
}

/** The result of Login Flow v2: an app password for this device */
@Serializable
data class NextcloudAppPasswordResponse(
    val server: String,
    val loginName: String,
    val appPassword: String
)

/** OCS /cloud/user: the user ID names the user's WebDAV folder, the login name may differ */
@Serializable
data class NextcloudUserResponse(val ocs: Ocs) {

    @Serializable
    data class Ocs(val data: Data)

    @Serializable
    data class Data(
        val id: String,
        val displayname: String? = null,
        val email: String? = null
    )
}
