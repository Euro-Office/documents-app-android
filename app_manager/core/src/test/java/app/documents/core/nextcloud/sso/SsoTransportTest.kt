package app.documents.core.nextcloud.sso

import android.net.Uri
import io.mockk.every
import io.mockk.mockkStatic
import java.net.URLDecoder
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SsoTransportTest {

    companion object {
        /** The library's parser decodes paths with Android's Uri */
        @BeforeClass
        @JvmStatic
        fun mockUri() {
            mockkStatic(Uri::class)
            every { Uri.decode(any()) } answers { URLDecoder.decode(firstArg<String>().replace("+", "%2B"), "UTF-8") }
        }
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val multiStatus = """
        <?xml version="1.0"?>
        <d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns">
          <d:response>
            <d:href>/nc/remote.php/dav/files/jane/My%20Docs/</d:href>
            <d:propstat><d:prop>
              <d:getetag>"f1"</d:getetag><d:resourcetype><d:collection/></d:resourcetype>
              <oc:fileid>10</oc:fileid><oc:permissions>RGDNVCK</oc:permissions>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
          </d:response>
          <d:response>
            <d:href>/nc/remote.php/dav/files/jane/My%20Docs/Report.docx</d:href>
            <d:propstat><d:prop>
              <d:getetag>"e1"</d:getetag><d:resourcetype/><d:getcontentlength>1234</d:getcontentlength>
              <d:getcontenttype>application/vnd.openxmlformats-officedocument.wordprocessingml.document</d:getcontenttype>
              <oc:fileid>11</oc:fileid><oc:permissions>RGDNVW</oc:permissions><nc:has-preview>true</nc:has-preview>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
          </d:response>
        </d:multistatus>
    """.trimIndent()

    private val requests = mutableListOf<Request>()
    private var answer: (Request) -> Response = { request -> response(request, 207, multiStatus) }

    private val transport = SsoTransport(
        client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> chain.request().also { requests += it }.let(answer) })
            .build(),
        serverUrl = "https://cloud.example/nc",
        userId = "jane"
    )

    private fun response(request: Request, code: Int, body: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
        .body(body.toResponseBody("application/xml".toMediaType()))
        .build()

    @Test
    fun `the PROPFIND asks for Nextcloud's properties`() {
        assertTrue("oc:fileid" in SsoTransport.propfindBody || "fileid" in SsoTransport.propfindBody)
        assertTrue("permissions" in SsoTransport.propfindBody)
    }

    @Test
    fun `folders are read with the library's parser`() {
        val files = transport.readFolder("/My Docs/")

        assertEquals("https://cloud.example/nc/remote.php/dav/files/jane/My%20Docs/", requests.single().url.toString())
        assertEquals("PROPFIND", requests.single().method)
        assertEquals("1", requests.single().header("Depth"))
        assertEquals(listOf("/My Docs/", "/My Docs/Report.docx"), files.map { it.remotePath })
        val report = files[1]
        assertEquals(11L, report.localId)
        assertEquals("e1", report.etag)
        assertEquals("RGDNVW", report.permissions)
        assertEquals(1234L, report.length)
        assertTrue(report.isHasPreview)
    }

    @Test
    fun `uploads check the ETag and report a changed file`() {
        val local = temporaryFolder.newFile("Report.docx").apply { writeText("new") }
        answer = { request -> response(request, 201, "") }
        assertTrue(transport.upload(local, "/My Docs/Report.docx", "e1") {})
        assertEquals("\"e1\"", requests.last().header("If-Match"))
        assertEquals("PUT", requests.last().method)

        answer = { request -> response(request, 412, "") }
        assertFalse(transport.upload(local, "/My Docs/Report.docx", "e1") {})
    }

    @Test
    fun `no locks through the Files app`() {
        assertFalse(transport.canLock)
        assertEquals(null, transport.previewServerUrl)
    }

    @Test
    fun `the server's colour comes from its capabilities`() {
        answer = { request ->
            response(request, 200, """{"ocs":{"data":{"capabilities":{"theming":{"color":"#4A7A2C","name":"Cloud"}}}}}""")
        }
        assertEquals("#4A7A2C", transport.themeColor())
        assertEquals(
            "https://cloud.example/nc/ocs/v2.php/cloud/capabilities?format=json",
            requests.single().url.toString()
        )

        answer = { request -> response(request, 200, """{"ocs":{"data":{"capabilities":{}}}}""") }
        assertEquals(null, transport.themeColor())
        answer = { request -> response(request, 503, "") }
        assertEquals(null, transport.themeColor())
    }
}
