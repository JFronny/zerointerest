package dev.jfronny.zerointerest.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.jfronny.zerointerest.Destination

class Navigator(
    val state: NavigationState,
) {
    val stack get() = state.rootBackStack

    fun navigate(route: Destination) {
        state.rootBackStack.add(route)
    }

    fun goBack() {
        state.rootBackStack.removeLastOrNull()
    }

    fun replaceStack(routes: List<Destination>) {
        if (state.rootBackStack.toList() == routes) return
        state.rootBackStack.clear()
        state.rootBackStack.addAll(routes)
    }

    fun setRoomTab(route: Destination.Room.RoomDestination) {
        if (state.roomBackStack.size == 1 && state.roomBackStack.firstOrNull() == route) return
        state.roomBackStack.clear()
        state.roomBackStack.add(route)
    }

    fun requestDeepLink(destination: Destination, roomTab: Destination.Room.RoomDestination? = null) {
        state.pendingDeepLink = DecodedDestination(destination, roomTab)
    }

    fun consumePendingDeepLink(): DecodedDestination? {
        val pending = state.pendingDeepLink
        state.pendingDeepLink = null
        return pending
    }

    fun clearPendingDeepLink() {
        state.pendingDeepLink = null
    }

    class Room(val main: Navigator) {
        val stack get() = main.state.roomBackStack

        fun navigateTab(route: Destination.Room.RoomDestination) {
            main.setRoomTab(route)
        }

        @Composable
        fun roomIs(): ((route: Destination.Room.RoomDestination) -> Boolean) {
            return { route -> main.state.roomBackStack.last() == route }
        }
    }
}

@Composable
fun rememberNavigator(startRoute: Destination = Destination.LoadingScreen): Navigator {
    val mainNavController = rememberNavigationState(startRoute = startRoute)
    return remember(mainNavController) {
        Navigator(mainNavController)
    }
}

@Composable
fun Navigator.room(): Navigator.Room = remember(this) {
    Navigator.Room(this)
}
