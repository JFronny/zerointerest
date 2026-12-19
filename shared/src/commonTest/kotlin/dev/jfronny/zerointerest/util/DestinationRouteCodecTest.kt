package dev.jfronny.zerointerest.util

import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.RoomId
import dev.jfronny.zerointerest.Destination
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class DestinationRouteCodecTest : FunSpec({
    fun roundTrip(
        destination: Destination,
        expectedRoute: String,
        roomTab: Destination.Room.RoomDestination? = null,
    ) {
        val encoded = DestinationRouteCodec.encode(destination, roomTab)
        encoded shouldBe expectedRoute
        val decoded = DestinationRouteCodec.decode(encoded)
        decoded shouldBe DecodedDestination(destination, roomTab)
    }

    test("derives readable routes for all destinations") {
        roundTrip(Destination.LoadingScreen, "#/loading-screen")
        roundTrip(Destination.SelectHomeserver, "#/select-homeserver")
        roundTrip(
            Destination.SelectLoginMethod("https://matrix.example.org"),
            "#/select-login-method/https%3A%2F%2Fmatrix.example.org",
        )
        roundTrip(Destination.PickRoom, "#/pick-room")
        roundTrip(
            Destination.Room(RoomId("!abc:example.org")),
            "#/room/!abc%3Aexample.org/balance",
            Destination.Room.RoomDestination.Balance,
        )
        roundTrip(
            Destination.Room(RoomId("!abc:example.org")),
            "#/room/!abc%3Aexample.org/transactions",
            Destination.Room.RoomDestination.Transactions,
        )
        roundTrip(
            Destination.CreateTransaction(RoomId("!abc:example.org")),
            "#/create-transaction/!abc%3Aexample.org",
        )
        roundTrip(
            Destination.CreateTransaction(RoomId("!abc:example.org"), "template/id with spaces"),
            "#/create-transaction/!abc%3Aexample.org?templateId=template%2Fid%20with%20spaces",
        )
        roundTrip(
            Destination.TransactionDetails(RoomId("!abc:example.org"), EventId("\$event/with:special!?")),
            "#/transaction-details/!abc%3Aexample.org/%24event%2Fwith%3Aspecial!%3F",
        )
        roundTrip(Destination.Settings, "#/settings")
        roundTrip(
            Destination.Settle(RoomId("!abc:example.org")),
            "#/settle/!abc%3Aexample.org",
        )
    }

    test("room tab defaults to balance when omitted") {
        val decoded = DestinationRouteCodec.decode("#/room/!abc%3Aexample.org")
        decoded shouldBe DecodedDestination(
            Destination.Room(RoomId("!abc:example.org")),
            Destination.Room.RoomDestination.Balance,
        )
    }

    test("decodes room tabs and accepts routes without hash or slash prefix") {
        DestinationRouteCodec.decode("#/room/!abc%3Aexample.org/transactions") shouldBe DecodedDestination(
            Destination.Room(RoomId("!abc:example.org")),
            Destination.Room.RoomDestination.Transactions,
        )
        DestinationRouteCodec.decode("room/!abc%3Aexample.org/balance") shouldBe DecodedDestination(
            Destination.Room(RoomId("!abc:example.org")),
            Destination.Room.RoomDestination.Balance,
        )
    }

    test("decodes percent-encoded values in path and query") {
        val destination = DestinationRouteCodec.decode(
            "#/transaction-details/%21abc%3Aexample.org/%24event%2Fwith%20space?ignored=value",
        )
        destination.shouldBeInstanceOf<DecodedDestination>()
        destination!!.destination shouldBe Destination.TransactionDetails(
            RoomId("!abc:example.org"),
            EventId("\$event/with space"),
        )
        DestinationRouteCodec.decode("#/create-transaction/!abc%3Aexample.org?templateId=a+b") shouldBe
            DecodedDestination(Destination.CreateTransaction(RoomId("!abc:example.org"), "a+b"))
    }

    test("rejects malformed and unknown routes") {
        DestinationRouteCodec.decode("").shouldBeNull()
        DestinationRouteCodec.decode("#/").shouldBeNull()
        DestinationRouteCodec.decode("#/unknown").shouldBeNull()
        DestinationRouteCodec.decode("#/room").shouldBeNull()
        DestinationRouteCodec.decode("#/room/!abc%3Aexample.org/unknown-tab").shouldBeNull()
        DestinationRouteCodec.decode("#/room/!abc%3Aexample.org/transactions/extra").shouldBeNull()
        DestinationRouteCodec.decode("#/create-transaction").shouldBeNull()
        DestinationRouteCodec.decode("#/create-transaction/%ZZ").shouldBeNull()
        DestinationRouteCodec.decode("#/create-transaction/!abc%3Aexample.org?templateId=%ZZ").shouldBeNull()
        DestinationRouteCodec.decode("#/settings/extra").shouldBeNull()
    }
})
