package de.dasdarki.atoll.account

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Onyx no longer accepts this sign-in: it was ended, the account is gone or disabled. */
class SignedOutException(reason: String) : Exception(reason)

/** Onyx or the sync server could not be reached or asked to wait. The sign-in stays. */
class UnavailableException(reason: String) : Exception(reason)

@Serializable
data class ServerConfig(val issuer: String, @SerialName("client_id") val clientId: String)

data class Tokens(val access: String, val expiresAt: Long, val refresh: String)

@Serializable
data class Profile(val sub: String, val username: String? = null, val picture: String? = null) {
    val name: String get() = username?.takeIf { it.isNotBlank() } ?: sub
}

@Serializable
private data class TokenAnswer(
    @SerialName("access_token") val accessToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
private data class OAuthError(
    val error: String,
    @SerialName("error_description") val description: String? = null,
)

/** The calls to Onyx and the sync server that signing in needs. All of them block. */
class Onyx(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Asks the sync server where to sign in. */
    fun serverConfig(server: String): ServerConfig {
        val (status, body) = send(Request.Builder().url("$server/v1/config").build())
        if (status != 200) throw UnavailableException("the sync server answered $status")
        return json.decodeFromString(body)
    }

    fun exchange(config: ServerConfig, code: String, redirectUri: String, verifier: String): Tokens =
        tokenRequest(
            config,
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "client_id" to config.clientId,
                "code_verifier" to verifier,
            ),
        )

    /** Trades the refresh token for a new pair; the old one is used up by this. */
    fun refresh(config: ServerConfig, refreshToken: String): Tokens = tokenRequest(
        config,
        mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to config.clientId),
    )

    /** Ends the sign-in at Onyx, so the device disappears from the sessions of the account. */
    fun revoke(config: ServerConfig, refreshToken: String) {
        val form = FormBody.Builder().add("token", refreshToken).add("client_id", config.clientId).build()
        send(Request.Builder().url("${config.issuer}/oauth/revoke").post(form).build())
    }

    fun profile(config: ServerConfig, access: String): Profile {
        val request = Request.Builder()
            .url("${config.issuer}/oauth/userinfo")
            .header("Authorization", "Bearer $access")
            .build()
        val (status, body) = send(request)
        if (status != 200) throw UnavailableException("Onyx answered $status")
        return json.decodeFromString(body)
    }

    private fun tokenRequest(config: ServerConfig, form: Map<String, String>): Tokens {
        val body = FormBody.Builder().apply { form.forEach { (name, value) -> add(name, value) } }.build()
        val (status, text) = send(Request.Builder().url("${config.issuer}/oauth/token").post(body).build())
        if (status == 200) {
            val answer = json.decodeFromString<TokenAnswer>(text)
            return Tokens(
                access = answer.accessToken,
                expiresAt = System.currentTimeMillis() + answer.expiresIn * 1000,
                refresh = answer.refreshToken,
            )
        }
        val error = runCatching { json.decodeFromString<OAuthError>(text) }.getOrNull()
        if ((status == 400 || status == 401) &&
            error?.error in listOf("invalid_grant", "invalid_client", "unauthorized_client")
        ) {
            throw SignedOutException(error?.description ?: error?.error.orEmpty())
        }
        throw UnavailableException(error?.description ?: error?.error ?: "Onyx answered $status")
    }

    private fun send(request: Request): Pair<Int, String> = try {
        http.newCall(request).execute().use { response -> response.code to response.body.string() }
    } catch (error: IOException) {
        throw UnavailableException(error.message ?: error.javaClass.simpleName)
    }
}
