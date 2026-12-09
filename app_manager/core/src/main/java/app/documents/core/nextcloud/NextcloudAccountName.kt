package app.documents.core.nextcloud

import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.WebdavProvider
import java.util.Locale

/**
 * Account names as the Nextcloud apps exchange them (e.g. Files' "Open in" another app):
 * `user@host[:port][/path]`, without the scheme. [CloudAccount.accountName] has this form for Nextcloud accounts.
 */
object NextcloudAccountName {

    private const val INDEX_PHP = "/index.php"

    /** Our Nextcloud account that [accountName] names: same server, and the same login name or user ID */
    fun find(accountName: String, accounts: List<CloudAccount>): CloudAccount? {
        val user = accountName.substringBeforeLast('@', "")
        val server = comparableServer(accountName.substringAfterLast('@', ""))
        if (user.isEmpty() || server.isEmpty()) return null
        return accounts.find { account ->
            val provider = account.portal.provider as? PortalProvider.Webdav ?: return@find false
            provider.provider == WebdavProvider.NextCloud &&
                comparableServer(account.portal.url) == server &&
                (user.equals(account.login, ignoreCase = true) || user.equals(userId(provider), ignoreCase = true))
        }
    }

    /** The user ID the account's WebDAV path ends with: it may differ from the login name */
    private fun userId(provider: PortalProvider.Webdav): String =
        provider.path.substringAfter(WebdavProvider.DEFAULT_NEXT_CLOUD_PATH, "").trim('/')

    /** The server as host[:port][/path], lower-case host, no scheme, no trailing slash or index.php */
    internal fun comparableServer(server: String): String {
        val withoutScheme = server.substringAfter("://").trimEnd('/').removeSuffix(INDEX_PHP).trimEnd('/')
        val authority = withoutScheme.substringBefore('/')
        return authority.lowercase(Locale.ROOT).trimEnd('.') + withoutScheme.removePrefix(authority)
    }
}
