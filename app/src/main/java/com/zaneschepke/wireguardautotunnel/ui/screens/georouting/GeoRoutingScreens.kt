package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Route as RouteIcon
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Troubleshoot
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.core.geoRoutingAvailable
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetStatus
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAvailability
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingRuntimeRevision
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingRuntimeState
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfile
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.common.button.SurfaceRow
import com.zaneschepke.wireguardautotunnel.ui.common.sheet.CustomBottomSheet
import com.zaneschepke.wireguardautotunnel.ui.common.sheet.SheetOption
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import kotlinx.coroutines.CancellationException
import org.koin.compose.viewmodel.koinActivityViewModel

internal fun EntryProviderScope<NavKey>.geoRoutingEntries() {
    entry<Route.GeoRouting> { GeoGate { GeoHome() } }
    entry<Route.GeoProfiles> { GeoGate { RoutingProfilesScreen() } }
    entry<Route.GeoEditor> { key -> GeoGate { RoutingEditorScreen(key.profileId) } }
    entry<Route.GeoDatabases> { GeoGate { DatabasesScreen() } }
    entry<Route.GeoDatabase> { key -> GeoGate { DatabaseScreen(key.assetId) } }
    entry<Route.GeoCategories> { key ->
        GeoGate { DatabaseCategoriesScreen(key.assetId, key.versionId) }
    }
    entry<Route.GeoDiagnostics> { GeoGate { GeoDiagnostics() } }
    entry<Route.GeoTunnel> { key -> GeoGate { TunnelRoutingScreen(key.tunnelId) } }
}

@Composable
private fun GeoGate(content: @Composable () -> Unit) {
    // The app scaffold already supplies vertical padding and the system Back button.
    val horizontalInsets =
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Box(Modifier.fillMaxSize().padding(horizontalInsets)) {
        if (geoRoutingAvailable) content()
        else GeoScroll { GeoNotice(R.string.geo_unsupported, error = true) }
    }
}

@Composable
internal fun GeoScroll(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
internal fun GeoError(@StringRes message: Int, modifier: Modifier = Modifier) {
    Text(
        stringResource(message),
        color = MaterialTheme.colorScheme.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun GeoProgress() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics {
            liveRegion = LiveRegionMode.Polite
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        GeoDescription(stringResource(R.string.geo_loading))
    }
}

@Composable
internal fun GeoFailure(vm: GeoRoutingViewModel) {
    val failure = vm.failure ?: return
    if ((failure as? DatException)?.code == DatError.ChooseType) return
    GeoFormSheet(
        title = stringResource(R.string.geo_error),
        dismiss = vm::clearFailure,
        footer = {
            TextButton(onClick = vm::clearFailure) { Text(stringResource(R.string.geo_ok)) }
        },
    ) {
        GeoError(failure.geoMessage(), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
internal fun GeoConfirm(
    @StringRes title: Int,
    @StringRes message: Int,
    @StringRes action: Int,
    dismiss: () -> Unit,
    confirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(message)) },
        confirmButton = {
            val color =
                if (action == R.string.geo_delete) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary
            TextButton(onClick = confirm) { Text(stringResource(action), color = color) }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.geo_cancel)) }
        },
    )
}

@Composable
internal fun GeoField(
    value: String,
    change: (String) -> Unit,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    invalid: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = modifier.fillMaxWidth(),
        label = { Text(stringResource(label), color = LocalContentColor.current) },
        singleLine = singleLine,
        isError = invalid,
        leadingIcon = leading,
    )
}

internal fun DatType.label() =
    when (this) {
        DatType.GEOIP -> R.string.geo_rule_geoip
        DatType.GEOSITE -> R.string.geo_rule_geosite
    }

internal fun RoutingRuleType.label() =
    when (this) {
        RoutingRuleType.GEOIP -> R.string.geo_rule_geoip
        RoutingRuleType.GEOSITE -> R.string.geo_rule_geosite
        RoutingRuleType.IP -> R.string.geo_rule_ip
        RoutingRuleType.CIDR -> R.string.geo_rule_cidr
        RoutingRuleType.FULL -> R.string.geo_rule_full
        RoutingRuleType.DOMAIN -> R.string.geo_rule_domain
        RoutingRuleType.KEYWORD -> R.string.geo_rule_keyword
        RoutingRuleType.REGEXP -> R.string.geo_rule_regexp
    }

