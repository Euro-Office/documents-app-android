package app.documents.core.network.login

import app.documents.core.model.login.response.NextcloudAppPasswordResponse
import app.documents.core.model.login.response.NextcloudLoginFlowResponse
import app.documents.core.model.login.response.NextcloudStatusResponse
import app.documents.core.model.login.response.NextcloudUserResponse
import app.documents.core.network.HEADER_AUTHORIZATION
import app.documents.core.network.VALUE_CONTENT_TYPE
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Url
import java.net.HttpURLConnection

/** Nextcloud's Login Flow v2 (https://docs.nextcloud.com/server/latest/developer_manual/client_apis/LoginFlow/) */
interface NextcloudLoginDataSource {

    suspend fun status(serverUrl: String): NextcloudStatusResponse

    suspend fun startLoginFlow(serverUrl: String): NextcloudLoginFlowResponse

    /** null while the user has not logged in yet */
    suspend fun pollLoginFlow(endpoint: String, token: String): NextcloudAppPasswordResponse?

    suspend fun user(serverUrl: String, credentials: String): NextcloudUserResponse
}

private interface NextcloudLoginApi {

    @GET
    suspend fun status(@Url url: String): NextcloudStatusResponse

    @POST
    suspend fun startLoginFlow(@Url url: String): NextcloudLoginFlowResponse

    @FormUrlEncoded
    @POST
    suspend fun pollLoginFlow(
        @Url url: String,
        @Field("token") token: String
    ): Response<NextcloudAppPasswordResponse>

    @Headers("OCS-APIRequest: true")
    @GET
    suspend fun user(
        @Url url: String,
        @Header(HEADER_AUTHORIZATION) credentials: String
    ): NextcloudUserResponse
}

internal class NextcloudLoginDataSourceImpl(json: Json, okHttpClient: OkHttpClient) : NextcloudLoginDataSource {

    private val api: NextcloudLoginApi = Retrofit.Builder()
        .client(okHttpClient)
        .baseUrl("http://stub")
        .addConverterFactory(json.asConverterFactory(VALUE_CONTENT_TYPE.toMediaType()))
        .build()
        .create(NextcloudLoginApi::class.java)

    override suspend fun status(serverUrl: String): NextcloudStatusResponse {
        return api.status(serverUrl.removeSuffix("/") + "/status.php")
    }

    override suspend fun startLoginFlow(serverUrl: String): NextcloudLoginFlowResponse {
        return api.startLoginFlow(serverUrl.removeSuffix("/") + "/index.php/login/v2")
    }

    override suspend fun pollLoginFlow(endpoint: String, token: String): NextcloudAppPasswordResponse? {
        val response = api.pollLoginFlow(endpoint, token)
        return when {
            response.isSuccessful -> response.body()
            response.code() == HttpURLConnection.HTTP_NOT_FOUND -> null
            else -> throw HttpException(response)
        }
    }

    override suspend fun user(serverUrl: String, credentials: String): NextcloudUserResponse {
        return api.user(serverUrl.removeSuffix("/") + "/ocs/v2.php/cloud/user?format=json", credentials)
    }
}
