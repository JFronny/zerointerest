package dev.jfronny.zerointerest.util

import dev.jfronny.zerointerest.Destination
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

data class DecodedDestination(
    val destination: Destination,
    val roomTab: Destination.Room.RoomDestination? = null,
)

/**
 * Encodes destinations to readable hash routes and back, based on their serialization descriptors.
 *
 * Required fields become path segments in declaration order, optional fields become query parameters,
 * and values are percent-encoded using `encodeURIComponent`-compatible rules. The route name is
 * derived from the destination class name, with a trailing `Screen` stripped and converted to kebab-case.
 */
object DestinationRouteCodec {
    private val json = Json {
        encodeDefaults = false
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    private val destinationSerializer = Destination.serializer()
    private val roomDestinationSerializer = Destination.Room.RoomDestination.serializer()

    private val destinationSubclasses by lazy {
        sealedSubclasses(destinationSerializer.descriptor)
    }
    private val destinationBySerialName by lazy {
        destinationSubclasses.associateBy { it.serialName }
    }
    private val destinationByRouteName by lazy {
        destinationSubclasses.associateBy { routeNameFor(it) }
    }

    private val roomDestinationSubclasses by lazy {
        sealedSubclasses(roomDestinationSerializer.descriptor)
    }
    private val roomDestinationBySerialName by lazy {
        roomDestinationSubclasses.associateBy { it.serialName }
    }
    private val roomDestinationByRouteName by lazy {
        roomDestinationSubclasses.associateBy { routeNameFor(it) }
    }

    private val roomDescriptor by lazy {
        Destination.Room.serializer().descriptor
    }

    fun encode(
        destination: Destination,
        roomTab: Destination.Room.RoomDestination? = null,
    ): String {
        val element = json.encodeToJsonElement(destinationSerializer, destination) as? JsonObject
            ?: error("Expected destination to serialize to a JSON object")
        val type = element["type"]?.let { it as? JsonPrimitive }?.content
            ?: error("Missing polymorphic type discriminator")
        val descriptor = destinationBySerialName[type]
            ?: error("Unknown destination type: $type; known=${destinationBySerialName.keys}")

        val extraSegments = if (isRoom(descriptor)) {
            val tab = roomTab ?: Destination.Room.RoomDestination.Balance
            val tabElement = json.encodeToJsonElement(roomDestinationSerializer, tab) as? JsonObject
                ?: error("Expected room tab to serialize to a JSON object")
            val tabType = tabElement["type"]?.let { it as? JsonPrimitive }?.content
                ?: error("Missing polymorphic type discriminator for room tab")
            val tabDescriptor = roomDestinationBySerialName[tabType]
                ?: error("Unknown room tab type: $tabType")
            listOf(encodeComponent(routeNameFor(tabDescriptor)))
        } else {
            emptyList()
        }

        return encodeRoute(descriptor, element, extraSegments)
    }

    fun decode(fragment: String): DecodedDestination? = try {
        decodeRoute(fragment)
    } catch (_: Exception) {
        null
    }

    private fun decodeRoute(fragment: String): DecodedDestination? {
        val withoutHash = fragment.removePrefix("#").removePrefix("/")
        if (withoutHash.isBlank()) return null

        val queryIndex = withoutHash.indexOf('?')
        val pathPart = if (queryIndex >= 0) withoutHash.substring(0, queryIndex) else withoutHash
        val queryPart = if (queryIndex >= 0) withoutHash.substring(queryIndex + 1) else null

        val segments = pathPart.split('/')
            .filter { it.isNotEmpty() }
            .map { decodeComponent(it) ?: return null }
        if (segments.isEmpty()) return null

        val descriptor = destinationByRouteName[segments.first()] ?: return null
        val query = parseQuery(queryPart)
        var pathIndex = 1

        val destinationObject = buildJsonObject {
            put("type", JsonPrimitive(descriptor.serialName))
            for (i in 0 until descriptor.elementsCount) {
                val fieldName = descriptor.getElementName(i)
                val fieldDescriptor = descriptor.getElementDescriptor(i)
                if (descriptor.isElementOptional(i)) {
                    val value = query[fieldName] ?: continue
                    put(fieldName, parseRouteValue(fieldDescriptor, value))
                } else {
                    if (pathIndex >= segments.size) return null
                    val value = segments[pathIndex++]
                    put(fieldName, parseRouteValue(fieldDescriptor, value))
                }
            }
        }

        var roomTab: Destination.Room.RoomDestination? = null
        if (isRoom(descriptor)) {
            if (pathIndex < segments.size) {
                val tabRouteName = segments[pathIndex++]
                val tabDescriptor = roomDestinationByRouteName[tabRouteName] ?: return null
                roomTab = decodeRoomTab(tabDescriptor)
            } else {
                roomTab = Destination.Room.RoomDestination.Balance
            }
        }
        if (pathIndex != segments.size) return null

        val destination = json.decodeFromJsonElement(destinationSerializer, destinationObject)
        return DecodedDestination(
            destination = destination,
            roomTab = if (destination is Destination.Room) {
                roomTab ?: Destination.Room.RoomDestination.Balance
            } else {
                null
            },
        )
    }

    private fun decodeRoomTab(descriptor: SerialDescriptor): Destination.Room.RoomDestination {
        val tabObject = buildJsonObject {
            put("type", JsonPrimitive(descriptor.serialName))
        }
        return json.decodeFromJsonElement(roomDestinationSerializer, tabObject)
    }

    private fun encodeRoute(
        descriptor: SerialDescriptor,
        element: JsonObject,
        extraSegments: List<String> = emptyList(),
    ): String {
        val pathSegments = mutableListOf(encodeComponent(routeNameFor(descriptor)))
        val queryParameters = mutableListOf<String>()

        for (i in 0 until descriptor.elementsCount) {
            val fieldName = descriptor.getElementName(i)
            val value = element[fieldName]
            if (descriptor.isElementOptional(i)) {
                if (value == null || value is JsonNull) continue
                queryParameters += "${encodeComponent(fieldName)}=${encodeComponent(encodeRouteValue(value))}"
            } else {
                require(value != null && value !is JsonNull) {
                    "Missing required field $fieldName for ${descriptor.serialName}"
                }
                pathSegments += encodeComponent(encodeRouteValue(value))
            }
        }
        pathSegments += extraSegments

        return buildString {
            append("#/")
            append(pathSegments.joinToString("/"))
            if (queryParameters.isNotEmpty()) {
                append('?')
                append(queryParameters.joinToString("&"))
            }
        }
    }

    private fun encodeRouteValue(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.content
        else -> element.toString()
    }

    private fun parseRouteValue(descriptor: SerialDescriptor, raw: String): JsonElement {
        val base = unwrapInline(descriptor)
        return when (base.kind) {
            PrimitiveKind.BOOLEAN -> JsonPrimitive(raw.toBooleanStrict())
            PrimitiveKind.BYTE -> JsonPrimitive(raw.toByte())
            PrimitiveKind.SHORT -> JsonPrimitive(raw.toShort())
            PrimitiveKind.INT -> JsonPrimitive(raw.toInt())
            PrimitiveKind.LONG -> JsonPrimitive(raw.toLong())
            PrimitiveKind.FLOAT -> JsonPrimitive(raw.toFloat())
            PrimitiveKind.DOUBLE -> JsonPrimitive(raw.toDouble())
            PrimitiveKind.STRING, SerialKind.ENUM -> JsonPrimitive(raw)
            else -> JsonPrimitive(raw)
        }
    }

    private fun unwrapInline(descriptor: SerialDescriptor): SerialDescriptor {
        var current = descriptor
        while (current.isInline && current.elementsCount > 0) {
            current = current.getElementDescriptor(0)
        }
        return current
    }

    private fun isRoom(descriptor: SerialDescriptor): Boolean = descriptor.serialName == roomDescriptor.serialName

    private fun sealedSubclasses(descriptor: SerialDescriptor): List<SerialDescriptor> {
        val valueDescriptor = (0 until descriptor.elementsCount)
            .firstOrNull { descriptor.getElementName(it) == "value" }
            ?.let { descriptor.getElementDescriptor(it) }
            ?: error("Expected sealed descriptor for ${descriptor.serialName}")
        return (0 until valueDescriptor.elementsCount).map { valueDescriptor.getElementDescriptor(it) }
    }

    private fun routeNameFor(descriptor: SerialDescriptor): String = descriptor.serialName
        .substringAfterLast('.')
        .substringAfterLast('$')
        .toKebabCase()

    private fun String.toKebabCase(): String = buildString {
        for (index in this@toKebabCase.indices) {
            val char = this@toKebabCase[index]
            if (char.isUpperCase()) {
                val previous = this@toKebabCase.getOrNull(index - 1)
                val next = this@toKebabCase.getOrNull(index + 1)
                val startsNewWord = index > 0 && (
                    previous?.isLowerCase() == true ||
                        previous?.isDigit() == true ||
                        (previous?.isUpperCase() == true && next?.isLowerCase() == true)
                    )
                if (startsNewWord) append('-')
                append(char.lowercaseChar())
            } else {
                append(char)
            }
        }
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrEmpty()) return emptyMap()
        val result = mutableMapOf<String, String>()
        for (parameter in query.split('&')) {
            if (parameter.isEmpty()) continue
            val separatorIndex = parameter.indexOf('=')
            val rawKey = if (separatorIndex >= 0) parameter.substring(0, separatorIndex) else parameter
            val rawValue = if (separatorIndex >= 0) parameter.substring(separatorIndex + 1) else ""
            val key = decodeComponent(rawKey) ?: error("Malformed query parameter key")
            val value = decodeComponent(rawValue) ?: error("Malformed query parameter value")
            result[key] = value
        }
        return result
    }

