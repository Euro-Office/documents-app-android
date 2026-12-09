package app.documents.core.nextcloud.sso

import android.content.Context
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.android.sso.api.AidlNetworkRequest.PlainHeader
import com.nextcloud.android.sso.api.Response
import com.nextcloud.android.sso.exceptions.NextcloudHttpRequestFailedException
import io.mockk.mockk
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SsoInterceptorTest {

    private val sent = mutableListOf<NextcloudRequest>()
    private var sentBody: String? = null
    private var answer: (NextcloudRequest) -> Response = { Response("hello".byteInputStream(), arrayListOf(PlainHeader("ETag", "\"e2\""))) }

    private val client = OkHttpClient.Builder()
        .addInterceptor(
            SsoInterceptor("https://cloud.example/nc/", { request ->
                sent += request
                sentBody = request.bodyAsStream?.reader()?.readText()
                answer(request)
            })
        )
        .build()

    private fun execute(request: Request) = client.newCall(request).execute()

    @Test
    fun `requests go to the Files app without the server's base path and without authentication`() {
        val response = execute(
            Request.Builder()
                .url("https://cloud.example/nc/ocs/v2.php/apps/eurooffice/config?fileId=7")
                .header("OCS-APIRequest", "true")
                .header("Authorization", "Basic secret")
                .header("Accept", "application/json")
                .build()
        )

        val request = sent.single()
        assertEquals("GET", request.method)
        assertEquals("/ocs/v2.php/apps/eurooffice/config", request.url)
        assertEquals(mapOf("Accept" to listOf("application/json")), request.header)
        assertEquals(200, response.code)
        assertEquals("hello", response.body.string())
        assertEquals("\"e2\"", response.header("ETag"))
    }

    @Test
    fun `PROPFIND sends its body as text and answers multi-status`() {
        val response = execute(
            Request.Builder()
                .url("https://cloud.example/nc/remote.php/dav/files/jane/My%20Docs/")
                .method("PROPFIND", "<propfind/>".toRequestBody("text/xml".toMediaType()))
                .header("Depth", "0")
                .build()
        )

        val request = sent.single()
        assertEquals("/remote.php/dav/files/jane/My%20Docs/", request.url)
        assertEquals("<propfind/>", request.requestBody)
        assertTrue(request.header.isEmpty())
        assertEquals(207, response.code)
    }

    @Test
    fun `uploads stream their body, keeping If-Match`() {
        execute(
            Request.Builder()
                .url("https://cloud.example/nc/remote.php/dav/files/jane/a.docx")
                .put("content".toRequestBody())
                .header("If-Match", "\"e1\"")
                .build()
        )

        assertEquals("content", sentBody)
        assertNull(sent.single().requestBody)
        assertEquals(listOf("\"e1\""), sent.single().header["If-Match"])
    }

    @Test
    fun `MOVE passes its destination as the Files app wants it`() {
        execute(
            Request.Builder()
                .url("https://cloud.example/nc/remote.php/dav/files/jane/a.docx")
                .method("MOVE", null)
                .header("Destination", "https://cloud.example/nc/remote.php/dav/files/jane/b.docx")
                .header("Overwrite", "F")
                .build()
        )

        val request = sent.single()
        assertEquals("https://cloud.example/nc/remote.php/dav/files/jane/b.docx", request.getAdditionalParameter("Destination"))
        assertEquals("false", request.getAdditionalParameter("Overwrite"))
        assertFalse(request.header.containsKey("Destination"))
    }

    @Test
    fun `methods the Files app does not run get 405 without asking it`() {
        val response = execute(
            Request.Builder().url("https://cloud.example/nc/remote.php/dav/files/jane/a.docx").method("COPY", null).build()
        )

        assertEquals(405, response.code)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `the server's error status comes back as the response's`() {
        answer = { throw NextcloudHttpRequestFailedException(mockk<Context>(relaxed = true), 412, null) }

        val response = execute(
            Request.Builder().url("https://cloud.example/nc/remote.php/dav/files/jane/a.docx").put("x".toRequestBody()).build()
        )

        assertEquals(412, response.code)
    }
}
