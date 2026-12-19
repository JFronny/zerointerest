@file:Suppress("ktlint:standard:filename")

package dev.jfronny.zerointerest

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import de.connect2x.lognity.api.backend.Backend
import dev.jfronny.zerointerest.ui.App
import dev.jfronny.zerointerest.ui.LoadingScreenExtras
import dev.jfronny.zerointerest.util.KoinLogWrangler
import dev.jfronny.zerointerest.util.LognityWrangler
import dev.jfronny.zerointerest.util.rememberNavigator
import js.string.JsStrings.toKotlinString
import org.koin.compose.KoinApplication
import org.koin.dsl.koinConfiguration
import org.koin.dsl.module
import web.console.console
import web.history.history
import web.url.URLSearchParams
import web.window.window

@OptIn(ExperimentalWasmJsInterop::class)
@JsModule("@js-joda/timezone")
external object JsJodaTimeZoneModule

private val jsJodaTz = JsJodaTimeZoneModule

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
fun main() {
    val params = URLSearchParams(window.location.search)
    val initialHash = window.location.hash

    operator fun URLSearchParams.get(name: String): String? = get(name.toJsString())?.toKotlinString()

    if (params.size != 0) {
        console.log("Received parameters:")
        params.forEach { value, key ->
            console.log("${key.toKotlinString()}: ${value.toKotlinString()}".toJsString())
        }
        // Clear URL parameters after reading while preserving the current route hash.
        history.replaceState(null, "", window.location.pathname + initialHash)
    }

    Backend.set(LognityWrangler)
    ComposeViewport {
        KoinApplication(
            configuration = koinConfiguration(declaration = {
                logger(KoinLogWrangler)
                modules(
                    createAppModule(),
                    module {
                        single {
                            LoadingScreenExtras(
                                homeserver = params["homeserver"],
                                idpId = params["idpId"],
                                loginToken = params["loginToken"],
                            )
                        }
                    },
                )
            }),
            content = {
                val navHelper = rememberNavigator()
                BrowserNavigation(navHelper, initialHash)
                App(navHelper = navHelper)
            },
        )
    }
}