    private fun encodeComponent(value: String): String = buildString {
        for (byte in value.encodeToByteArray()) {
            val code = byte.toInt() and 0xFF
            if (isSafeComponentCharacter(code)) {
                append(code.toChar())
            } else {
                append('%')
                append(HEX_DIGITS[code ushr 4])
                append(HEX_DIGITS[code and 0x0F])
            }
        }
    }

    private fun decodeComponent(value: String): String? {
        if ('%' !in value) return value
        val bytes = ArrayList<Byte>(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%') {
                if (index + 2 >= value.length) return null
                val high = hexValue(value[index + 1]) ?: return null
                val low = hexValue(value[index + 2]) ?: return null
                bytes += ((high shl 4) or low).toByte()
                index += 3
            } else {
                val start = index
                while (index < value.length && value[index] != '%') index++
                val text = value.substring(start, index)
                text.encodeToByteArray().forEach { bytes += it }
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun isSafeComponentCharacter(code: Int): Boolean = code in 'a'.code..'z'.code ||
        code in 'A'.code..'Z'.code ||
        code in '0'.code..'9'.code ||
        code.toChar() in SAFE_COMPONENT_CHARACTERS

    private fun hexValue(char: Char): Int? = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> null
    }

    private const val SAFE_COMPONENT_CHARACTERS = "-_.!~*'()"
    private const val HEX_DIGITS = "0123456789ABCDEF"
}
