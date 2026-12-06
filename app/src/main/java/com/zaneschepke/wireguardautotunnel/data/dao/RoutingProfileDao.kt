package com.zaneschepke.wireguardautotunnel.data.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.zaneschepke.wireguardautotunnel.data.entity.RoutingProfileEntity
import com.zaneschepke.wireguardautotunnel.data.entity.RoutingRuleEntity
import com.zaneschepke.wireguardautotunnel.data.entity.TunnelRoutingEntity
import kotlinx.coroutines.flow.Flow

data class StoredRoutingProfile(
    @Embedded val profile: RoutingProfileEntity,
    @Relation(parentColumn = "id", entityColumn = "profileId") val rules: List<RoutingRuleEntity>,
)

@Dao
interface RoutingProfileDao {
    @Transaction
    @Query("SELECT * FROM routing_profile ORDER BY createdAt, id")
    fun observe(): Flow<List<StoredRoutingProfile>>

    @Transaction
    @Query("SELECT * FROM routing_profile WHERE id = :id")
    fun observe(id: String): Flow<StoredRoutingProfile?>

    @Transaction
    @Query("SELECT * FROM routing_profile ORDER BY createdAt, id")
    suspend fun all(): List<StoredRoutingProfile>

    @Transaction
    @Query("SELECT * FROM routing_profile WHERE id = :id")
    suspend fun get(id: String): StoredRoutingProfile?

    @Query("SELECT * FROM routing_profile WHERE id = :id")
    suspend fun header(id: String): RoutingProfileEntity?

    @Query("SELECT COUNT(*) FROM routing_profile")
    suspend fun count(): Int

    @Insert suspend fun insert(profile: RoutingProfileEntity)
    @Update suspend fun update(profile: RoutingProfileEntity)
    @Insert suspend fun insertRules(rules: List<RoutingRuleEntity>)

    @Query("SELECT COUNT(*) FROM routing_rule WHERE profileId != :id AND id IN (:ruleIds)")
    suspend fun foreignRuleCount(id: String, ruleIds: List<String>): Int

    @Query("DELETE FROM routing_rule WHERE profileId = :id")
    suspend fun clearRules(id: String)

    @Query("DELETE FROM routing_profile WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM tunnel_routing WHERE profileId = :id ORDER BY tunnelId")
    suspend fun usage(id: String): List<TunnelRoutingEntity>

    @Query("SELECT * FROM tunnel_routing WHERE tunnelId = :id")
    suspend fun association(id: Int): TunnelRoutingEntity?

    @Query("SELECT * FROM tunnel_routing WHERE tunnelId = :id")
    fun observeAssociation(id: Int): Flow<TunnelRoutingEntity?>

    @Upsert suspend fun upsert(association: TunnelRoutingEntity)
}
