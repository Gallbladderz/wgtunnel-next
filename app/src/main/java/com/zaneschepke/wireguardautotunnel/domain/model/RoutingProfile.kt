package com.zaneschepke.wireguardautotunnel.domain.model

import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class RoutingAction { VPN, DIRECT, BLOCK }

/** CONTINUE permits IP rules to match and potentially select DIRECT. */
@Serializable
enum class UnknownDomainPolicy { VPN, BLOCK, CONTINUE }

@Serializable
enum class InverseMatchMode(val wireName: String) {
    @SerialName("xray") XRAY("xray"),
    @SerialName("v2fly") V2FLY("v2fly"),
}

@Serializable
enum class RoutingRuleType(val wireName: String, val requiresAsset: Boolean = false) {
    @SerialName("geoip") GEOIP("geoip", true),
    @SerialName("geosite") GEOSITE("geosite", true),
    @SerialName("ip") IP("ip"),
    @SerialName("cidr") CIDR("cidr"),
    @SerialName("full") FULL("full"),
    @SerialName("domain") DOMAIN("domain"),
    @SerialName("keyword") KEYWORD("keyword"),
    @SerialName("regexp") REGEXP("regexp"),
}

@Serializable
data class RoutingAttributes(
    val require: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
)

@Serializable
data class RoutingRule(
    val type: RoutingRuleType,
    val value: String,
    val action: RoutingAction,
    val enabled: Boolean = true,
    val assetId: String? = null,
    val attributes: RoutingAttributes = RoutingAttributes(),
    val id: String = UUID.randomUUID().toString(),
)

/** List position is the rule position. A null base revision denotes a new profile. */
data class RoutingProfileDraft(
    val name: String,
    val rules: List<RoutingRule> = emptyList(),
    val defaultAction: RoutingAction = RoutingAction.VPN,
    val unknownDomainPolicy: UnknownDomainPolicy = UnknownDomainPolicy.VPN,
    val inverseMatchMode: InverseMatchMode = InverseMatchMode.XRAY,
    val id: String = UUID.randomUUID().toString(),
    val baseRevision: Long? = null,
)

data class RoutingProfile(
    val draft: RoutingProfileDraft,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val id: String get() = draft.id
    val rules: List<RoutingRule> get() = draft.rules
}

data class TunnelRoutingAssociation(val tunnelId: Int, val profileId: String?, val enabled: Boolean)
