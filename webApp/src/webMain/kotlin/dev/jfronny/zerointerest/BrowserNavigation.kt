@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.jfronny.zerointerest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import dev.jfronny.zerointerest.util.DecodedDestination
import dev.jfronny.zerointerest.util.DestinationRouteCodec
import dev.jfronny.zerointerest.util.Navigator
import js.string.JsStrings.toKotlinString
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.toJsString
import kotlin.js.unsafeCast
import kotlinx.coroutines.flow.distinctUntilChanged
import web.console.console
import web.events.EventHandler
import web.history.history
import web.window.window

@Composable
fun BrowserNavigation(navHelper: Navigator, initialHash: String) {
    val controller = remember(navHelper) { BrowserNavigationController(navHelper) }
    val initialDestination = remember(navHelper, initialHash) {
        DestinationRouteCodec.decode(initialHash)
    }
    remember(controller, initialDestination) {
        if (
            initialDestination != null &&
            requiresAuthentication(initialDestination.destination) &&
            isAuthenticationPending(navHelper)
        ) {
            navHelper.requestDeepLink(initialDestination.destination, initialDestination.roomTab)
        }
    }

    LaunchedEffect(controller, initialDestination) {
        if (initialDestination != null && !isAuthenticationPending(navHelper)) {
            controller.openDeepLink(initialDestination)
        }
        snapshotFlow {
            val root = navHelper.state.rootBackStack.toList()
            val roomTab = navHelper.state.roomBackStack.lastOrNull()
                ?: Destination.Room.RoomDestination.Balance
            root to roomTab
        }
            .distinctUntilChanged()
            .collect { [root, roomTab] ->
                controller.syncHistory(root, roomTab)
            }
    }

    DisposableEffect(controller) {
        val previousPopState = window.onpopstate
        val previousHashChange = window.onhashchange
        val handleLocationChange: () -> Unit = { controller.handleLocationChange() }
        window.onpopstate = EventHandler(handleLocationChange)
        window.onhashchange = EventHandler(handleLocationChange)
        onDispose {
            window.onpopstate = previousPopState
            window.onhashchange = previousHashChange
        }
    }
}

private class BrowserNavigationController(
    private val navHelper: Navigator,
) {
    private var hasSyncedHistory = false

    fun openDeepLink(decoded: DecodedDestination) {
        val currentTop = navHelper.state.rootBackStack.lastOrNull()
        if (currentTop != decoded.destination) {
            navHelper.navigate(decoded.destination)
        }
        val roomTab = decoded.roomTab
        if (decoded.destination is Destination.Room && roomTab != null) {
            navHelper.setRoomTab(roomTab)
        }
    }

    fun handleLocationChange() {
        val savedState = readHistoryState()
        val savedEntries = savedState?.let(::parseHistoryState)
        if (savedEntries != null) {
            val target = savedEntries.lastOrNull() ?: return
            if (isAuthenticationPending(navHelper) && requiresAuthentication(target.destination)) {
                navHelper.requestDeepLink(target.destination, target.roomTab)
                return
            }
            navHelper.clearPendingDeepLink()
            restoreHistoryState(savedEntries)
            return
        }
        if (!savedState.isNullOrBlank()) {
            console.warn("Unable to restore history entry: $savedState".toJsString())
        }

        val hash = window.location.hash
        if (hash.isBlank()) return
        val decoded = DestinationRouteCodec.decode(hash)
        if (decoded == null) {
            console.warn("Unable to parse navigation route: $hash".toJsString())
            return
        }
        if (isAuthenticationPending(navHelper) && requiresAuthentication(decoded.destination)) {
            navHelper.requestDeepLink(decoded.destination, decoded.roomTab)
        } else {
            navHelper.clearPendingDeepLink()
            openDeepLink(decoded)
        }
    }

    fun syncHistory(
        root: List<Destination>,
        roomTab: Destination.Room.RoomDestination,
    ) {
        val top = root.lastOrNull() ?: return
        if (top == Destination.LoadingScreen) return
        if (navHelper.state.pendingDeepLink != null) return

        val entries = root.filterNot { it == Destination.LoadingScreen }
        if (entries.isEmpty()) return
        val encodedEntries = entries.map { destination ->
            DestinationRouteCodec.encode(
                destination = destination,
                roomTab = if (destination is Destination.Room) roomTab else null,
            )
        }
        val stackState = encodedEntries.joinToString("\n")
        val currentRoute = encodedEntries.last()
        val appAddress = window.location.origin + window.location.pathname
        val targetUrl = appAddress + currentRoute
        val currentState = readHistoryState()
        val currentStateIsValid = currentState != null && parseHistoryState(currentState) != null

        when {
            !hasSyncedHistory -> history.replaceState(stackState.toJsString(), "", targetUrl)

            !currentStateIsValid -> history.replaceState(stackState.toJsString(), "", targetUrl)

            currentState == stackState -> {
                if (window.location.hash != currentRoute) {
                    history.replaceState(stackState.toJsString(), "", targetUrl)
                }
            }

            else -> history.pushState(stackState.toJsString(), "", targetUrl)
        }
        hasSyncedHistory = true
    }

    private fun restoreHistoryState(entries: List<DecodedDestination>) {
        val destinations = entries.map { it.destination }
        val roomTab = entries.lastOrNull { it.destination is Destination.Room }?.roomTab
            ?: Destination.Room.RoomDestination.Balance
        navHelper.replaceStack(destinations)
        navHelper.setRoomTab(roomTab)
    }
}

private fun isAuthenticationPending(navHelper: Navigator): Boolean = when (navHelper.state.rootBackStack.lastOrNull()) {
    null,
    Destination.LoadingScreen,
    Destination.SelectHomeserver,
    is Destination.SelectLoginMethod,
    -> true

    else -> false
}

private fun requiresAuthentication(destination: Destination): Boolean = when (destination) {
    Destination.LoadingScreen,
    Destination.SelectHomeserver,
    is Destination.SelectLoginMethod,
    -> false

    else -> true
}

private fun parseHistoryState(state: String): List<DecodedDestination>? {
    if (state.isBlank()) return null
    val entries = state.split('\n').map { entry ->
        DestinationRouteCodec.decode(entry) ?: return null
    }
    return entries.takeIf { it.isNotEmpty() }
}

private fun readHistoryState(): String? = history.state?.let {
    runCatching { it.unsafeCast<JsString>().toKotlinString() }.getOrNull()
}