internal fun RoutingRuntimeState.label() =
    when (this) {
        RoutingRuntimeState.Preparing -> R.string.geo_preparing
        RoutingRuntimeState.WaitingForNetwork -> R.string.geo_waiting_network
        RoutingRuntimeState.Reconnecting -> R.string.geo_reconnecting
        RoutingRuntimeState.Blocked -> R.string.geo_runtime_blocked
        RoutingRuntimeState.Active -> R.string.geo_active
        RoutingRuntimeState.PendingRestart -> R.string.geo_pending
    }

internal fun DatType.icon(): ImageVector =
    when (this) {
        DatType.GEOIP -> Icons.Outlined.SettingsEthernet
        DatType.GEOSITE -> Icons.Outlined.Public
    }

internal fun RoutingRuntimeState.icon(): ImageVector =
    when (this) {
        RoutingRuntimeState.Active -> Icons.Outlined.CheckCircle
        RoutingRuntimeState.Blocked -> Icons.Outlined.ErrorOutline
        RoutingRuntimeState.WaitingForNetwork,
        RoutingRuntimeState.Reconnecting -> Icons.Outlined.Wifi
        RoutingRuntimeState.PendingRestart,
        RoutingRuntimeState.Preparing -> Icons.Outlined.Schedule
    }

@Composable
private fun GeoHome(vm: GeoRoutingViewModel = koinActivityViewModel()) {
    val nav = LocalNavController.current
    val profiles by vm.profileList.collectAsStateWithLifecycle()
    val revisions by vm.profiles.runtimeRevisions.collectAsStateWithLifecycle()
    val assets = vm.assets
    LaunchedEffect(Unit) { vm.refreshAssets() }
    val missingCount = missingDependencyCount(vm, profiles, assets)
    val hasInstalledDat = assets?.any {
        it.asset.activeVersionId != null && it.availability != DatAvailability.MISSING
    }

    GeoScroll {
        if (revisions.isEmpty()) GeoNotice(R.string.geo_inactive)
        revisions
            .distinctBy { it.tunnelId }
            .forEach { revision ->
                val runtime =
                    geoResult(revisions, profiles, assets, revision.tunnelId) {
                        vm.profiles.runtimeStatus(revision.tunnelId)
                    }
                if (runtime.loading) GeoProgress()
                runtime.error?.let { GeoNotice(it.geoMessage(), error = true) }
                runtime.value?.let { status ->
                    GeoBanner(
                        stringResource(status.state.label()),
                        status.state.icon(),
                        error = status.state == RoutingRuntimeState.Blocked,
                    ) {
                        val live = status.revision
                        Text(
                            stringResource(
                                R.string.geo_runtime_revision,
                                profiles?.find { it.id == live.profileId }?.draft?.name
                                    ?: live.profileId,
                                live.revision,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        if (profiles?.isEmpty() == true || hasInstalledDat == false) {
            GeoNotice(R.string.geo_setup, message = stringResource(R.string.geo_setup_steps))
        }
        GeoSection(R.string.geo_manage)
        GeoRow(
            stringResource(R.string.geo_profiles),
            Icons.Outlined.RouteIcon,
            profiles?.let { stringResource(R.string.geo_profile_count, it.size) },
        ) {
            nav.push(Route.GeoProfiles)
        }
        SurfaceRow(
            title = stringResource(R.string.geo_databases),
            leading = { Icon(Icons.Outlined.Dns, null) },
            description = {
                assets?.let { GeoDescription(stringResource(R.string.geo_dat_count, it.size)) }
                if (missingCount > 0) {
                    GeoBadge(
                        stringResource(R.string.geo_missing_count, missingCount),
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            },
            trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
            onClick = { nav.push(Route.GeoDatabases) },
        )
        GeoRow(stringResource(R.string.geo_diagnostics), Icons.Outlined.Troubleshoot) {
            nav.push(Route.GeoDiagnostics)
        }
    }
    GeoFailure(vm)
}

@Composable
private fun GeoDiagnostics(vm: GeoRoutingViewModel = koinActivityViewModel()) {
    val profiles by vm.profileList.collectAsStateWithLifecycle()
    val revisions by vm.profiles.runtimeRevisions.collectAsStateWithLifecycle()
    val tunnels by vm.tunnels.userTunnelsFlow.collectAsStateWithLifecycle(initialValue = null)
    val assets = vm.assets
    LaunchedEffect(Unit) { vm.refreshAssets() }
    GeoScroll {
        if (revisions.isEmpty()) GeoNotice(R.string.geo_inactive)
        revisions
            .distinctBy { it.tunnelId }
            .forEach { entry ->
                val associationFlow =
                    remember(entry.tunnelId) { vm.profiles.observeAssociation(entry.tunnelId) }
                val association by associationFlow.collectAsStateWithLifecycle(initialValue = null)
                val runtime =
                    geoResult(entry, association, profiles, assets) {
                        vm.profiles.runtimeStatus(entry.tunnelId)
                    }
                if (runtime.loading) GeoProgress()
                runtime.error?.let { GeoNotice(it.geoMessage(), error = true) }
                runtime.value?.let { status ->
                    val revision = status.revision
                    val active = profiles?.find { it.id == revision.profileId }
                    val saved = profiles?.find { it.id == association?.profileId }
                    GeoBanner(
                        stringResource(status.state.label()),
                        status.state.icon(),
                        error = status.state == RoutingRuntimeState.Blocked,
                    ) {
                        tunnels
                            ?.find { it.id == entry.tunnelId }
                            ?.let {
                                Text(it.name, style = MaterialTheme.typography.titleSmall)
                            }
                        Text(
                            stringResource(
                                R.string.geo_runtime_revision,
                                active?.draft?.name ?: revision.profileId,
                                revision.revision,
                            ),
                        )
                        saved?.let {
                            Text(stringResource(R.string.geo_selected_revision, it.revision))
                        }
                        if (
                            status.pendingRestart &&
                                status.state != RoutingRuntimeState.PendingRestart
                        ) {
                            Text(stringResource(R.string.geo_pending))
                        }
                        RuntimeDatVersions(revision, assets)
                    }
                }
            }
        val missing = missingDependencyCount(vm, profiles, assets)
        if (missing > 0) {
            GeoBanner(
                stringResource(R.string.geo_missing_count, missing),
                Icons.Outlined.ErrorOutline,
                error = true,
            )
        }
        GeoSection(R.string.geo_compatibility_section)
        GeoRow(
            stringResource(R.string.geo_limits_vpn),
            Icons.Outlined.Security,
            stringResource(R.string.geo_protection_limits),
        )
        GeoRow(
            stringResource(R.string.geo_limits_tunnel_title),
            Icons.Outlined.SettingsEthernet,
            stringResource(R.string.geo_limits_tunnel),
        )
        GeoRow(
            stringResource(R.string.geo_limits_network_title),
            Icons.Outlined.Public,
            stringResource(R.string.geo_limits_network),
        )
        GeoRow(
            stringResource(R.string.geo_limits_dns_title),
            Icons.Outlined.Dns,
            stringResource(R.string.geo_limits_dns),
        )
    }
    GeoFailure(vm)
}

@Composable
private fun missingDependencyCount(
    vm: GeoRoutingViewModel,
    profiles: List<RoutingProfile>?,
    assets: List<DatAssetStatus>?,
): Int =
    geoResult(profiles, assets) {
            profiles.orEmpty().sumOf { profile ->
                vm.profiles.dependencies(profile.id).count { !it.available && it.enabled }
            }
        }
        .value ?: 0

@Composable
internal fun RuntimeDatVersions(revision: RoutingRuntimeRevision, assets: List<DatAssetStatus>?) {
    if (revision.datVersions.isEmpty()) return
    Text(
        stringResource(R.string.geo_runtime_dat_versions),
        style = MaterialTheme.typography.labelLarge,
    )
    SelectionContainer {
        Column {
            revision.datVersions.forEach { (asset, version) ->
                val name = assets?.find { it.asset.id == asset }?.asset?.name ?: asset
                Text(
                    "$name · $version",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current,
                )
            }
        }
    }
}

internal class GeoResult<T> {
    var value by mutableStateOf<T?>(null)
    var error by mutableStateOf<Exception?>(null)
    var loading by mutableStateOf(true)
}

@Composable
internal fun <T> geoResult(vararg keys: Any?, load: suspend () -> T): GeoResult<T> {
    val result = remember(*keys) { GeoResult<T>() }
    LaunchedEffect(result) {
        try {
            result.value = load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            result.error = error
        } finally {
            result.loading = false
        }
    }
    return result
}

@Composable
private fun RoutingProfilesScreen(vm: GeoRoutingViewModel = koinActivityViewModel()) {
    val nav = LocalNavController.current
    val profiles by vm.profileList.collectAsStateWithLifecycle()
    val revisions by vm.profiles.runtimeRevisions.collectAsStateWithLifecycle()
    var manageId by rememberSaveable { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf<Int?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val managed = profiles?.find { it.id == manageId }
    val import =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(vm::readProfile)
        }
    val export =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
        ) { uri ->
            val id = exportId
            exportId = null
            if (uri != null && id != null) vm.exportProfile(id, uri)
        }
    LaunchedEffect(Unit) { vm.refreshAssets() }

    LazyColumn(
        Modifier.fillMaxSize().imePadding().testTag("geo-profile-list"),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                val compact = maxWidth < 345.dp * LocalDensity.current.fontScale
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GeoActionButton(
                        R.string.geo_create_profile,
                        Icons.Outlined.Add,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        primary = true,
                        compactLabel = R.string.geo_create_short.takeIf { compact },
                    ) {
                        nav.push(Route.GeoEditor(null))
                    }
                    OutlinedButton(
                        onClick = {
                            import.launch(
                                arrayOf(
                                    "application/json",
                                    "text/plain",
                                    "application/octet-stream",
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        enabled = !vm.busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                    ) {
                        GeoButtonLabel(
                            R.string.geo_import_profile,
                            Icons.Outlined.FileUpload.takeUnless { compact },
                            R.string.geo_import_short.takeIf { compact },
                        )
                    }
                }
            }
            if (vm.busy || profiles == null) GeoProgress()
            if (profiles?.isEmpty() == true) {
                GeoDescription(stringResource(R.string.geo_empty_profiles), Modifier.padding(16.dp))
            } else if (profiles != null) {
                GeoSection(R.string.geo_saved_profiles)
            }
        }
        items(profiles.orEmpty(), key = { it.id }) { profile ->
            val usage = geoResult(profile, revisions, vm.assets) { vm.profiles.usage(profile.id) }
            val dependencies =
                geoResult(profile, vm.assets) { vm.profiles.dependencies(profile.id) }
            val statuses =
                geoResult(profile, revisions, vm.assets) {
                    revisions
                        .filter { it.profileId == profile.id }
                        .map { it.tunnelId }
                        .distinct()
                        .mapNotNull { id ->
                            vm.profiles.runtimeStatus(id)?.takeIf {
                                it.revision.profileId == profile.id
                            }
                        }
                }
            SurfaceRow(
                title = profile.draft.name,
                leading = { Icon(Icons.Outlined.RouteIcon, null) },
                description = {
                    GeoActionBadge(profile.draft.defaultAction)
                    val rules =
                        stringResource(
                            R.string.geo_rules_count,
                            profile.rules.count { it.enabled },
                            profile.rules.size,
                        )
                    GeoDescription(
                        usage.value?.let {
                            stringResource(
                                R.string.geo_metadata_pair,
                                rules,
                                stringResource(R.string.geo_used_tunnels, it.size),
                            )
                        } ?: rules,
                    )
                    dependencies.value
                        ?.count { !it.available }
                        ?.takeIf { it > 0 }
                        ?.let {
                            GeoBadge(
                                stringResource(R.string.geo_missing_count, it),
                                MaterialTheme.colorScheme.errorContainer,
                                MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    statuses.value
                        .orEmpty()
                        .map { it.state }
                        .distinct()
                        .forEach {
                            GeoDescription(stringResource(it.label()))
                        }
                    (usage.error ?: dependencies.error ?: statuses.error)?.let {
                        GeoError(it.geoMessage())
                    }
                },
                trailingOutsideClickTarget = true,
                trailing = { modifier ->
                    IconButton(
                        onClick = { manageId = profile.id },
                        modifier = modifier,
                        enabled = !vm.busy,
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            stringResource(R.string.geo_manage_profile, profile.draft.name),
                        )
                    }
                },
                onClick = { nav.push(Route.GeoEditor(profile.id)) },
            )
        }
    }

    if (managed != null) {
        val close = {
            manageId = null
            mode = null
        }
        when (val action = mode) {
            R.string.geo_rename,
            R.string.geo_duplicate -> {
                GeoNameDialog(action, managed.draft.name, close) { name ->
                    vm.run {
                        if (action == R.string.geo_duplicate)
                            vm.profiles.duplicate(managed.id, managed.revision, name)
                        else vm.profiles.rename(managed.id, managed.revision, name)
                    }
                    close()
                }
            }
            R.string.geo_delete ->
                GeoConfirm(action, R.string.geo_delete_profile_confirm, action, close) {
                    vm.run { vm.profiles.delete(managed.id, managed.revision) }
                    close()
                }
            else ->
                CustomBottomSheet(
                    title = managed.draft.name,
                    expandFully = true,
                    options =
                        listOf(
                            SheetOption(
                                Icons.Outlined.Edit,
                                stringResource(R.string.geo_rename),
                                { mode = R.string.geo_rename },
                            ),
                            SheetOption(
                                Icons.Outlined.ContentCopy,
                                stringResource(R.string.geo_duplicate),
                                { mode = R.string.geo_duplicate },
                            ),
                            SheetOption(
                                Icons.Outlined.FileDownload,
                                stringResource(R.string.geo_export_profile),
                                {
                                    exportId = managed.id
                                    close()
                                    export.launch("routing-profile.json")
                                },
                            ),
                            SheetOption(
                                Icons.Outlined.Delete,
                                stringResource(R.string.geo_delete),
                                { mode = R.string.geo_delete },
                                destructive = true,
                            ),
                        ),
                    onDismiss = close,
                )
        }
    }
    ProfileImportSheet(vm) { nav.push(Route.GeoDatabases) }
    GeoFailure(vm)
}

@Composable
internal fun GeoNameDialog(
    @StringRes title: Int,
    initial: String,
    dismiss: () -> Unit,
    save: (String) -> Unit,
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = { GeoField(name, { name = it }, R.string.geo_name) },
        confirmButton = {
            TextButton(
                onClick = { save(name.trim()) },
                enabled = name.isNotBlank() && name.trim().length <= 200,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.geo_cancel)) }
        },
    )
}

@Composable
private fun ProfileImportSheet(vm: GeoRoutingViewModel, databases: () -> Unit) {
    val preview = vm.importPreview ?: return
    var mapping by remember(preview, vm.unresolved) { mutableStateOf(emptyMap<String, String>()) }
    GeoFormSheet(
        title = stringResource(R.string.geo_import_profile),
        dismiss = { if (!vm.busy) vm.discardImport() },
        footer = {
            GeoCancel(vm::discardImport, enabled = !vm.busy)
            TextButton(onClick = { vm.importProfile(mapping) }, enabled = !vm.busy) {
                Text(stringResource(R.string.geo_import))
            }
        },
    ) {
        SurfaceRow(
            title = preview.name,
            leading = { Icon(Icons.Outlined.RouteIcon, null) },
            description = {
                GeoActionBadge(preview.defaultAction)
                GeoDescription(
                    stringResource(
                        R.string.geo_rules_count,
                        preview.rules.count { it.enabled },
                        preview.rules.size,
                    ),
                )
            },
        )
        vm.unresolved.forEach { dependency ->
            SurfaceRow(
                title = dependency.name,
                leading = { Icon(dependency.type.icon(), null) },
                description = {
                    GeoDescription(stringResource(dependency.type.label()))
                    SelectionContainer { GeoDescription(dependency.sha256) }
                },
            )
            val matches =
                vm.assets
                    .orEmpty()
                    .filter { it.availability != DatAvailability.MISSING }
                    .map { it.asset }
                    .filter { asset ->
                        asset.type.wireName == dependency.type.wireName &&
                            asset.versions.any {
                                it.id == asset.activeVersionId && it.sha256 == dependency.sha256
                            }
                    }
            val selected = matches.firstOrNull { it.id == mapping[dependency.assetId] }
            GeoChoice(
                R.string.geo_database,
                selected,
                matches,
                {
                    it?.name ?: stringResource(R.string.geo_choose_database)
                },
                enabled = matches.isNotEmpty() && !vm.busy,
                icon = dependency.type.icon(),
            ) { asset ->
                asset?.let { mapping = mapping + (dependency.assetId to it.id) }
            }
        }
        if (vm.unresolved.isNotEmpty()) {
            GeoRow(
                stringResource(R.string.geo_databases),
                Icons.Outlined.Dns,
                enabled = !vm.busy,
                onClick = databases,
            )
        }
        if (vm.busy) GeoProgress()
    }
}
