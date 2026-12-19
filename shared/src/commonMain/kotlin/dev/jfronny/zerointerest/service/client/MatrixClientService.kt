package dev.jfronny.zerointerest.service.client

import de.connect2x.trixnity.client.CryptoDriverModule
import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.MatrixClientConfiguration
import de.connect2x.trixnity.client.create
import de.connect2x.trixnity.client.cryptodriver.vodozemac.vodozemac
import de.connect2x.trixnity.clientserverapi.client.ClassicMatrixClientAuthProviderData
import de.connect2x.trixnity.clientserverapi.client.MatrixClientAuthProviderData
import de.connect2x.trixnity.clientserverapi.client.MatrixClientServerApiClientFactory
import de.connect2x.trixnity.clientserverapi.client.classicLoginWith
import de.connect2x.trixnity.clientserverapi.client.classicLoginWithPassword
import de.connect2x.trixnity.clientserverapi.client.classicLoginWithToken
import de.connect2x.trixnity.clientserverapi.model.authentication.IdentifierType
import de.connect2x.trixnity.clientserverapi.model.authentication.LoginType
import dev.jfronny.zerointerest.Platform
import dev.jfronny.zerointerest.SuspendLazy
import dev.jfronny.zerointerest.createAppMatrixModule
import dev.jfronny.zerointerest.service.SsoLoginHandler
import dev.jfronny.zerointerest.ui.appName
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

private val log = KotlinLogging.logger {}

class MatrixClientService(
    private val platform: Platform,
    private val ssoLoginHandler: SsoLoginHandler,
) : ZiClientProvider {
    private val flow: MutableStateFlow<MatrixZiClient?> = MutableStateFlow(null)
    val ziClient: StateFlow<MatrixZiClient?> = flow.asStateFlow()
    val client: Flow<MatrixClient?> = flow.map { it?.client }

    fun getMatrixClient(): MatrixClient {
        return flow.value?.client ?: throw IllegalStateException("MatrixClient not initialized")
    }

    override fun get(): MatrixZiClient {
        return flow.value ?: throw IllegalStateException("MatrixClient not initialized")
    }

    private val repositoriesModule = SuspendLazy { platform.getRepositoriesModule() }
    private val mediaStoreModule = SuspendLazy { platform.getMediaStoreModule() }

    /**
     * Get available login types for a homeserver.
     */
    suspend fun getLoginTypes(homeserver: Url): List<LoginType> {
        val apiClient = (object : MatrixClientServerApiClientFactory {}).create(
            baseUrl = homeserver,
            httpClientEngine = platform.getHttpClientEngine(),
        )
        return apiClient.use { api ->
            api.authentication.getLoginTypes().getOrThrow().toList()
        }
    }

    suspend fun restore() {
        if (flow.value != null) return
        replaceClient(Result.success(null))
    }

    suspend fun loginWithPassword(homeserver: Url, username: String, password: String) = replaceClient(
        MatrixClientAuthProviderData.classicLoginWithPassword(
            baseUrl = homeserver,
            httpClientEngine = platform.getHttpClientEngine(),
            initialDeviceDisplayName = "ZeroInterest ${platform.name}",
            identifier = IdentifierType.User(username),
            password = password,
        ),
    )

    suspend fun loginWithToken(homeserver: Url, token: String) = replaceClient(
        MatrixClientAuthProviderData.classicLoginWithToken(
            baseUrl = homeserver,
            httpClientEngine = platform.getHttpClientEngine(),
            initialDeviceDisplayName = "ZeroInterest ${platform.name}",
            token = token,
        ),
    )

    /**
     * Perform SSO login flow.
     * Opens a browser/webview for the user to authenticate, then completes login with the token.
     */
    suspend fun loginWithSso(homeserver: Url, idpId: String? = null, loginToken: String? = null) = replaceClient(
        MatrixClientAuthProviderData.classicLoginWith(
            baseUrl = homeserver,
            httpClientEngine = platform.getHttpClientEngine(),
        ) { api ->
            val loginToken = loginToken ?: run {
                // Get SSO URL with redirect
                val ssoUrl = api.authentication.getSsoUrl(
                    redirectUrl = ssoLoginHandler.getCallbackUrl(homeserver, idpId),
                    idpId = idpId,
                )

                // Perform SSO login flow and get the login token
                val callbackResult = ssoLoginHandler.performSsoLogin(homeserver, idpId, ssoUrl)

                callbackResult.loginToken
            }

            // Use the token to login
            api.authentication.login(
                token = loginToken,
                type = LoginType.Token(),
                initialDeviceDisplayName = "ZeroInterest ${platform.name}",
            ).getOrThrow().let { login ->
                ClassicMatrixClientAuthProviderData(
                    baseUrl = homeserver,
                    accessToken = login.accessToken,
                    accessTokenExpiresInMs = login.accessTokenExpiresInMs,
                    refreshToken = login.refreshToken,
                )
            }
        },
    )

    suspend fun logout() {
        flow.value?.client?.logout()
        close()
    }

    /**
     * Starts the new client before swapping it in, so a failed login or sync startup keeps the current session alive.
     */
    private suspend fun replaceClient(authProviderData: Result<MatrixClientAuthProviderData?>) {
        val newClient = MatrixClient.create(
            repositoriesModule = repositoriesModule.get(),
            mediaStoreModule = mediaStoreModule.get(),
            cryptoDriverModule = CryptoDriverModule.vodozemac(),
            configuration = configuration,
            authProviderData = authProviderData.getOrThrow(),
        ).getOrThrow().let(::MatrixZiClient)

        try {
            newClient.client.startSync()
        } catch (t: Throwable) {
            try {
                newClient.client.closeSuspending()
            } catch (_: Exception) {
                // Preserve the original startup failure.
            }
            throw t
        }

        val oldClient = flow.value
        flow.value = newClient
        oldClient?.let { closeClient(it) }
    }

    private suspend fun closeClient(client: MatrixZiClient) {
        try {
            client.client.stopSync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn(e) { "Failed to stop sync for previous client" }
        }
        try {
            client.client.closeSuspending()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn(e) { "Failed to close previous client" }
        }
    }

    private suspend fun close() {
        flow.value?.let { closeClient(it) }
        flow.value = null
    }

    private val configuration: MatrixClientConfiguration.() -> Unit = {
        name = appName
        httpClientEngine = platform.getHttpClientEngine()
        modulesFactories += ::createAppMatrixModule
    }

    val loggedIn get() = flow.value != null
}
