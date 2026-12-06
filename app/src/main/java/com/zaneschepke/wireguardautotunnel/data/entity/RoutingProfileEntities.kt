package com.zaneschepke.wireguardautotunnel.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "routing_profile")
data class RoutingProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val defaultAction: String,
    val unknownDomainPolicy: String,
    val inverseMatchMode: String,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "routing_rule",
    foreignKeys = [
        ForeignKey(
            entity = RoutingProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["profileId", "position"], unique = true)],
)
data class RoutingRuleEntity(
    @PrimaryKey val id: String,
    val profileId: String,
    val position: Int,
    val enabled: Boolean,
    val type: String,
    val value: String,
    val assetId: String?,
    val attributes: String,
    val action: String,
)

@Entity(
    tableName = "tunnel_routing",
    foreignKeys = [
        ForeignKey(
            entity = TunnelConfig::class,
            parentColumns = ["id"],
            childColumns = ["tunnelId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RoutingProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("profileId")],
)
data class TunnelRoutingEntity(@PrimaryKey val tunnelId: Int, val profileId: String?, val enabled: Boolean)
