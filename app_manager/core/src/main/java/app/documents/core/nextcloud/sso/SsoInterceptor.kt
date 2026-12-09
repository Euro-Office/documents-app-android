package app.documents.core.nextcloud.sso

import com.nextcloud.android.sso.QueryParam
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.android.sso.exceptions.NextcloudFilesAppAccountNotFoundException
import com.nextcloud.android.sso.exceptions.NextcloudHttpRequestFailedException
import com.nextcloud.android.sso.exceptions.TokenMismatchException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.sink
import okio.source

/**
 * Sends this client's requests to the Nextcloud through the Files app instead of the network, for
 * accounts signed in through it (single sign-on): the Files app adds the authentication. It must
 * be the client's last interceptor.
 *
 * The Files app runs GET, HEAD, POST, PUT, PATCH, DELETE, MOVE, MKCOL and PROPFIND (always with
 * depth 1, which for a file is the same as depth 0), and no other methods: those get 405 here.
 */
class SsoInterceptor(
    /** The server with scheme and base path, as the Files app has it */
    serverUrl: String,
    private val call: SsoCall,
    private val cacheDir: File? = null
) : Interceptor {

    companion object {
        private val SUPPORTED = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "MOVE", "MKCOL", "PROPFIND")

        // Set by the Files app or by this class, or not to be forwarded
        private val DROPPED_HEADERS = setOf(
            "authorization", "ocs-apirequest", "host", "content-length", "depth", "destination", "overwrite", "cookie"
        )

        private const val HTTP_MULTI_STATUS = 207
        private const val HTTP_METHOD_NOT_ALLOWED = 405
    }

    private val basePath = serverUrl.toHttpUrl().encodedPath.trimEnd('/')

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method !in SUPPORTED) {
            return response(request, HTTP_METHOD_NOT_ALLOWED, "${request.method} is not possible through the Files app")
        }
        var bodyFile: File? = null
        try {
            val builder = NextcloudRequest.Builder()
                .setMethod(request.method)
                .setUrl(request.url.encodedPath.removePrefix(basePath).ifEmpty { "/" })
                .setParameter(request.url.queryParameterNames.flatMap { name ->
                    request.url.queryParameterValues(name).map { QueryParam(name, it.orEmpty()) }
                })
                .setHeader(forwardedHeaders(request))
            request.header("Destination")?.let {
                builder.setAdditionalParameter(NextcloudRequest.ADDITIONAL_PARAMETER_MOVE_DESTINATION, it)
                builder.setAdditionalParameter(
                    NextcloudRequest.ADDITIONAL_PARAMETER_MOVE_OVERWRITE,
                    (request.header("Overwrite") != "F").toString()
                )
            }
            request.body?.let { body ->
                if (request.method == "PROPFIND") {
                    // The Files app takes a PROPFIND body only as text
                    builder.setRequestBody(okio.Buffer().also(body::writeTo).readUtf8())
                } else {
                    // Streamed from a file: documents can be large
                    val file = File.createTempFile("sso-request", null, cacheDir).also { bodyFile = it }
                    file.sink().buffer().use(body::writeTo)
                    builder.setRequestBodyAsStream(file.inputStream())
                }
            }
            val result = call.execute(builder.build())
            val headers = Headers.Builder().apply {
                result.plainHeaders.orEmpty().forEach { header -> addUnsafeNonAscii(header.name, header.value) }
            }.build()
            val code = when (request.method) {
                "PROPFIND" -> HTTP_MULTI_STATUS
                "MKCOL" -> HttpURLConnection.HTTP_CREATED
                else -> HttpURLConnection.HTTP_OK
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .headers(headers)
                .body(result.body.source().buffer().asResponseBody(headers["Content-Type"]?.toMediaTypeOrNull()))
                .build()
        } catch (e: NextcloudHttpRequestFailedException) {
            return response(request, e.statusCode, e.cause?.cause?.message.orEmpty())
        } catch (e: TokenMismatchException) {
            return response(request, HttpURLConnection.HTTP_UNAUTHORIZED, e.message.orEmpty())
        } catch (e: NextcloudFilesAppAccountNotFoundException) {
            return response(request, HttpURLConnection.HTTP_UNAUTHORIZED, e.message.orEmpty())
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Through the Nextcloud Files app: ${e.message}", e)
        } finally {
            bodyFile?.delete()
        }
    }

    internal fun forwardedHeaders(request: Request): Map<String, List<String>> {
        return request.headers.names()
            .filter { it.lowercase() !in DROPPED_HEADERS }
            .filterNot { request.method == "PROPFIND" && it.equals("Content-Type", ignoreCase = true) }
            .associateWith { request.headers.values(it) }
    }

    private fun response(request: Request, code: Int, message: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .body(message.toResponseBody())
            .build()
    }
}
