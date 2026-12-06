package com.zaneschepke.wireguardautotunnel.service

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.zaneschepke.wireguardautotunnel.BuildConfig
import com.zaneschepke.wireguardautotunnel.core.geoRoutingAvailable
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingLabNetwork
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.MAX_CONFIG
import com.zaneschepke.wireguardautotunnel.data.geodata.boundedRead
import com.zaneschepke.wireguardautotunnel.data.geodata.datProfileVersion
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import com.zaneschepke.wireguardautotunnel.service.autotunnel.AutoTunnelService
import com.zaneschepke.wireguardautotunnel.util.permission.NotificationPermissionHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class GeoLedgerState { FirstUse, Existing, Unavailable }

class ServiceManager(
    private val context: Context,
    private val datAssets: DatAssetManager,
    private val routingProfiles: RoomRoutingProfileRepository,
) {
    internal suspend fun prepareRouting(
        tunnelId: Int,
        isVpn: Boolean,
        requireSaved: Boolean,
        initializeLedger: Boolean,
        labNetwork: RoutingLabNetwork?,
    ) = routingProfiles.prepareRuntime(
        tunnelId = tunnelId,
        supported = geoRoutingAvailable && isVpn,
        requireSaved = requireSaved,
        initializeLedger = initializeLedger,
        labNetwork = if (BuildConfig.DEBUG) labNetwork else null,
    )


    internal suspend fun geoLedgerState(): GeoLedgerState = withContext(Dispatchers.IO) {
        val root = context.noBackupFilesDir.toPath()
        val marker = root.resolve("geo-routing-v1.initialized")
        val namespace = root.resolve("geo-routing-v1")
        val noFollow = LinkOption.NOFOLLOW_LINKS
        when {
            Files.notExists(marker, noFollow) && Files.notExists(namespace, noFollow) -> GeoLedgerState.FirstUse
            // Native startup validates the marker and can finish interrupted first use.
            Files.isRegularFile(marker, noFollow) -> GeoLedgerState.Existing
            else -> GeoLedgerState.Unavailable
        }
    }

    fun startAutoTunnelService() {
        context.startForegroundService(Intent(context, AutoTunnelService::class.java))
    }

    fun stopAutoTunnelService() {
        context.stopService(Intent(context, AutoTunnelService::class.java))
    }

    // File presence opts this debug build in. Invalid input is passed as an invalid
    // snapshot so startup fails with capture retained.
    internal suspend fun readGeoRoutingProfile(): String? = withContext(Dispatchers.IO) {
        val path = File(context.noBackupFilesDir, "geo-routing-v1.json").toPath()
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withContext null
        try {
            val raw = boundedRead(path, MAX_CONFIG)
            if (datProfileVersion(raw) == 2) datAssets.runtimeConfig(raw) else raw
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ""
        }
    }

    fun hasVpnPermission(): Boolean {
        return VpnService.prepare(context) == null
    }

    fun hasNotificationPermission(): Boolean {
        return NotificationPermissionHelper.isPermissionGranted(context)
    }
}
