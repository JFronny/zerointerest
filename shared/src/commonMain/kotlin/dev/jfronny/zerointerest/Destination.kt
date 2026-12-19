package dev.jfronny.zerointerest

import androidx.navigation3.runtime.NavKey
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.RoomId
import kotlinx.serialization.Serializable

@Serializable
sealed class Destination : NavKey {
    @Serializable data object LoadingScreen : Destination()

    @Serializable data object SelectHomeserver : Destination()

    @Serializable data class SelectLoginMethod(val homeserver: String) : Destination()

    @Serializable data object PickRoom : Destination()

    @Serializable data class Room(val roomId: RoomId) : Destination() {
        @Serializable sealed class RoomDestination : NavKey {
            @Serializable object Balance : RoomDestination()

            @Serializable data object Transactions : RoomDestination()
        }
    }

    @Serializable data class CreateTransaction(val roomId: RoomId, val templateId: String? = null) : Destination()

    @Serializable data class TransactionDetails(val roomId: RoomId, val transactionId: EventId) : Destination()

    @Serializable data object Settings : Destination()

    @Serializable data class Settle(val roomId: RoomId) : Destination()
}
