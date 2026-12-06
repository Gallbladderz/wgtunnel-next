package com.zaneschepke.wireguardautotunnel

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.wgtunnel.backend.BackendRuntime
import com.wgtunnel.hevtunnel.TProxyService
import com.zaneschepke.wireguardautotunnel.core.orchestration.TunnelCoordinator
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.data.geodata.DatUpdatePolicy
import com.zaneschepke.wireguardautotunnel.data.repository.RoomDnsSettingsRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingLabNetwork
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingRuntimeState
import com.zaneschepke.wireguardautotunnel.data.repository.roomDatProfileReferences
import com.zaneschepke.wireguardautotunnel.domain.model.LockdownSettings
import com.zaneschepke.wireguardautotunnel.domain.enums.TunnelDnsMode
import com.zaneschepke.wireguardautotunnel.domain.enums.TunnelDnsProtocol
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfileDraft
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.domain.model.UnknownDomainPolicy
import com.zaneschepke.wireguardautotunnel.domain.repository.AutoTunnelSettingsRepository
import com.zaneschepke.wireguardautotunnel.domain.repository.TunnelRepository
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.domain.model.TunnelConfig
import com.zaneschepke.wireguardautotunnel.notification.NotificationService
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.navigation.NavController
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import com.zaneschepke.wireguardautotunnel.ui.screens.georouting.TunnelRoutingScreen
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class GeoRuntimeAndroidTest {
    @Test
    fun trafficThroughAndroidVpn() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Set geoLab=1 for the isolated peer laboratory", args.getString("geoLab") == "1")
        val app = instrument.targetContext
        val scenario = args.getString("scenario", "normal")
        val autoApply = scenario == "dat-auto-apply"
        val autoBlocked = scenario == "dat-auto-block"
        val autoPeer = scenario == "dat-auto-peer"
        val httpsApply = scenario == "dat-apply" || autoApply
        if (httpsApply || autoBlocked || autoPeer) useHttpsFixtureDownloader(app)
        if (args.getString("datManaged") == "1") DatAssetManagerAndroidTest.manageLabAssets(app)
        val config = File(app.noBackupFilesDir, "geo-routing-lab.conf")
        check(config.isFile) { "Install the local test profile in the debug app's no_backup directory" }
        check(VpnService.prepare(app) == null) { "Grant the test app permission to activate its VPN" }
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val coordinator = GlobalContext.get().get<TunnelCoordinator>()
        val saved = args.getString("savedProfiles") == "1"
        val reopen = args.getString("phase") == "reopen"
        val uiProfileName = args.getString("geoUiSavedProfile")
        val quicReorder = args.getString("geoQuicReorder") == "1"
        require(!httpsApply || (saved && !reopen && uiProfileName == null))
        require(uiProfileName == null || (saved && !reopen && scenario == "hold"))
        require(!quicReorder || (saved && !reopen && uiProfileName == null && scenario == "hold"))
        val tunnels = GlobalContext.get().get<TunnelRepository>()
        val profiles = GlobalContext.get().get<RoomRoutingProfileRepository>()
        val tunnelName = if (uiProfileName == null) {
            "Routing Profiles Lab ${args.getString("peer4")}"
        } else {
            "QUIC UI Lab ${args.getString("peer4")}"
        }
        val tunnel = if (saved) {
            if (!reopen) {
                val previous = tunnels.findByTunnelName(tunnelName)
                tunnels.save(previous?.copy(quickConfig = config.readText()) ?: TunnelConfig(name = tunnelName, quickConfig = config.readText()))
            }
            requireNotNull(tunnels.findByTunnelName(tunnelName))
        } else TunnelConfig(id = 600001, name = "Geo Runtime Lab", quickConfig = config.readText())
        val peer4 = requireNotNull(args.getString("peer4"))
        val peer6 = InetAddress.getByName(requireNotNull(args.getString("peer6"))).hostAddress
        val real4 = requireNotNull(args.getString("real4"))
        val real6 = requireNotNull(args.getString("real6"))
        val labNetwork = RoutingLabNetwork(
            vpn = listOf("$real4/32", "$real6/128", "10.0.2.2/32"),
            direct = listOf("$real4/32", "$real6/128"),
        )
        val profile = if (uiProfileName != null) {
            val selected = profiles.observeProfiles().first().single { it.draft.name == uiProfileName }
            profiles.assign(tunnel.id, selected.id)
            profiles.setEnabled(tunnel.id, true)
            selected
        } else if (saved) {
            if (!reopen) {
                val manager = GlobalContext.get().get<DatAssetManager>()
                val prior = profiles.observeAssociation(tunnel.id).first()?.profileId?.let { profiles.get(it) }
                if (prior != null) {
                    profiles.setEnabled(tunnel.id, false)
                    profiles.assign(tunnel.id, null)
                    profiles.delete(prior.id, prior.revision)
                    prior.rules.mapNotNull { it.assetId }.toSet().forEach { manager.deleteAsset(it) }
                }
                val ip = importLabAsset(app, manager, "geoip.dat", DatType.GEOIP)
                val site = if (httpsApply) prepareHttpsAsset(app, manager, requireNotNull(args.getString("datFixtureUrl")))
                    else importLabAsset(app, manager, "geosite.dat", DatType.GEOSITE)
                val draft = RoutingProfileDraft(
                    name = tunnelName,
                    unknownDomainPolicy = UnknownDomainPolicy.CONTINUE,
                    rules = listOf(
                        RoutingRule(RoutingRuleType.GEOSITE, "youtube@lab", RoutingAction.VPN, assetId = site),
                        RoutingRule(RoutingRuleType.GEOSITE, "direct@lab", RoutingAction.DIRECT, assetId = site),
                        RoutingRule(RoutingRuleType.GEOSITE, "blocked@lab", RoutingAction.BLOCK, assetId = site),
                        RoutingRule(RoutingRuleType.GEOSITE, "direct@lab", RoutingAction.VPN, assetId = site),
                        RoutingRule(RoutingRuleType.GEOIP, "LAB", RoutingAction.VPN, assetId = ip),
                    ),
                )
                val created = profiles.save(draft)
                profiles.assign(tunnel.id, created.id)
                profiles.setEnabled(tunnel.id, true)
                created
            } else {
                val association = requireNotNull(profiles.observeAssociation(tunnel.id).first())
                assertTrue(association.enabled)
                requireNotNull(profiles.get(requireNotNull(association.profileId))).also {
                    assertEquals("direct@lab", it.rules.first().value)
                    assertEquals(RoutingAction.VPN, it.rules.first().action)
                }
            }
        } else null
        Log.i(TAG, "START $scenario uid=${Process.myUid()}")
        val started = SystemClock.elapsedRealtime()
        val networkPreferences = GlobalContext.get().get<AutoTunnelSettingsRepository>().takeIf {
            scenario == "network-recovery"
        }
        val originalWifiPreference = networkPreferences?.getAutoTunnelSettings()?.isWifiWithoutInternetAsMobileEnabled
        val restoreDnsSettings = prepareDnsMode(args)
        try {
            // Emulator internet validation is independent of reachability of the local test peer.
            // Prefer a usable Wi-Fi network during the controlled handover test.
            networkPreferences?.updateWifiWithoutInternetAsMobile(false)
            if (scenario == "system-protection") {
                require(saved && !reopen)
                val failure = runCatching {
                    coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
                }.exceptionOrNull()
                assertTrue(
                    "Expected the explicit Android protection error, received $failure",
                    failure?.message?.contains("Always-on and Lockdown off") == true,
                )
                assertTrue(!TProxyService.TProxyIsRunning())
                assertTrue(profiles.runtimeStatus(tunnel.id) == null)
                return@runBlocking
            }
            if (saved) {
                val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
                coordinator.applySavedRouting(tunnel.id, initializeLedger = !marker.exists(), labNetwork = labNetwork)
            } else {
                coordinator.startTunnel(tunnel)
            }
            val echoPort = 18426
            if (scenario == "baseline-lockdown") {
                assertEquals(peer4, source(retry { echo("tcp", real4, echoPort, "legacy-before-lockdown-$peer4") }))
                coordinator.stopTunnel(tunnel.id)
                val provider = GlobalContext.get().get<com.zaneschepke.wireguardautotunnel.core.tunnel.TunnelProvider>()
                coordinator.applyLockdownSettings(LockdownSettings()).getOrThrow()
                try {
                    expectBlocked { echo("tcp", real4, echoPort, "app-lockdown-block-$peer4") }
                    expectBlocked { echo("udp", real4, echoPort, "app-lockdown-block-udp-$peer4") }
                } finally {
                    provider.disableLockDown().getOrThrow()
                }
                return@runBlocking
            }
            if (scenario == "baseline") {
                val first = retry { echo("tcp", real4, echoPort, "baseline-$peer4") }
                assertEquals(peer4, source(first))
                assertEquals(peer6, source(echo("udp", real6, echoPort, "baseline6-$peer4")))
                report("baseline-ready", started)
                return@runBlocking
            }
            if (runDnsHttpsScenario(scenario, args, app, peer4, peer6, echoPort)) return@runBlocking
            if (httpsApply) {
                verifyHttpsApply(app, coordinator, profiles, tunnel, labNetwork, peer4, echoPort, autoApply)
                return@runBlocking
            }
            if (autoBlocked || autoPeer) {
                verifyAutoDatFailure(app, args, profiles, tunnel, real4, peer4, echoPort, autoPeer)
                return@runBlocking
            }
            if (scenario == "startup-failure") {
                delay(500)
                expectBlocked { echo("tcp", real4, echoPort, "failed-start") }
                expectBlocked { dns("198.18.0.2", false, "youtube.test", 1) }
                return@runBlocking
            }
            val stableFake = args.getString("stableFake")
            val stableFake6 = args.getString("stableFake6")
            stableFake?.let { expectBlocked { echo("tcp", it, echoPort, "stable-before-dns") } }
            stableFake6?.let { expectBlocked { echo("udp", it, echoPort, "stable6-before-dns") } }
            if (scenario == "stable-exhaustion") {
                val notifications = app.getSystemService(NotificationManager::class.java)
                val warningId = NotificationService.FAKEIP_WARNING_NOTIFICATION_ID
                suspend fun waitForWarning(text: String) {
                    repeat(40) {
                        if (notifications.activeNotifications.any {
                            it.id == warningId && it.notification.extras.getCharSequence("android.text")
                                ?.contains(text) == true
                        }) return
                        delay(250)
                    }
                    error("Missing FakeIP availability warning: $text")
                }
                if (stableFake == null) waitForWarning("Few FakeIP IPv4")
                val known = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
                stableFake?.let { assertEquals(it, known) }
                val rejected = dns("198.18.0.2", false, "direct.test", 1)
                assertEquals(2, rejected.rcode)
                assertTrue(rejected.answers.isEmpty())
                val v6 = dns("2001:db8::53", false, "direct.test", 28).address(28)
                assertTrue(v6.startsWith("fd92:47d5:2c3a:5:"))
                assertEquals(peer4, source(echo("tcp", known, echoPort, "exhausted-known")))
                waitForWarning("FakeIP IPv4 addresses have run out")
                Log.i(TAG, "EXHAUSTION known=$known ipv6=$v6")
                return@runBlocking
            }
            if (scenario == "stable-block") {
                val known = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
                assertEquals(requireNotNull(stableFake), known)
                expectBlocked { echo("tcp", known, echoPort, "changed-action-block") }
                expectBlocked { echo("udp", known, echoPort, "changed-action-block-udp") }
                Log.i(TAG, "STABLE_BLOCK $known")
                return@runBlocking
            }
            if (scenario == "stable-real-answer") {
                val known = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
                assertEquals(requireNotNull(stableFake), known)
                val destination = requireNotNull(args.getString("expectedReal4"))
                val reply = echo("tcp", known, echoPort, "changed-dns-answer")
                assertEquals(peer4, source(reply))
                assertTrue(reply.contains("destination=$destination "))
                Log.i(TAG, "STABLE_REAL_ANSWER $known destination=$destination")
                return@runBlocking
            }
            val cold = SystemClock.elapsedRealtime()
            val vpn4 = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
            stableFake?.let { assertEquals(it, vpn4) }
            report("first-fakeip", started)
            report("first-dns", cold)
            val warm = SystemClock.elapsedRealtime()
            assertEquals(vpn4, dns("198.18.0.2", true, "youtube.test", 1).address(1))
            report("warm-dns-tcp", warm)
            val vpn6 = dns("2001:db8::53", true, "youtube.test", 28).address(28)
            stableFake6?.let { assertEquals(InetAddress.getByName(it).hostAddress, vpn6) }
            assertEquals(vpn6, dns("2001:db8::53", false, "youtube.test", 28).address(28))
            val direct4 = dns("198.18.0.2", false, "direct.test", 1).address(1)
            val blocked4 = dns("198.18.0.2", false, "blocked.test", 1).address(1)
            val blocked6 = dns("2001:db8::53", false, "blocked.test", 28).address(28)
            val direct6 = dns("2001:db8::53", false, "direct.test", 28).address(28)
            assertEquals(3, setOf(vpn4, direct4, blocked4).size)
            assertEquals(3, setOf(vpn6, direct6, blocked6).size)
            assertTrue(vpn4.startsWith("198.18.") || vpn4.startsWith("198.19."))
            assertTrue(vpn6.startsWith("fd92:47d5:2c3a:5:"))
            assertEquals(3, dns("198.18.0.2", false, "missing.test", 1).rcode)
            assertTrue(dns("198.18.0.2", true, "alias.test", 1).address(1).startsWith("198."))
            val androidAddresses = InetAddress.getAllByName("youtube.test").map { it.hostAddress }
            assertTrue("Android resolver returned $androidAddresses", vpn4 in androidAddresses)
            Log.i(TAG, "FAKE vpn=$vpn4/$vpn6 direct=$direct4/$direct6 block=$blocked4/$blocked6")
            if (args.getString("stableShortTTL") == "1") {
                delay(2400)
                expectBlocked { echo("tcp", vpn4, echoPort, "expired-stable") }
                dns("198.18.0.2", false, "direct.test", 1).address(1) // Trigger heap cleanup.
                assertEquals(vpn4, dns("198.18.0.2", false, "youtube.test", 1).address(1))
                assertEquals(peer4, source(echo("tcp", vpn4, echoPort, "reactivated-stable")))
                Log.i(TAG, "TTL_REACTIVATED $vpn4")
                return@runBlocking
            }
            if (scenario == "hold") {
                if (profile != null) {
                    assertEquals(profile.revision, profiles.runtimeStatus(tunnel.id)?.revision?.revision)
                    val active = if (quicReorder) {
                        val geoIpRule = profile.rules.single { it.type == RoutingRuleType.GEOIP }
                        val changed = profiles.moveRule(profile.id, profile.revision, geoIpRule.id, 0)
                        assertTrue(requireNotNull(profiles.runtimeStatus(tunnel.id)).pendingRestart)
                        coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
                        val fresh = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
                        assertEquals(vpn4, fresh)
                        Log.i(TAG, "QUIC_REORDER old=$vpn4 fresh=$fresh")
                        changed
                    } else profile
                    assertEquals(active.revision, profiles.runtimeStatus(tunnel.id)?.revision?.revision)
                    Log.i(TAG, "ACTIVE_REVISION ${active.revision}")
                }
                val release = File(app.noBackupFilesDir, "geo-routing-lab-release")
                val deadline = SystemClock.elapsedRealtime() + 40_000
                val before = TProxyService.TProxyGetStats()
                Log.i(TAG, "READY_FOR_EXTERNAL")
                while (!release.exists() && SystemClock.elapsedRealtime() < deadline) delay(100)
                val after = TProxyService.TProxyGetStats()
                if (before != null && after != null) {
                    Log.i(TAG, "HEV txPackets=${after[0] - before[0]} rxPackets=${after[2] - before[2]}")
                }
                return@runBlocking
            }
            val staleFake = args.getString("staleFake")
            if (staleFake != null) {
                assertNotEquals(staleFake, vpn4)
                expectBlocked { echo("tcp", staleFake, echoPort, "stale-$peer4") }
            }
            val staleFake6 = args.getString("staleFake6")
            if (staleFake6 != null) {
                assertNotEquals(staleFake6, vpn6)
                expectBlocked { echo("tcp", staleFake6, echoPort, "stale6-$peer4") }
            }
            for (protocol in listOf("tcp", "udp")) {
                val connected = SystemClock.elapsedRealtime()
                assertEquals(peer4, source(echo(protocol, vpn4, echoPort, "vpn4-$protocol-$peer4")))
                report("$protocol-vpn4", connected)
                assertEquals(peer6, source(echo(protocol, vpn6, echoPort, "vpn6-$protocol-$peer4")))
                if (scenario == "reordered") {
                    assertEquals(peer4, source(echo(protocol, direct4, echoPort, "reordered4-$protocol")))
                    assertEquals(peer6, source(echo(protocol, blocked6, echoPort, "reordered6-$protocol")))
                } else {
                    val directSource = source(echo(protocol, direct4, echoPort, "direct4-$protocol-$peer4"))
                    if (saved && reopen) {
                        assertEquals(peer4, directSource)
                    } else {
                        assertNotEquals("DIRECT must use the physical source", peer4, directSource)
                        Log.i(TAG, "DIRECT4 $protocol source=$directSource")
                    }
                    expectBlocked { echo(protocol, blocked4, echoPort, "block4-$protocol-$peer4") }
                    expectBlocked { echo(protocol, blocked6, echoPort, "block6-$protocol-$peer4") }
                }
                expectBlocked { echo(protocol, "198.19.255.250", echoPort, "unknown-$protocol-$peer4") }
            }
            assertEquals(peer4, source(echo("tcp", real4, echoPort, "literal-$peer4")))
            if (scenario == "peer-unavailable") {
                verifyUnavailablePeer(app, peer4, real4, blocked4, direct4, echoPort)
                return@runBlocking
            }
            if (scenario == "network-recovery") {
                require(saved && !reopen)
                verifyNetworkRecovery(instrument, profiles, coordinator, tunnel, labNetwork,
                    real4, peer4, peer6, vpn4, vpn6, direct4, blocked4, blocked6, echoPort)
                return@runBlocking
            }
            if (profile != null && !reopen) {
                val ledger = File(app.noBackupFilesDir, "geo-routing-v1/allocations")
                val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
                val markerBytes = marker.readBytes()
                val ledgerBytes = ledger.readBytes()
                assertEquals(profile.revision, profiles.runtimeStatus(tunnel.id)?.revision?.revision)
                val changed = profiles.moveRule(profile.id, profile.revision, profile.rules[3].id, 0)
                assertTrue(requireNotNull(profiles.runtimeStatus(tunnel.id)).pendingRestart)
                assertNotEquals(peer4, source(echo("tcp", direct4, echoPort, "saved-still-direct")))
                assertArrayEquals(ledgerBytes, ledger.readBytes())
                coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
                for (protocol in listOf("tcp", "udp")) {
                    expectBlocked { echo(protocol, direct4, echoPort, "saved-stale-$protocol") }
                }
                val fresh = retry { dns("198.18.0.2", false, "direct.test", 1).address(1) }
                assertEquals(direct4, fresh)
                for (protocol in listOf("tcp", "udp")) {
                    assertEquals(peer4, source(echo(protocol, fresh, echoPort, "saved-reordered-$protocol")))
                }
                assertEquals(changed.revision, profiles.runtimeStatus(tunnel.id)?.revision?.revision)
                assertEquals(journalNamespace(markerBytes), journalNamespace(marker.readBytes()))
                assertTrue(!ledgerBytes.contentEquals(ledger.readBytes()))
                Log.i(TAG, "SAVED_RESTART old=$direct4 new=$fresh via=$peer4 revision=${changed.revision}")
            } else if (profile != null) {
                profiles.setEnabled(tunnel.id, false)
                coordinator.applySavedRouting(tunnel.id)
                assertEquals(peer4, source(retry { echo("tcp", real4, echoPort, "saved-disabled-baseline4") }))
                assertEquals(peer6, source(echo("udp", real6, echoPort, "saved-disabled-baseline6")))
                assertEquals(profile.id, profiles.observeAssociation(tunnel.id).first()?.profileId)
                assertEquals(false, profiles.observeAssociation(tunnel.id).first()?.enabled)
                val partial = tunnel.quickConfig.replace(
                    Regex("(?im)^AllowedIPs\\s*=.*$"), "AllowedIPs = 192.0.2.0/24",
                )
                assertNotEquals(tunnel.quickConfig, partial)
                try {
                    profiles.setEnabled(tunnel.id, true)
                    tunnels.save(tunnel.copy(quickConfig = partial))
                    val rejected = runCatching { coordinator.applySavedRouting(tunnel.id) }
                    assertTrue("A routed partial tunnel must be rejected", rejected.isFailure)
                    assertTrue(profiles.runtimeRevisions.value.none { it.tunnelId == tunnel.id })
                    val assets = GlobalContext.get().get<DatAssetManager>().assets()
                    val dependencies = profile.rules.mapNotNull { it.assetId }.toSet()
                    assertTrue(assets.filter { it.asset.id in dependencies }.all { it.runtimeVersions.isEmpty() })
                } finally {
                    tunnels.save(tunnel)
                    profiles.setEnabled(tunnel.id, false)
                }
            }
            if (args.getString("datUpdate") == "1") {
                val manager = GlobalContext.get().get<DatAssetManager>()
                val profileFile = File(app.noBackupFilesDir, "geo-routing-v1.json")
                val rules = JSONObject(profileFile.readText()).getJSONObject("profile").getJSONArray("rules")
                val target = (0 until rules.length()).map { rules.getJSONObject(it) }
                    .first { it.getString("id") == "direct" }.getString("assetID")
                val original = manager.assets().single { it.asset.id == target }.asset
                val datFixture = DatAssetManagerAndroidTest.document(app, "lab-geosite.dat").readText()
                val candidate = DatAssetManagerAndroidTest.document(app, "dat-runtime-update.dat")
                val ledger = File(app.noBackupFilesDir, "geo-routing-v1/allocations")
                val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
                val oldLedger = ledger.readBytes()
                val oldMarker = marker.readBytes()
                candidate.writeText(datFixture.replace("DIRECT", "ABSENT"))
                try {
                    manager.importDocument(DatAssetManagerAndroidTest.uri(app, candidate), "Revision", assetId = target)
                    error("Accepted incompatible live DAT")
                } catch (failure: DatException) {
                    assertEquals(DatError.IncompatibleProfile, failure.code)
                }
                assertEquals(original.activeVersionId, manager.assets().single { it.asset.id == target }.asset.activeVersionId)
                candidate.writeText(datFixture.replace("direct.test", "otherx.test"))
                val updated = manager.importDocument(
                    DatAssetManagerAndroidTest.uri(app, candidate), "Revision", assetId = target,
                )
                assertNotEquals(original.activeVersionId, updated.activeVersionId)
                assertEquals(original.activeVersionId, updated.previousVersionId)
                val liveSource = source(echo("tcp", direct4, echoPort, "dat-update-live-$peer4"))
                assertNotEquals(peer4, liveSource)
                assertArrayEquals(oldLedger, ledger.readBytes())
                assertArrayEquals(oldMarker, marker.readBytes())
                coordinator.stopTunnel(tunnel.id)
                coordinator.startTunnel(tunnel)
                expectBlocked { echo("tcp", direct4, echoPort, "dat-update-stale-$peer4") }
                val fresh = retry { dns("198.18.0.2", false, "direct.test", 1).address(1) }
                assertEquals(direct4, fresh)
                assertEquals(peer4, source(echo("tcp", fresh, echoPort, "dat-update-restart-$peer4")))
                assertEquals(journalNamespace(oldMarker), journalNamespace(marker.readBytes()))
                assertTrue(!oldLedger.contentEquals(ledger.readBytes()))
                Log.i(TAG, "DAT_UPDATE old=$liveSource new=$peer4 oldFake=$direct4 newFake=$fresh")
            }
        } finally {
            withContext(NonCancellable) {
                try {
                    coordinator.stopTunnel(tunnel.id)
                } finally {
                    restoreDnsSettings?.invoke()
                    if (originalWifiPreference != null) {
                        networkPreferences.updateWifiWithoutInternetAsMobile(originalWifiPreference)
                    }
                }
            }
        }
    }

    @Test
    fun newFlowLatency() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Set geoHandshake=1 for the isolated peer laboratory", args.getString("geoHandshake") == "1")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(VpnService.prepare(app) == null)
        val config = File(app.noBackupFilesDir, "geo-routing-lab.conf")
        check(File(app.noBackupFilesDir, "geo-routing-v1.json").isFile)
        val tunnel = TunnelConfig(id = 600001, name = "Geo Handshake Lab", quickConfig = config.readText())
        val coordinator = GlobalContext.get().get<TunnelCoordinator>()
        try {
            coordinator.startTunnel(tunnel)
            verifyHandshakeLatency(requireNotNull(args.getString("peer4")), 18426)
        } finally {
            withContext(NonCancellable) { coordinator.stopTunnel(tunnel.id) }
        }
    }

    private suspend fun verifyHandshakeLatency(peer4: String, echoPort: Int) {
        val destination = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
        val medians = listOf("tcp", "udp").associateWith { protocol ->
            val samples = List(5) { attempt ->
                val before = SystemClock.elapsedRealtime()
                val reply = echo(protocol, destination, echoPort, "hev-handshake-$protocol-$attempt")
                assertEquals(peer4, source(reply))
                SystemClock.elapsedRealtime() - before
            }
            samples.sorted()[samples.size / 2].also { median ->
                Log.i(TAG, "HEV_HANDSHAKE protocol=$protocol samplesMs=$samples medianMs=$median")
            }
        }
        // Even one cork timeout dominates a fresh flow on this isolated local peer.
        assertTrue("SOCKS5 handshake stalled: $medians ms", medians.values.all { it < 200 })
    }

    @Test
    fun responsiveApplyDuringHevTeardown(): Unit = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Set geoLab=1 for the isolated peer laboratory", args.getString("geoLab") == "1")
        val app = instrument.targetContext
        check(VpnService.prepare(app) == null)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val real4 = requireNotNull(args.getString("real4"))
        val real6 = requireNotNull(args.getString("real6"))
        val peer4 = requireNotNull(args.getString("peer4"))
        val labNetwork = RoutingLabNetwork(vpn = listOf("$real4/32", "$real6/128"), direct = emptyList())
        val coordinator = GlobalContext.get().get<TunnelCoordinator>()
        val tunnels = GlobalContext.get().get<TunnelRepository>()
        val profiles = GlobalContext.get().get<RoomRoutingProfileRepository>()
        val manager = GlobalContext.get().get<DatAssetManager>()
        val config = File(app.noBackupFilesDir, "geo-routing-lab.conf").readText()
        val name = "HEV teardown ${SystemClock.elapsedRealtime()}"
        tunnels.save(TunnelConfig(name = name, quickConfig = config))
        val tunnel = checkNotNull(tunnels.findByTunnelName(name))
        val site = retryDatConflict { importLabAsset(app, manager, "v2fly-geosite.dat", DatType.GEOSITE) }
        val profile = profiles.save(RoutingProfileDraft(
            name = name,
            defaultAction = RoutingAction.BLOCK,
            unknownDomainPolicy = UnknownDomainPolicy.CONTINUE,
            rules = listOf(
                RoutingRule(RoutingRuleType.GEOSITE, "google", RoutingAction.BLOCK, assetId = site),
                RoutingRule(RoutingRuleType.FULL, "youtube.test", RoutingAction.VPN),
                RoutingRule(RoutingRuleType.IP, real4, RoutingAction.VPN),
            ),
        ))
        try {
            profiles.assign(tunnel.id, profile.id)
            profiles.setEnabled(tunnel.id, true)
            val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
            coordinator.applySavedRouting(tunnel.id, initializeLedger = !marker.exists(), labNetwork = labNetwork)
            verifyApplyTeardown(instrument, profiles, coordinator, tunnel, labNetwork, real4, peer4, site,
                systemStop = args.getString("anrExtra")?.takeIf { it == "revoke" || it == "destroy" })
        } finally {
            withContext(NonCancellable) {
                coordinator.stopTunnel(tunnel.id)
                profiles.setEnabled(tunnel.id, false)
                profiles.assign(tunnel.id, null)
                profiles.delete(profile.id, profile.revision)
                retryDatConflict { manager.deleteAsset(site) }
                tunnels.delete(tunnel)
            }
        }
    }

    private suspend fun <T> retryDatConflict(operation: suspend () -> T): T {
        repeat(5) {
            try {
                return operation()
            } catch (failure: DatException) {
                if (failure.code != DatError.Conflict) throw failure
                delay(200)
            }
        }
        return operation()
    }

    private suspend fun verifyApplyTeardown(
        instrument: Instrumentation,
        profiles: RoomRoutingProfileRepository,
        coordinator: TunnelCoordinator,
        tunnel: TunnelConfig,
        labNetwork: RoutingLabNetwork,
        real4: String,
        peer4: String,
        v2flyAssetId: String,
        systemStop: String?,
    ): Unit = coroutineScope {
        val app = instrument.targetContext
        val port = 18426
        val cm = app.getSystemService(ConnectivityManager::class.java)
        fun vpn() = cm.allNetworks.singleOrNull { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        suspend fun awaitActive() = withTimeout(20_000) {
            while (profiles.runtimeStatus(tunnel.id)?.state != RoutingRuntimeState.Active) delay(50)
        }
        suspend fun apply() = coordinator.applySavedRouting(tunnel.id, false, labNetwork)
        fun wifiAvailable() = cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        fun setWifi(action: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrument.uiAutomation.executeShellCommand("svc wifi $action"),
            ).use { it.readBytes() }
        }

        awaitActive()
        val originalVpn = requireNotNull(vpn())
        val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
        val namespace = journalNamespace(marker.readBytes())
        val manager = GlobalContext.get().get<DatAssetManager>()
        val tag = "anr-apply-${SystemClock.elapsedRealtime()}"
        val assetIds = checkNotNull(profiles.runtimeStatus(tunnel.id)).revision.datVersions.keys
        assertEquals(setOf(v2flyAssetId), assetIds)
        val fakeIp = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
        val runtime = BackendRuntime.requireManager().getOrCreateVpnRuntime()
        // The fixture holds the same call site that normally joins HEV. Release it even if Main stalls.
        val stopField = runtime.javaClass.getDeclaredField("stopRoutedHevWorker").apply { isAccessible = true }
        val realStop = stopField.get(runtime)
        val probes = listOf("tcp", "udp").map { protocol ->
            launch(Dispatchers.IO) {
                var sequence = 0
                while (isActive) {
                    val reply = try {
                        echo(protocol, real4, port, "$tag-live-$protocol-${sequence++}")
                    } catch (_: IOException) {
                        null
                    }
                    if (reply != null) assertEquals(peer4, source(reply))
                    delay(30)
                }
            }
        }
        try {
            for (protocol in listOf("tcp", "udp")) {
                assertEquals(peer4, source(retry { echo(protocol, real4, port, "$tag-before-$protocol") }))
            }
            if (systemStop != null) {
                val failStop: () -> Boolean = { false }
                stopField.set(runtime, failStop)
                try {
                    assertTrue(withContext(Dispatchers.Main) { runCatching { apply() } }.isFailure)
                    assertEquals(RoutingRuntimeState.Blocked, profiles.runtimeStatus(tunnel.id)?.state)
                    assertEquals(originalVpn, vpn())
                    withContext(Dispatchers.IO) { expectBlocked { echo("tcp", real4, port, "$tag-held-error") } }
                } finally {
                    stopField.set(runtime, realStop)
                }
                apply()
                awaitActive()
                Log.i(TAG, "ANR_APPLY_RECOVERED_AFTER_STOP_FAILURE tag=$tag")

                // Make the next native runtime reject a missing ledger while the old TUN still captures.
                val ledger = File(app.noBackupFilesDir, "geo-routing-v1/allocations")
                val backup = File(ledger.parentFile, "$tag-allocations")
                check(ledger.renameTo(backup))
                try {
                    apply()
                    withTimeout(10_000) {
                        while (profiles.runtimeStatus(tunnel.id)?.state != RoutingRuntimeState.Blocked) delay(50)
                    }
                    assertEquals(originalVpn, vpn())
                    assertTrue(!TProxyService.TProxyIsRunning())
                    withContext(Dispatchers.IO) { expectBlocked { echo("udp", real4, port, "$tag-held-start-failed") } }
                } finally {
                    check(backup.renameTo(ledger))
                }
                apply()
                awaitActive()
                Log.i(TAG, "ANR_APPLY_RECOVERED_AFTER_START_FAILURE tag=$tag")
            }
            for (stopDuringApply in listOf(false, true)) {
                val entered = CompletableDeferred<Long>()
                val release = CountDownLatch(1)
                val holdStop: () -> Boolean = {
                    check(Looper.myLooper() != Looper.getMainLooper())
                    // The Stop following the held Apply can call the same fixture after it is released.
                    entered.complete(SystemClock.elapsedRealtime())
                    check(release.await(15, TimeUnit.SECONDS)) { "Test did not release HEV teardown" }
                    TProxyService.TProxyStopService()
                }
                stopField.set(runtime, holdStop)
                val applying = async(Dispatchers.Main) { runCatching { apply() } }
                val cancelAndSwitch = systemStop != null && !stopDuringApply
                try {
                    val started = withTimeout(15_000) { entered.await() }
                    if (cancelAndSwitch) {
                        applying.cancel()
                        assertTrue(wifiAvailable())
                        try {
                            setWifi("disable")
                            withTimeout(4_000) { while (wifiAvailable()) delay(100) }
                            Log.i(TAG, "ANR_APPLY_NETWORK_CHANGED tag=$tag")
                        } finally {
                            setWifi("enable")
                        }
                    }
                    val stopping = if (stopDuringApply) {
                        // Pause probes before User Stop removes the VPN and restores ordinary connectivity.
                        probes.forEach { it.cancelAndJoin() }
                        async(Dispatchers.Main) {
                            when (systemStop) {
                                "revoke" -> (runtime as VpnService).onRevoke()
                                // The OS remains bound while the test TUN is open, so invoke
                                // the lifecycle callback to simulate destruction at this point.
                                "destroy" -> (runtime as VpnService).onDestroy()
                                else -> coordinator.stopTunnel(tunnel.id)
                            }
                        }
                    } else null
                    val queuedApply = if (stopDuringApply || cancelAndSwitch) null else async(Dispatchers.Main) { apply() }
                    val blocked = async(Dispatchers.IO) {
                        for (protocol in listOf("tcp", "udp")) {
                            expectBlocked { echo(protocol, real4, port, "$tag-held-$stopDuringApply-$protocol") }
                        }
                    }
                    var maxDispatchMillis = 0L
                    repeat(22) {
                        val posted = SystemClock.elapsedRealtime()
                        val executed = withTimeout(750) {
                            withContext(Dispatchers.Main) {
                                ActivityLifecycleMonitorRegistry.getInstance()
                                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
                                    .single().window.decorView.postInvalidateOnAnimation()
                                SystemClock.elapsedRealtime()
                            }
                        }
                        maxDispatchMillis = maxOf(maxDispatchMillis, executed - posted)
                        assertEquals(originalVpn, vpn())
                        assertTrue(!applying.isCompleted)
                        delay(250)
                    }
                    blocked.await()
                    assertTrue(manager.assets().filter { it.asset.id in assetIds }.all { it.runtimeVersions.isNotEmpty() })
                    if (stopping != null && systemStop == null) assertTrue(!stopping.isCompleted)
                    if (queuedApply != null) assertTrue(!queuedApply.isCompleted)
                    Log.i(TAG, "ANR_APPLY tag=$tag heldMs=${SystemClock.elapsedRealtime() - started} " +
                        "mainMaxMs=$maxDispatchMillis stopQueued=$stopDuringApply vpn=${originalVpn.networkHandle}")
                    release.countDown()
                    if (cancelAndSwitch) {
                        applying.join()
                        assertTrue(applying.isCancelled)
                    } else {
                        val applied = applying.await()
                        when (systemStop) {
                            "revoke", "destroy" -> assertTrue(applied.isFailure)
                            else -> applied.getOrThrow()
                        }
                    }
                    queuedApply?.await()
                    if (stopping != null) {
                        stopping.await()
                    } else {
                        awaitActive()
                        assertEquals(originalVpn, vpn())
                        stopField.set(runtime, realStop)
                        val repeatStarted = SystemClock.elapsedRealtime()
                        withContext(Dispatchers.Main) { apply() }
                        awaitActive()
                        assertEquals(originalVpn, vpn())
                        assertEquals(namespace, journalNamespace(marker.readBytes()))
                        assertEquals(fakeIp, retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) })
                        for (protocol in listOf("tcp", "udp")) {
                            assertEquals(peer4, source(retry { echo(protocol, real4, port, "$tag-after-$protocol") }))
                        }
                        report("apply-without-fixture", repeatStarted)
                    }
                } finally {
                    release.countDown()
                    withContext(NonCancellable) { applying.join() }
                    stopField.set(runtime, realStop)
                }
            }
            withTimeout(10_000) {
                while (vpn() != null || TProxyService.TProxyIsRunning() ||
                    profiles.runtimeStatus(tunnel.id) != null) delay(100)
            }
            assertEquals(null, profiles.runtimeStatus(tunnel.id))
            assertTrue(manager.assets().filter { it.asset.id in assetIds }.all { it.runtimeVersions.isEmpty() })
            Log.i(TAG, "ANR_APPLY_STOPPED tag=$tag systemStop=$systemStop vpn=null hev=false runtime=null datLeases=0")
            if (systemStop == "destroy") (runtime as VpnService).stopSelf()
        } finally {
            probes.forEach { it.cancelAndJoin() }
        }
    }

    private suspend fun verifyNetworkRecovery(
        instrument: Instrumentation,
        profiles: RoomRoutingProfileRepository,
        coordinator: TunnelCoordinator,
        tunnel: TunnelConfig,
        labNetwork: RoutingLabNetwork,
        real4: String,
        peer4: String,
        peer6: String?,
        vpn4: String,
        vpn6: String,
        direct4: String,
        blocked4: String,
        blocked6: String,
        port: Int,
    ) = coroutineScope {
        val app = instrument.targetContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        fun vpn() = cm.allNetworks.singleOrNull { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrument.uiAutomation.executeShellCommand(command),
            ).bufferedReader().use { it.readText() }
        }
        suspend fun awaitState(state: RoutingRuntimeState) = withTimeout(20_000) {
            while (profiles.runtimeStatus(tunnel.id)?.state != state) delay(100)
        }
        val originalVpn = requireNotNull(vpn())
        val originalRevision = requireNotNull(profiles.runtimeStatus(tunnel.id)).revision
        val prefix = "switch-${SystemClock.elapsedRealtime()}"
        val probes = listOf(
            Triple("vpn-literal", "tcp", real4),
            Triple("vpn-literal", "udp", real4),
            Triple("vpn-fake", "tcp", vpn4),
            Triple("vpn-fake6", "udp", vpn6),
            Triple("block-fake", "tcp", blocked4),
            Triple("block-fake6", "udp", blocked6),
            Triple("direct-fake", "tcp", direct4),
        ).map { (kind, protocol, destination) ->
            launch(Dispatchers.IO) {
                var sequence = 0
                while (isActive) {
                    val token = "$prefix-$kind-$protocol-${sequence++}"
                    val reply = try { echo(protocol, destination, port, token) } catch (_: IOException) { null }
                    if (reply != null) {
                        val from = source(reply)
                        Log.i(TAG, "TRANSITION $token source=$from")
                        when {
                            kind == "vpn-fake6" -> assertEquals(token, peer6, from)
                            kind.startsWith("vpn") -> assertEquals(token, peer4, from)
                            kind == "direct-fake" -> assertNotEquals(token, peer4, from)
                            kind.startsWith("block") -> error("Blocked request reached server: $token")
                        }
                    }
                    delay(100)
                }
            }
        }
        val ledger = File(app.noBackupFilesDir, "geo-routing-v1/allocations")
        val backup = File(ledger.parentFile, "network-test-allocations")
        val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
        val namespace = journalNamespace(marker.readBytes())
        try {
            // The test runner restores global Wi-Fi and mobile-data settings after the run.
            shell("svc data disable")
            delay(800)
            repeat(2) { round ->
                Log.i(TAG, "TRANSITION down $round $prefix")
                shell("svc wifi disable")
                awaitState(RoutingRuntimeState.WaitingForNetwork)
                assertEquals(originalVpn, vpn())
                assertTrue(!TProxyService.TProxyIsRunning())
                if (round == 1) assertTrue(ledger.renameTo(backup))
                shell("svc wifi enable")
                if (round == 1) {
                    awaitState(RoutingRuntimeState.Blocked)
                    assertTrue(!TProxyService.TProxyIsRunning())
                    assertEquals(originalVpn, vpn())
                    assertTrue(backup.renameTo(ledger))
                    // Fixing the failed prerequisite does not cause a retry loop on this topology.
                    delay(500)
                    assertEquals(RoutingRuntimeState.Blocked, profiles.runtimeStatus(tunnel.id)?.state)
                    shell("svc wifi disable")
                    awaitState(RoutingRuntimeState.WaitingForNetwork)
                    shell("svc wifi enable")
                }
                awaitState(RoutingRuntimeState.Active)
                assertEquals(originalVpn, vpn())
                assertEquals(originalRevision.sessionId, profiles.runtimeStatus(tunnel.id)?.revision?.sessionId)
                assertEquals(originalRevision.datVersions, profiles.runtimeStatus(tunnel.id)?.revision?.datVersions)
                assertEquals(namespace, journalNamespace(marker.readBytes()))
                expectBlocked { echo("tcp", vpn4, port, "$prefix-stale-$round") }
                assertEquals(vpn4, retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) })
                assertEquals(vpn6, retry { dns("2001:db8::53", true, "youtube.test", 28).address(28) })
                assertEquals(direct4, retry { dns("198.18.0.2", false, "direct.test", 1).address(1) })
                assertEquals(peer4, source(retry { echo("tcp", vpn4, port, "$prefix-recovered-$round") }))
                assertNotEquals(peer4, source(retry { echo("tcp", direct4, port, "$prefix-direct-recovered-$round") }))
                Log.i(TAG, "TRANSITION recovered $round $prefix")
            }

            // Confirm Android exposes two usable Networks before exercising an emulated handover.
            fun physical(transport: Int) = cm.allNetworks.firstOrNull { candidate ->
                val caps = cm.getNetworkCapabilities(candidate)
                caps?.hasTransport(transport) == true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
            }
            shell("svc data enable")
            val mobile = withTimeout(20_000) {
                while (physical(NetworkCapabilities.TRANSPORT_CELLULAR) == null) delay(100)
                requireNotNull(physical(NetworkCapabilities.TRANSPORT_CELLULAR))
            }
            val wifi = requireNotNull(physical(NetworkCapabilities.TRANSPORT_WIFI))
            assertNotEquals(wifi, mobile)
            assertNotEquals(cm.getLinkProperties(wifi)?.interfaceName, cm.getLinkProperties(mobile)?.interfaceName)
            Log.i(TAG, "TRANSITION handover-wifi-to-mobile wifi=$wifi mobile=$mobile $prefix")
            shell("svc wifi disable")
            awaitState(RoutingRuntimeState.Reconnecting)
            awaitState(RoutingRuntimeState.Active)
            assertTrue(physical(NetworkCapabilities.TRANSPORT_WIFI) == null)
            assertEquals(originalVpn, vpn())
            assertEquals(peer4, source(retry { echo("udp", real4, port, "$prefix-mobile-vpn") }))
            assertEquals(direct4, retry { dns("198.18.0.2", false, "direct.test", 1).address(1) })
            assertNotEquals(peer4, source(retry { echo("tcp", direct4, port, "$prefix-mobile-direct") }))
            shell("svc wifi enable")
            awaitState(RoutingRuntimeState.Reconnecting)
            awaitState(RoutingRuntimeState.Active)
            assertTrue(physical(NetworkCapabilities.TRANSPORT_WIFI) != null)
            assertEquals(originalVpn, vpn())
            assertEquals(peer4, source(retry { echo("tcp", real4, port, "$prefix-wifi-vpn") }))
            Log.i(TAG, "TRANSITION handover-mobile-to-wifi mobile=$mobile wifi=${physical(NetworkCapabilities.TRANSPORT_WIFI)} $prefix")
            shell("svc data disable")

            val rejectedLockdown = coordinator.applyLockdownSettings(LockdownSettings())
            assertTrue(rejectedLockdown.isFailure)
            assertEquals(originalVpn, vpn())
            assertEquals(RoutingRuntimeState.Active, profiles.runtimeStatus(tunnel.id)?.state)

            probes.last().cancelAndJoin()
            val profile = requireNotNull(profiles.get(originalRevision.profileId))
            val changed = profiles.moveRule(profile.id, profile.revision, profile.rules[3].id, 0)
            assertTrue(ledger.renameTo(backup))
            Log.i(TAG, "TRANSITION apply-failing $prefix")
            coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
            awaitState(RoutingRuntimeState.Blocked)
            assertEquals(originalVpn, vpn())
            assertTrue(!TProxyService.TProxyIsRunning())
            assertTrue(backup.renameTo(ledger))
            Log.i(TAG, "TRANSITION apply-retry $prefix")
            coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
            awaitState(RoutingRuntimeState.Active)
            assertEquals(originalVpn, vpn())
            assertEquals(changed.revision, profiles.runtimeStatus(tunnel.id)?.revision?.revision)
            val fresh = retry { dns("198.18.0.2", false, "direct.test", 1).address(1) }
            assertEquals(direct4, fresh)
            assertEquals(peer4, source(retry { echo("tcp", fresh, port, "$prefix-applied-policy") }))
            assertEquals(namespace, journalNamespace(marker.readBytes()))
        } finally {
            probes.forEach { it.cancel() }
            probes.forEach { it.cancelAndJoin() }
            if (backup.exists()) check(backup.renameTo(ledger))
            shell("svc wifi enable")
        }

        // Stop while capture is waiting. The next physical network must not revive the runtime.
        shell("svc wifi disable")
        try {
            awaitState(RoutingRuntimeState.WaitingForNetwork)
            shell("svc wifi enable")
            awaitState(RoutingRuntimeState.Reconnecting)
            coordinator.stopTunnel(tunnel.id)
        } finally {
            shell("svc wifi enable")
        }
        delay(2_000)
        assertTrue(profiles.runtimeStatus(tunnel.id) == null)
        assertTrue(!TProxyService.TProxyIsRunning())
        assertTrue(vpn() == null)
        shell("svc wifi disable")
        try {
            withTimeout(20_000) {
                while (cm.allNetworks.any { network ->
                    cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                }) delay(100)
            }
            coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
            awaitState(RoutingRuntimeState.WaitingForNetwork)
            assertTrue(!TProxyService.TProxyIsRunning())
        } finally {
            shell("svc wifi enable")
        }
        awaitState(RoutingRuntimeState.Active)
        assertEquals(peer4, source(retry { echo("udp", real4, port, "$prefix-manual-start") }))
    }

    private suspend fun verifyUnavailablePeer(
        app: Context, peer4: String, real4: String, blocked4: String, direct4: String, echoPort: Int,
    ) {
        val ack = File(app.filesDir, "geo-lab-peer-ack")
        try {
            requestPeerState(ack, "down", peer4)
            for (protocol in listOf("tcp", "udp")) {
                expectBlocked { echo(protocol, real4, echoPort, "peer-down-vpn-$protocol-$peer4") }
                expectBlocked { echo(protocol, blocked4, echoPort, "peer-down-block-$protocol-$peer4") }
                assertNotEquals(peer4, source(echo(protocol, direct4, echoPort, "peer-down-direct-$protocol-$peer4")))
            }
        } finally {
            requestPeerState(ack, "up", peer4)
            ack.delete()
        }
        assertEquals(peer4, source(retry { echo("tcp", real4, echoPort, "peer-up-$peer4") }))
    }

    private suspend fun verifyAutoDatFailure(
        app: Context, args: Bundle, profiles: RoomRoutingProfileRepository, tunnel: TunnelConfig,
        real4: String, peer4: String, echoPort: Int, autoPeer: Boolean,
    ) {
        val manager = GlobalContext.get().get<DatAssetManager>()
        val url = requireNotNull(args.getString("datFixtureUrl")).trimEnd('/')
        val urlAsset = manager.addUrl("Unavailable automatic DAT fixture", DatType.GEOSITE, "$url/update")
        val asset = manager.setUpdatePolicy(urlAsset.id, DatUpdatePolicy(automatic = true))
        val ack = File(app.filesDir, "geo-lab-peer-ack")
        try {
            if (autoPeer) {
                assertEquals(peer4, source(retry { echo("tcp", real4, echoPort, "before-auto-peer-off") }))
                requestPeerState(ack, "down", peer4)
            }
            DatAutoUpdateAndroidTest.runBackgroundWorker(app, asset, cancelAfterStart = autoPeer)
            val failed = manager.assets().single { it.asset.id == asset.id }.asset
            if (!autoPeer) assertEquals(DatError.UnsafeSource, failed.lastError)
            else assertTrue(failed.lastError in setOf(DatError.NetworkUnavailable, DatError.Timeout))
            assertTrue(failed.versions.isEmpty())
            assertEquals(RoutingRuntimeState.Active, profiles.runtimeStatus(tunnel.id)?.state)
            Log.i(TAG, "DAT_AUTO_REJECTED ${failed.lastError}")
        } finally {
            if (autoPeer) requestPeerState(ack, "up", peer4)
            ack.delete()
            manager.deleteAsset(asset.id)
        }
    }

    private suspend fun requestPeerState(ack: File, state: String, peer4: String) {
        ack.delete()
        Log.i(TAG, "PEER_REQUEST $state $peer4")
        withTimeout(20_000) {
            while (ack.takeIf { it.isFile }?.readText()?.trim() != state) delay(100)
        }
    }

    private fun useHttpsFixtureDownloader(app: Context) {
        val koin = GlobalContext.get()
        val database = koin.get<AppDatabase>()
        koin.declare(DatAssetManager(app, Dispatchers.IO, DatAssetManagerAndroidTest().fixtureDownloader(),
            roomDatProfileReferences(database)))
    }

    private suspend fun prepareHttpsAsset(app: Context, manager: DatAssetManager, base: String): String {
        val source = manager.addUrl("Live HTTPS routing fixture", DatType.GEOSITE, "${base.trimEnd('/')}/managed")
        val file = File(app.noBackupFilesDir, "geo-routing-dat/geosite.dat")
            .copyTo(DatAssetManagerAndroidTest.document(app, "routing-lab-https.dat"), overwrite = true)
        return manager.importDocument(DatAssetManagerAndroidTest.uri(app, file), source.name, assetId = source.id).id
    }

    private suspend fun verifyHttpsApply(
        app: Context, coordinator: TunnelCoordinator, profiles: RoomRoutingProfileRepository,
        tunnel: TunnelConfig, labNetwork: RoutingLabNetwork, peer4: String, echoPort: Int,
        automatic: Boolean,
    ) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val vpn = requireNotNull(cm.activeNetwork)
        val manager = GlobalContext.get().get<DatAssetManager>()
        val original = manager.assets().single { it.asset.name == "Live HTTPS routing fixture" }.asset
        val originalVersion = requireNotNull(original.activeVersionId)
        val before = requireNotNull(profiles.runtimeStatus(tunnel.id))
        assertEquals(originalVersion, before.revision.datVersions[original.id])
        val service = "198.18.0.2"
        val fake = retry { dns(service, false, "direct.test", 1).address(1) }
        val directSource = source(echo("tcp", fake, echoPort, "before-https-update"))
        assertNotEquals(peer4, directSource)
        val marker = File(app.noBackupFilesDir, "geo-routing-v1.initialized")
        val namespace = journalNamespace(marker.readBytes())

        if (automatic) showRoutingScreen(app, tunnel.id)
        val updated = if (automatic) {
            val scheduled = manager.setUpdatePolicy(original.id, DatUpdatePolicy(automatic = true))
            try {
                DatAutoUpdateAndroidTest.runBackgroundWorker(app, scheduled)
                manager.assets().single { it.asset.id == original.id }.asset
            } finally {
                manager.setUpdatePolicy(original.id, DatUpdatePolicy())
            }
        } else manager.update(original.id)
        val next = requireNotNull(updated.activeVersionId)
        assertNotEquals(originalVersion, next)
        assertEquals("\"lab-v2\"", updated.versions.single { it.id == next }.etag)
        val pending = requireNotNull(profiles.runtimeStatus(tunnel.id))
        assertEquals(RoutingRuntimeState.PendingRestart, pending.state)
        assertEquals(before.revision, pending.revision)
        if (automatic) assertRoutingLabel(app, R.string.geo_pending)
        val error = runCatching { manager.deleteVersion(original.id, originalVersion) }.exceptionOrNull() as? DatException
        assertEquals(DatError.AssetInUse, error?.code)
        assertEquals(fake, retry { dns(service, false, "direct.test", 1).address(1) })
        assertEquals(directSource, source(echo("tcp", fake, echoPort, "pending-https-update")))

        coordinator.applySavedRouting(tunnel.id, initializeLedger = false, labNetwork = labNetwork)
        withTimeout(15_000) {
            while (profiles.runtimeStatus(tunnel.id)?.state != RoutingRuntimeState.Active) delay(100)
        }
        assertEquals(next, profiles.runtimeStatus(tunnel.id)?.revision?.datVersions?.get(original.id))
        if (automatic) assertRoutingLabel(app, R.string.geo_active)
        assertEquals(vpn, cm.activeNetwork)
        assertEquals(namespace, journalNamespace(marker.readBytes()))
        assertEquals(fake, retry { dns(service, false, "direct.test", 1).address(1) })
        assertEquals(peer4, source(echo("tcp", fake, echoPort, "applied-https-update")))
        Log.i(TAG, "HTTPS_APPLY automatic=$automatic oldSource=$directSource newSource=$peer4 fake=$fake vpn=$vpn")
    }

    private suspend fun showRoutingScreen(app: Context, id: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
            activity.setContent {
                val backStack = rememberNavBackStack(Route.GeoTunnel(id))
                CompositionLocalProvider(LocalNavController provides NavController(backStack, true)) {
                    TunnelRoutingScreen(id)
                }
            }
        }
        assertRoutingLabel(app, R.string.geo_active)
    }

    private suspend fun assertRoutingLabel(app: Context, label: Int) {
        val text = app.getString(label)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun labels(node: android.view.accessibility.AccessibilityNodeInfo?): List<String> {
            if (node == null) return emptyList()
            return listOfNotNull(node.text?.toString()) +
                (0 until node.childCount).flatMap { labels(node.getChild(it)) }
        }
        val rendered = withTimeoutOrNull(10_000) {
            while (text !in labels(automation.rootInActiveWindow)) delay(100)
            true
        }
        assertTrue("Expected \"$text\", screen text: ${labels(automation.rootInActiveWindow)}", rendered == true)
    }

    private suspend fun prepareDnsMode(args: Bundle): (suspend () -> Unit)? {
        val mode = args.getString("dnsMode") ?: return null
        val repository = GlobalContext.get().get<RoomDnsSettingsRepository>()
        val previous = repository.getDnsSettings()
        repository.upsert(previous.copy(
            tunnelDnsMode = when (mode) {
                "local" -> TunnelDnsMode.AllLocal
                "split" -> TunnelDnsMode.Split
                else -> TunnelDnsMode.Encrypted
            },
            tunnelDnsProtocol = when (mode) {
                "dot" -> TunnelDnsProtocol.Dot
                "split" -> TunnelDnsProtocol.Plain
                else -> TunnelDnsProtocol.Doh
            },
            tunnelDnsEndpoint = args.getString("dnsEndpoint"),
            localSuffixes = args.getString("localDnsName", "example.com"),
        ))
        // Room propagates the change to the coordinator's snapshot asynchronously.
        delay(500)
        return { repository.upsert(previous) }
    }

    private suspend fun runDnsHttpsScenario(
        scenario: String, args: Bundle, app: Context, peer4: String, peer6: String?, echoPort: Int,
    ): Boolean {
        when (scenario) {
            "dns-https" -> verifyDnsAndDatSource(app, peer4, peer6, echoPort)
            "dns-mode" -> verifyDnsMode(requireNotNull(args.getString("dnsMode")), args.getString("localDnsName", "example.com"))
            "dat-https" -> DatAssetManagerAndroidTest().verifyHttpsFixture()
            "dat-public" -> DatAssetManagerAndroidTest().verifyPublicHttps(requireNotNull(args.getString("datHttpsUrl")))
            "dat-network" -> {
                val shell = InstrumentationRegistry.getInstrumentation().uiAutomation
                try {
                    DatAssetManagerAndroidTest().verifyInterruptedHttps {
                        shell.executeShellCommand("svc wifi disable").close()
                    }
                } finally {
                    shell.executeShellCommand("svc wifi enable").close()
                }
            }
            "dns-outage" -> {
                val response = retry { dns("198.18.0.2", false, "peer-down.test", 1, timeout = 6500) }
                assertEquals(DnsReply(2, emptyMap()), response)
                DatAssetManagerAndroidTest().verifyUnreachableHttps()
            }
            "dns-generation" -> verifyDnsGeneration(app)
            "dat-block" -> DatAssetManagerAndroidTest().verifyUnreachableHttps()
            "private-dns" -> {
                val fake = retry { dns("198.18.0.2", false, "youtube.test", 1).address(1) }
                val connectivity = app.getSystemService(ConnectivityManager::class.java)
                val privateDns = connectivity.getLinkProperties(connectivity.activeNetwork)
                val system = runCatching { InetAddress.getAllByName("youtube.test").map { it.hostAddress } }
                Log.i(TAG, "PRIVATE_DNS active=${privateDns?.isPrivateDnsActive} name=${privateDns?.privateDnsServerName} " +
                    "raw=$fake system=${system.getOrNull()} error=${system.exceptionOrNull()?.javaClass?.simpleName}")
            }
            else -> return false
        }
        return true
    }

    private suspend fun verifyDnsGeneration(app: Context) = coroutineScope {
        val service = "198.18.0.2"
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val instrument = InstrumentationRegistry.getInstrumentation()
        fun wifi(enabled: Boolean) {
            instrument.uiAutomation.executeShellCommand("svc wifi " + if (enabled) "enable" else "disable").close()
        }
        fun wifiPresent() = cm.allNetworks.any {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        assertTrue("Start with both lab underlays available and Wi-Fi selected", wifiPresent())
        val vpn = requireNotNull(cm.activeNetwork)
        retry { dns(service, false, "youtube.test", 1).address(1) }
        val pending = async(Dispatchers.IO) {
            runCatching { dns(service, false, "generation.test", 1, timeout = 6500) }
        }
        try {
            delay(450)
            assertTrue(!pending.isCompleted)
            wifi(false)
            withTimeout(12_000) {
                while (wifiPresent()) delay(100)
            }
            assertTrue(pending.await().getOrNull()?.answers.isNullOrEmpty())
            val fresh = retry { dns(service, false, "generation.test", 1, timeout = 6500).address(1) }
            assertTrue(fresh.startsWith("198."))
            assertEquals(vpn, cm.activeNetwork)
            Log.i(TAG, "DNS_GENERATION old request discarded, new address=$fresh vpn=$vpn")
        } finally {
            wifi(true)
        }
    }

    private suspend fun verifyDnsMode(mode: String, localName: String) {
        val service = "198.18.0.2"
        val name = if (mode == "doh" || mode == "dot") "one.one.one.one" else localName
        if (mode == "tls-error") {
            assertEquals(DnsReply(2, emptyMap()), retry { dns(service, false, name, 1, timeout = 6500) })
            Log.i(TAG, "DNS_MODE $mode SERVFAIL")
            return
        }
        val ipv4 = retry { dns(service, false, name, 1, timeout = 6500).address(1) }
        val ipv6 = retry { dns(service, true, name, 28, timeout = 6500).address(28) }
        assertTrue(ipv4.startsWith("198."))
        assertTrue(ipv6.startsWith("fd92:47d5:2c3a:5:"))
        if (mode == "split") {
            assertTrue(dns(service, true, "youtube.test", 1).address(1).startsWith("198."))
            assertEquals(DnsReply(3, emptyMap()), dns(service, false, "missing.test", 1))
        }
        Log.i(TAG, "DNS_MODE $mode $name $ipv4 $ipv6")
    }

    private suspend fun verifyDnsAndDatSource(app: Context, peer4: String, peer6: String?, echoPort: Int) {
        val service = "198.18.0.2"
        val fixture = kotlin.io.path.createTempDirectory(app.cacheDir.toPath(), "dns-https-").toFile()
        val isolated = object : android.content.ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = fixture
        }
        try {
            val vpn4 = retry { dns(service, false, "youtube.test", 1).address(1) }
            val vpn6 = dns("2001:db8::53", true, "youtube.test", 28).address(28)
            assertEquals(peer4, source(echo("tcp", vpn4, echoPort, "dns-https-vpn")))
            assertEquals(peer6, source(echo("tcp", vpn6, echoPort, "dns-https-vpn6")))
            assertTrue(dns(service, true, "alias.test", 1).address(1).startsWith("198."))
            assertTrue(dns(service, false, "truncated.test", 1).address(1).startsWith("198."))
            assertEquals(DnsReply(3, emptyMap()), dns(service, false, "missing.test", 1))
            assertEquals(DnsReply(0, emptyMap()), dns(service, false, "nodata.test", 28))
            assertEquals(DnsReply(2, emptyMap()), dns(service, false, "timeout.test", 1, timeout = 6500))
            val direct = dns(service, false, "direct.test", 1).address(1)
            assertNotEquals(peer4, source(echo("tcp", direct, echoPort, "dns-https-direct")))
            val blocked = dns(service, false, "blocked.test", 1).address(1)
            expectBlocked { echo("tcp", blocked, echoPort, "dns-https-block") }
            val manager = DatAssetManager(isolated)
            for (host in listOf("youtube.test", "direct.test", "blocked.test")) {
                val resolved = InetAddress.getAllByName(host)
                assertTrue(resolved.any { it.hostAddress?.startsWith("198.") == true })
                val asset = manager.addUrl(host, DatType.GEOSITE, "https://$host/geosite.dat")
                val error = runCatching { manager.update(asset.id) }.exceptionOrNull() as? DatException
                assertEquals(host, DatError.UnsafeSource, error?.code)
                assertEquals(null, manager.assets().single { it.asset.id == asset.id }.asset.activeVersionId)
                Log.i(TAG, "DAT $host addresses=${resolved.map { it.hostAddress }} error=${error?.code}")
            }
        } finally {
            check(fixture.deleteRecursively())
        }
    }

    private fun journalNamespace(bytes: ByteArray): String {
        val magic = "FIP3J\n".encodeToByteArray()
        assertArrayEquals(magic, bytes.copyOfRange(0, magic.size))
        val body = bytes.decodeToString(startIndex = magic.size + 32)
        return JSONObject(body).getJSONArray("Namespace").toString()
    }

    private suspend fun importLabAsset(app: Context, manager: DatAssetManager, file: String, type: DatType): String {
        val document = File(app.noBackupFilesDir, "geo-routing-dat/$file")
            .copyTo(DatAssetManagerAndroidTest.document(app, "routing-lab-$file"), overwrite = true)
        return manager.importDocument(DatAssetManagerAndroidTest.uri(app, document), "Routing lab $file", type).id
    }

    private suspend fun <T> retry(probe: () -> T): T {
        repeat(5) {
            try {
                return probe()
            } catch (_: IOException) {
                delay(400)
            }
        }
        return probe()
    }

    private fun report(name: String, started: Long) {
        Log.i(TAG, "TIMING $name ${SystemClock.elapsedRealtime() - started} ms")
    }

    private fun source(response: String): String =
        InetAddress.getByName(response.substringBefore(' ')).hostAddress.orEmpty()

    private fun expectBlocked(probe: () -> Any) {
        try {
            error("Unexpected reply ${probe()}")
        } catch (_: IOException) {
            // The server log must independently show that it received no matching request.
        }
    }

    private fun echo(proto: String, address: String, port: Int, token: String): String {
        val remote = InetSocketAddress(InetAddress.getByName(address), port)
        return if (proto == "tcp") {
            Socket().use { socket ->
                socket.soTimeout = 1700
                socket.connect(remote, 1700)
                socket.getOutputStream().write(token.encodeToByteArray())
                socket.shutdownOutput()
                val response = socket.getInputStream().readBytes().decodeToString()
                if (response.isEmpty()) throw IOException("TCP closed without an echo")
                response
            }
        } else {
            DatagramSocket().use { socket ->
                socket.soTimeout = 1200
                socket.connect(remote)
                val bytes = token.encodeToByteArray()
                socket.send(DatagramPacket(bytes, bytes.size))
                val reply = DatagramPacket(ByteArray(1024), 1024)
                socket.receive(reply)
                reply.data.decodeToString(endIndex = reply.length)
            }
        }
    }

    private data class DnsReply(val rcode: Int, val answers: Map<Int, String>) {
        fun address(type: Int): String = answers[type] ?: throw IOException("No DNS address: rcode=$rcode")
    }

    private fun dns(address: String, tcp: Boolean, name: String, qtype: Int, timeout: Int = 1700): DnsReply {
        val query = ByteArrayOutputStream()
        DataOutputStream(query).use { out ->
            out.writeShort(12345)
            out.writeShort(256)
            out.writeShort(1)
            repeat(3) { out.writeShort(0) }
            name.split('.').forEach {
                out.writeByte(it.length)
                out.writeBytes(it)
            }
            out.writeByte(0)
            out.writeShort(qtype)
            out.writeShort(1)
        }
        val payload = query.toByteArray()
        val remote = InetSocketAddress(InetAddress.getByName(address), 53)
        val reply = if (tcp) {
            Socket().use {
                it.soTimeout = timeout
                it.connect(remote, timeout)
                DataOutputStream(it.getOutputStream()).apply {
                    writeShort(payload.size)
                    write(payload)
                    flush()
                }
                DataInputStream(it.getInputStream()).let { input ->
                    ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                }
            }
        } else {
            DatagramSocket().use {
                it.soTimeout = timeout
                it.connect(remote)
                it.send(DatagramPacket(payload, payload.size))
                val packet = DatagramPacket(ByteArray(4096), 4096)
                it.receive(packet)
                packet.data.copyOf(packet.length)
            }
        }
        return DataInputStream(reply.inputStream()).use { input ->
            assertEquals(12345, input.readUnsignedShort())
            val rcode = input.readUnsignedShort() and 15
            val questions = input.readUnsignedShort()
            val answers = input.readUnsignedShort()
            input.readInt()
            repeat(questions) {
                skipName(input)
                input.readInt()
            }
            val addresses = buildMap {
                repeat(answers) {
                    skipName(input)
                    val type = input.readUnsignedShort()
                    input.readUnsignedShort()
                    input.readInt()
                    val data = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                    if (type == 1 || type == 28) put(type, InetAddress.getByAddress(data).hostAddress.orEmpty())
                }
            }
            DnsReply(rcode, addresses)
        }
    }

    private fun skipName(input: DataInputStream) {
        while (true) {
            val label = input.readUnsignedByte()
            if (label == 0) return
            if (label and 192 == 192) {
                input.readUnsignedByte()
                return
            }
            input.skipBytes(label)
        }
    }

    private companion object {
        const val TAG = "GeoRuntimeProbe"
    }
}
