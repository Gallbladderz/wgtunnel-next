package com.zaneschepke.wireguardautotunnel.data.repository

import android.util.JsonReader
import android.util.JsonToken
import com.zaneschepke.wireguardautotunnel.domain.model.InverseMatchMode
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfile
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfileDraft
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.domain.model.UnknownDomainPolicy
import java.io.IOException
import java.io.StringReader
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class RoutingDependencyDescriptor(
    val assetId: String,
    val type: RoutingRuleType,
    val name: String,
    val sha256: String,
)

sealed interface RoutingProfileImport {
    data class Imported(val profile: RoutingProfile) : RoutingProfileImport
    data class Unresolved(val dependencies: List<RoutingDependencyDescriptor>) : RoutingProfileImport
}

@Serializable
internal data class RoutingProfileDocument(
    val version: Int,
    val name: String,
    val rules: List<RoutingRule>,
    val defaultAction: RoutingAction,
    val unknownDomainPolicy: UnknownDomainPolicy,
    val inverseMatchMode: InverseMatchMode,
    val dependencies: List<RoutingDependencyDescriptor>,
) {
    fun draft() = RoutingProfileDraft(name, rules, defaultAction, unknownDomainPolicy, inverseMatchMode)
}

internal object RoutingProfileTransfer {
    const val VERSION = 1
    const val MAX_BYTES = 256 * 1024
    private const val MAX_DEPTH = 12
    private val hash = Regex("[0-9a-f]{64}")
    private val json = Json { encodeDefaults = true }

    fun encode(document: RoutingProfileDocument): ByteArray =
        json.encodeToString(document).encodeToByteArray().also { checkSize(it) }

    fun decode(bytes: ByteArray): RoutingProfileDocument {
        checkSize(bytes)
        val document = try {
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            JsonReader(StringReader(text)).use { reader ->
                checkJson(reader, 0)
                if (reader.peek() != JsonToken.END_DOCUMENT) fail(RoutingProfileError.Invalid)
            }
            json.decodeFromString<RoutingProfileDocument>(text)
        } catch (_: CharacterCodingException) {
            fail(RoutingProfileError.Invalid)
        } catch (_: IOException) {
            fail(RoutingProfileError.Invalid)
        } catch (_: IllegalStateException) {
            fail(RoutingProfileError.Invalid)
        } catch (_: SerializationException) {
            fail(RoutingProfileError.Invalid)
        }
        if (document.version != VERSION) fail(RoutingProfileError.UnsupportedConfiguration)
        if (document.dependencies.size > RoomRoutingProfileRepository.MAX_DEPENDENCIES) {
            fail(RoutingProfileError.ResourceLimit)
        }
        val byId = document.dependencies.associateBy { it.assetId }
        if (byId.size != document.dependencies.size || byId.keys != document.rules.mapNotNull { it.assetId }.toSet()) {
            fail(RoutingProfileError.Invalid)
        }
        for (dependency in document.dependencies) {
            if (!isUuid(dependency.assetId) || !dependency.type.requiresAsset || !hash.matches(dependency.sha256) ||
                dependency.name.isBlank() || dependency.name.length > RoomRoutingProfileRepository.MAX_NAME ||
                document.rules.any { it.assetId == dependency.assetId && it.type != dependency.type }
            ) fail(RoutingProfileError.Invalid)
        }
        return document
    }

    private fun checkSize(bytes: ByteArray) {
        if (bytes.size > MAX_BYTES) fail(RoutingProfileError.ResourceLimit)
        if (bytes.isEmpty()) fail(RoutingProfileError.Invalid)
    }

    private fun checkJson(reader: JsonReader, depth: Int) {
        if (depth > MAX_DEPTH) fail(RoutingProfileError.ResourceLimit)
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val keys = HashSet<String>()
                while (reader.hasNext()) {
                    if (!keys.add(reader.nextName())) fail(RoutingProfileError.Invalid)
                    checkJson(reader, depth + 1)
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) checkJson(reader, depth + 1)
                reader.endArray()
            }
            JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN, JsonToken.NULL -> reader.skipValue()
            else -> fail(RoutingProfileError.Invalid)
        }
    }
}
