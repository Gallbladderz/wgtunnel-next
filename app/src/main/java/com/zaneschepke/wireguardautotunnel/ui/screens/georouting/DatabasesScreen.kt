package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAsset
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetStatus
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAvailability
import com.zaneschepke.wireguardautotunnel.data.geodata.DatCategory
import com.zaneschepke.wireguardautotunnel.data.geodata.DatCheckResult
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatOperation
import com.zaneschepke.wireguardautotunnel.data.geodata.DatSource
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.common.button.SurfaceRow
import com.zaneschepke.wireguardautotunnel.ui.common.functions.rememberClipboardHelper
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.compose.viewmodel.koinActivityViewModel

@Composable
internal fun DatabasesScreen(vm: GeoRoutingViewModel = koinActivityViewModel()) {
    val nav = LocalNavController.current
    var addUrl by rememberSaveable { mutableStateOf(false) }
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            document = uri?.toString()
        }
    LaunchedEffect(Unit) { vm.refreshAssets() }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GeoActionButton(R.string.geo_import_dat, Icons.Outlined.FileUpload, !vm.busy) {
                    picker.launch(arrayOf("*/*"))
                }
                GeoActionButton(R.string.geo_add_url, Icons.Outlined.AddLink, !vm.busy) {
                    addUrl = true
                }
            }
            DatOperationStatus(vm)
            if (vm.assets == null && vm.failure == null) GeoProgress()
            if (vm.assets?.isEmpty() == true) {
                GeoDescription(stringResource(R.string.geo_no_databases), Modifier.padding(16.dp))
            }
        }
        DatType.entries.forEach { type ->
            val assets = vm.assets.orEmpty().filter { it.asset.type == type }
            if (assets.isNotEmpty()) item { GeoSection(type.label()) }
            items(assets, key = { it.asset.id }) { status ->
                SurfaceRow(
                    title = status.asset.name,
                    leading = { Icon(type.icon(), null) },
                    description = { DatSummary(status) },
                    trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
                    onClick = { nav.push(Route.GeoDatabase(status.asset.id)) },
                )
            }
        }
    }
    val selectedDocument = document
    if (addUrl || selectedDocument != null) {
        DatSourceSheet(vm, selectedDocument?.let(Uri::parse)) {
            addUrl = false
            document = null
        }
    }
    GeoFailure(vm)
}

@Composable
private fun DatSummary(status: DatAssetStatus, showType: Boolean = false) {
    val asset = status.asset
    val version = asset.versions.firstOrNull { it.id == asset.activeVersionId }
    val source =
        stringResource(
            if (asset.source == DatSource.HTTPS) R.string.geo_https else R.string.geo_local,
        )
    val context = LocalContext.current
    val availability =
        when (status.availability) {
            DatAvailability.NEEDS_IMPORT -> R.string.geo_needs_download
            DatAvailability.READY -> R.string.geo_ready
            DatAvailability.MISSING -> R.string.geo_missing_dat_status
            DatAvailability.UPDATE_AVAILABLE -> R.string.geo_update_available
        }
    val metadata =
        if (version == null) source
        else
            stringResource(
                R.string.geo_metadata_pair,
                source,
                stringResource(
                    R.string.geo_dat_summary,
                    Formatter.formatFileSize(context, version.size),
                    version.categoryCount,
                ),
            )
    val colors = MaterialTheme.colorScheme
    GeoDescription(metadata)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showType) GeoBadge(stringResource(asset.type.label()))
        if (status.availability == DatAvailability.MISSING) {
            GeoBadge(stringResource(availability), colors.errorContainer, colors.onErrorContainer)
        } else if (status.availability == DatAvailability.READY) {
            GeoPositiveBadge(stringResource(availability))
        } else {
            GeoBadge(stringResource(availability))
        }
        if (asset.lastError != null && status.availability != DatAvailability.MISSING) {
            GeoBadge(
                stringResource(R.string.geo_status_error),
                colors.errorContainer,
                colors.onErrorContainer,
            )
        }
        if (status.runtimeVersions.isNotEmpty())
            GeoBadge(stringResource(R.string.geo_version_runtime))
    }
    asset.lastError?.let { GeoError(it.geoMessage()) }
}

@Composable
private fun DatOperationStatus(vm: GeoRoutingViewModel) {
    val operation by vm.dat.operation.collectAsStateWithLifecycle()
    val label =
        when (operation) {
            DatOperation.Importing -> R.string.geo_importing
            is DatOperation.Downloading -> R.string.geo_downloading
            DatOperation.Validating -> R.string.geo_validating
            DatOperation.CheckingCompatibility -> R.string.geo_compatibility
            DatOperation.Publishing -> R.string.geo_publishing
            else -> if (vm.busy) R.string.geo_loading else return
        }
    GeoBanner(
        title = stringResource(label),
        icon = Icons.Outlined.Sync,
        action =
            if (vm.cancellable) {
                {
                    TextButton(onClick = vm::cancel) {
                        Text(stringResource(R.string.geo_cancel_operation))
                    }
                }
            } else null,
    ) {
        val download = operation as? DatOperation.Downloading
        if (download != null)
            Text(Formatter.formatFileSize(LocalContext.current, download.received))
        val total = download?.length
        if (download != null && total != null && total > 0) {
            LinearProgressIndicator(
                progress = { (download.received.toDouble() / total).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
private fun DatSourceSheet(vm: GeoRoutingViewModel, uri: Uri?, dismiss: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable(uri) { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable(uri) { mutableStateOf(if (uri == null) DatType.GEOIP else null) }
    var hash by rememberSaveable { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var submitting by rememberSaveable { mutableStateOf(false) }
    val chooseType = (vm.failure as? DatException)?.code == DatError.ChooseType
    val filename =
        if (uri != null)
            geoResult(uri) {
                    withContext(Dispatchers.IO) {
                        context.contentResolver
                            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use {
                                if (it.moveToFirst()) it.getString(0) else null
                            }
                    }
                }
                .value
        else null
    LaunchedEffect(filename) {
        if (name.isBlank() && filename != null) name = filename.take(200)
    }
    LaunchedEffect(vm.busy, submitting) {
        if (submitting && !vm.busy) {
            submitting = false
            if (vm.failure == null) dismiss()
        }
    }
    val close = {
        if (chooseType) vm.clearFailure()
        dismiss()
    }
    GeoFormSheet(
        title = stringResource(if (uri == null) R.string.geo_add_url else R.string.geo_import_dat),
        dismiss = close,
        footer = {
            TextButton(onClick = close) {
                Text(stringResource(if (vm.busy) R.string.geo_background else R.string.geo_cancel))
            }
            Button(
                enabled =
                    !vm.busy &&
                        name.isNotBlank() &&
                        name.trim().length <= 200 &&
                        (uri != null || (url.isNotBlank() && type != null)) &&
                        (!chooseType || type != null) &&
                        (hash.isBlank() || hash.trim().matches(Regex("[a-fA-F0-9]{64}"))),
                onClick = {
                    val selectedType = type
                    val expected = hash.trim().ifEmpty { null }
                    submitting = true
                    vm.run(allowCancel = uri != null) {
                        if (uri != null)
                            vm.dat.importDocument(
                                uri,
                                name.trim(),
                                selectedType,
                                expectedSha256 = expected,
                            )
                        else
                            vm.dat.addUrl(
                                name.trim(),
                                checkNotNull(selectedType),
                                url.trim(),
                                expected,
                            )
                        vm.refreshAssets()
                    }
                },
            ) {
                Text(stringResource(if (uri == null) R.string.save else R.string.geo_import))
            }
        },
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GeoField(name, { name = it }, R.string.geo_name)
            if (uri == null)
                GeoField(
                    url,
                    { url = it },
                    R.string.geo_url,
                    leading = { Icon(Icons.Outlined.Link, null) },
                )
        }
        if (chooseType) GeoNotice(R.string.geo_choose_type, error = true)
        GeoChoice(
            R.string.geo_dat_type,
            type,
            if (uri == null || chooseType) DatType.entries else listOf(null) + DatType.entries,
            {
                if (it == null) stringResource(R.string.geo_auto_type)
                else stringResource(it.label())
            },
            enabled = !vm.busy,
            icon = Icons.Outlined.Dns,
            optionIcon = { it?.icon() ?: Icons.Outlined.Dns },
        ) {
            type = it
        }
        GeoExpandableRow(R.string.geo_advanced, Icons.Outlined.Tune, advanced) {
            advanced = !advanced
        }
        AnimatedVisibility(advanced) {
            GeoField(
                hash,
                { hash = it },
                R.string.geo_expected_hash,
                Modifier.padding(horizontal = 16.dp),
            )
        }
        if (submitting || vm.busy) DatOperationStatus(vm)
    }
}

@Composable
internal fun DatabaseScreen(id: String, vm: GeoRoutingViewModel = koinActivityViewModel()) {
    val nav = LocalNavController.current
    var rename by rememberSaveable { mutableStateOf(false) }
    var editSource by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    var technical by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    var select by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    var replacement by rememberSaveable { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            replacement = uri?.toString()
        }
    LaunchedEffect(id) { vm.refreshAssets() }
    val status = vm.assets?.find { it.asset.id == id }
    val asset = status?.asset
    val profiles by vm.profileList.collectAsStateWithLifecycle()
    GeoTopBar(Route.GeoDatabase(id), asset?.name)
    if (asset == null) {
        GeoScroll {
            if (vm.assets == null) GeoProgress()
            else GeoNotice(R.string.geo_missing_asset, error = true)
        }
        GeoFailure(vm)
        return
    }
    val active = asset.versions.find { it.id == asset.activeVersionId }
    val origin = asset.url?.let(::httpsOrigin)
    GeoScroll {
        GeoBanner(stringResource(R.string.geo_database_status), asset.type.icon()) {
            DatSummary(status, showType = true)
            profiles
                ?.count { profile -> profile.rules.any { it.assetId == id } }
                ?.let {
                    GeoDescription(stringResource(R.string.geo_used_profiles, it))
                }
        }
        DatOperationStatus(vm)
        GeoSection(R.string.geo_source_updates)
        if (asset.source == DatSource.HTTPS) {
            GeoNotice(
                R.string.geo_download_routing_title,
                message = stringResource(R.string.geo_https_help),
            )
            GeoRow(
                stringResource(R.string.geo_edit_source),
                Icons.Outlined.Link,
                description = origin,
                enabled = !vm.busy,
            ) {
                editSource = true
            }
            DatAutomaticOptions(asset, vm)
            GeoRow(
                stringResource(if (active == null) R.string.geo_download else R.string.geo_update),
                Icons.Outlined.FileDownload,
                enabled = !vm.busy,
                chevron = null,
            ) {
                vm.run(allowCancel = true) {
                    vm.dat.update(id)
                    vm.refreshAssets()
                }
            }
            if (active != null) {
                GeoRow(
                    stringResource(R.string.geo_check_update),
                    Icons.Outlined.Sync,
                    enabled = !vm.busy,
                    chevron = null,
                ) {
                    vm.run(allowCancel = true) {
                        vm.dat.checkUpdate(id)
                        vm.refreshAssets()
                    }
                }
            }
        } else {
            GeoRow(
                stringResource(R.string.geo_import_version),
                Icons.Outlined.FileUpload,
                enabled = !vm.busy,
            ) {
                picker.launch(arrayOf("*/*"))
            }
        }
        GeoSection(R.string.geo_manage_contents)
        if (active != null) {
            GeoRow(stringResource(R.string.geo_categories), Icons.Outlined.Category) {
                nav.push(Route.GeoCategories(id, active.id))
            }
        }
        GeoRow(stringResource(R.string.geo_version_history), Icons.Outlined.History) {
            history = true
        }
        GeoRow(stringResource(R.string.geo_details), Icons.Outlined.Info) { technical = true }
        GeoRow(stringResource(R.string.geo_rename), Icons.Outlined.Edit, enabled = !vm.busy) {
            rename = true
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        GeoRow(
            stringResource(R.string.geo_delete),
            Icons.Outlined.Delete,
            enabled = !vm.busy,
            chevron = null,
            destructive = true,
        ) {
            delete = true
        }
    }
    if (technical) DatDetailsSheet(asset, origin, { technical = false })
    if (history && nav.currentRoute == Route.GeoDatabase(id)) {
        DatHistorySheet(
            status,
            vm.busy,
            dismiss = { history = false },
            categories = { version -> nav.push(Route.GeoCategories(id, version)) },
            select = { select = it },
            remove = { remove = it },
        )
    }
    if (editSource) {
        var url by rememberSaveable { mutableStateOf("") }
        val close = { editSource = false }
        GeoFormSheet(
            title = stringResource(R.string.geo_edit_source),
            dismiss = close,
            footer = {
                GeoCancel(close)
                Button(
                    enabled = url.isNotBlank() && !vm.busy,
                    onClick = {
                        editSource = false
                        vm.setDatSource(id, url.trim())
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
        ) {
            GeoField(
                url,
                { url = it },
                R.string.geo_url,
                Modifier.padding(horizontal = 16.dp),
                leading = { Icon(Icons.Outlined.Link, null) },
            )
        }
    }
    if (rename)
        GeoNameDialog(R.string.geo_rename, asset.name, { rename = false }) {
            rename = false
            vm.run {
                vm.dat.rename(id, it)
                vm.refreshAssets()
            }
        }
    if (delete)
        GeoConfirm(
            R.string.geo_delete,
            R.string.geo_delete_dat_confirm,
            R.string.geo_delete,
            { delete = false },
        ) {
            delete = false
            vm.run {
                vm.dat.deleteAsset(id)
                vm.refreshAssets()
                if (nav.currentRoute == Route.GeoDatabase(id)) nav.pop()
            }
        }
    select?.let { version ->
        val action =
            if (version == asset.previousVersionId) R.string.geo_rollback
            else R.string.geo_select_version
        GeoConfirm(action, R.string.geo_select_version_confirm, action, { select = null }) {
            select = null
            vm.run {
                vm.dat.selectVersion(id, version)
                vm.refreshAssets()
            }
        }
    }
    remove?.let { version ->
        GeoConfirm(
            R.string.geo_delete_version,
            R.string.geo_delete_version_confirm,
            R.string.geo_delete,
            { remove = null },
        ) {
            remove = null
            vm.run {
                vm.dat.deleteVersion(id, version)
                vm.refreshAssets()
            }
        }
    }
    replacement?.let { uri ->
        GeoConfirm(
            R.string.geo_import_version,
            R.string.geo_select_version_confirm,
            R.string.geo_import,
            { replacement = null },
        ) {
            replacement = null
            vm.run(allowCancel = true) {
                vm.dat.importDocument(Uri.parse(uri), asset.name, asset.type, id)
                vm.refreshAssets()
            }
        }
    }
    GeoFailure(vm)
}

private fun httpsOrigin(url: String): String? {
    val source = Uri.parse(url)
    val host = source.host ?: return null
    // Paths, query parameters, and user info may contain access tokens.
    val port = source.port.takeIf { it >= 0 }?.let { ":$it" }.orEmpty()
    return "https://$host$port"
}

@Composable
private fun DatDetailsSheet(asset: DatAsset, origin: String?, dismiss: () -> Unit) {
    val active = asset.versions.find { it.id == asset.activeVersionId }
    val clipboard = rememberClipboardHelper()
    GeoFormSheet(stringResource(R.string.geo_details), dismiss) {
        SelectionContainer {
            Column {
                GeoRow(
                    stringResource(R.string.geo_database_identifier),
                    Icons.Outlined.Dns,
                    asset.id,
                )
                origin?.let { GeoRow(stringResource(R.string.geo_https), Icons.Outlined.Link, it) }
                active?.let { version ->
                    GeoRow(
                        stringResource(R.string.geo_active_version),
                        Icons.Outlined.History,
                        version.id,
                    )
                    GeoRow("SHA-256", Icons.Outlined.Fingerprint, version.sha256)
                    GeoDescription(
                        stringResource(R.string.geo_records, version.recordCount),
                        Modifier.padding(horizontal = 16.dp),
                    )
                    GeoDescription(
                        stringResource(R.string.geo_imported_at, formatDate(version.importedAt)),
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
                asset.updatedAt?.let {
                    GeoDescription(
                        stringResource(R.string.geo_updated_at, formatDate(it)),
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
        if (active != null) {
            GeoRow(
                stringResource(R.string.geo_copy_hash),
                Icons.Outlined.ContentCopy,
                chevron = null,
            ) {
                clipboard.copy(active.sha256, "SHA-256")
            }
        }
    }
}

@Composable
private fun DatHistorySheet(
    status: DatAssetStatus,
    busy: Boolean,
    dismiss: () -> Unit,
    categories: (String) -> Unit,
    select: (String) -> Unit,
    remove: (String) -> Unit,
) {
    val asset = status.asset
    val context = LocalContext.current
    val clipboard = rememberClipboardHelper()
    GeoFormSheet(stringResource(R.string.geo_version_history), dismiss) {
        GeoDescription(
            stringResource(R.string.geo_versions_help),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        asset.versions
            .sortedByDescending { it.importedAt }
            .forEach { version ->
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                SurfaceRow(
                    title = version.sourceVersion ?: version.id,
                    leading = { Icon(Icons.Outlined.History, null) },
                    description = {
                        GeoDescription(
                            stringResource(
                                R.string.geo_dat_summary,
                                Formatter.formatFileSize(context, version.size),
                                version.categoryCount,
                            ),
                        )
                        GeoDescription(formatDate(version.importedAt))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (version.id == asset.activeVersionId)
                                GeoBadge(stringResource(R.string.geo_version_active))
                            if (version.id == asset.previousVersionId)
                                GeoBadge(stringResource(R.string.geo_version_previous))
                            if (version.id == asset.stagedVersionId)
                                GeoBadge(stringResource(R.string.geo_version_staged))
                            if (version.id in status.runtimeVersions)
                                GeoBadge(stringResource(R.string.geo_version_runtime))
                        }
                    },
                    trailing = {
                        IconButton(
                            onClick = { clipboard.copy(version.sha256, "SHA-256") },
                            modifier = it,
                        ) {
                            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.geo_copy_hash))
                        }
                    },
                )
                SelectionContainer {
                    GeoDescription(
                        stringResource(R.string.geo_hash, version.sha256),
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
                FlowRow(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { categories(version.id) }) {
                        Text(stringResource(R.string.geo_categories))
                    }
                    if (version.id != asset.activeVersionId) {
                        TextButton(onClick = { select(version.id) }, enabled = !busy) {
                            Text(
                                stringResource(
                                    if (version.id == asset.previousVersionId) R.string.geo_rollback
                                    else R.string.geo_select_version,
                                ),
                            )
                        }
                    }
                    DeleteDatVersionButton(asset, version.id, status.runtimeVersions, busy) {
                        remove(version.id)
                    }
                }
            }
    }
}

@Composable
private fun DatAutomaticOptions(asset: DatAsset, vm: GeoRoutingViewModel) {
    val policy = asset.policy
    GeoSwitchRow(
        R.string.geo_auto_update,
        policy.automatic,
        !vm.busy,
        icon = Icons.Outlined.Sync,
        description = if (policy.automatic) stringResource(R.string.geo_auto_update_help) else null,
    ) { enabled ->
        vm.setDatUpdatePolicy(asset.id, policy.copy(automatic = enabled))
    }
    if (policy.automatic) {
        GeoChoice(
            R.string.geo_auto_update_interval,
            policy.intervalHours,
            listOf(24, 72, 168),
            { hours ->
                when (hours) {
                    24 -> stringResource(R.string.geo_auto_daily)
                    72 -> stringResource(R.string.geo_auto_every_three_days)
                    168 -> stringResource(R.string.geo_auto_weekly)
                    else -> stringResource(R.string.geo_auto_custom_hours, hours)
                }
            },
            enabled = !vm.busy,
            icon = Icons.Outlined.Schedule,
        ) { hours ->
            vm.setDatUpdatePolicy(asset.id, policy.copy(intervalHours = hours))
        }
        GeoSwitchRow(
            R.string.geo_auto_unmetered,
            policy.unmeteredOnly,
            !vm.busy,
            icon = Icons.Outlined.Wifi,
        ) { enabled ->
            vm.setDatUpdatePolicy(asset.id, policy.copy(unmeteredOnly = enabled))
        }
    }
    val never = stringResource(R.string.geo_never)
    SurfaceRow(
        title =
            stringResource(R.string.geo_checked_at, asset.checkedAt?.let(::formatDate) ?: never),
        leading = { Icon(Icons.Outlined.History, null) },
        description = {
            GeoDescription(
                stringResource(
                    R.string.geo_last_successful_update,
                    asset.lastSuccessfulUpdateAt?.let(::formatDate) ?: never,
                ),
            )
            if (asset.checkedAt != null) {
                val result =
                    asset.lastCheckError?.geoMessage()
                        ?: when (asset.lastCheckResult) {
                            DatCheckResult.Updated -> R.string.geo_auto_updated
                            DatCheckResult.Available -> R.string.geo_update_available
                            DatCheckResult.Unchanged -> R.string.geo_auto_unchanged
                            null -> null
                        }
                result?.let {
                    GeoDescription(
                        stringResource(it),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
    )
}

@Composable
internal fun DeleteDatVersionButton(
    asset: DatAsset,
    versionId: String,
    pinnedVersions: Set<String>,
    busy: Boolean,
    onDelete: () -> Unit,
) {
    val protected =
        versionId == asset.activeVersionId ||
            versionId == asset.previousVersionId ||
            versionId in pinnedVersions
    TextButton(
        onClick = onDelete,
        enabled = !busy && !protected,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(R.string.geo_delete_version))
    }
}

private fun formatDate(timestamp: Long) = DateFormat.getDateTimeInstance().format(Date(timestamp))

@Composable
internal fun DatabaseCategoriesScreen(
    id: String,
    version: String,
    vm: GeoRoutingViewModel = koinActivityViewModel(),
) {
    var selection by rememberSaveable(id, version) { mutableStateOf<String?>(null) }
    CategoryList(vm.dat, id, version, Modifier.fillMaxSize().imePadding()) { selection = it }
    val category = selection
    if (category != null) {
        val details =
            geoResult(id, version, category) {
                vm.dat.categories(id, version, pageSize = 1, selector = category)
            }
        GeoFormSheet(category, dismiss = { selection = null }) {
            if (details.loading) GeoProgress()
            details.error?.let { GeoNotice(it.geoMessage(), error = true) }
            details.value?.let {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    it.selectedRecords?.let { count ->
                        GeoDescription(stringResource(R.string.geo_records, count))
                    }
                    if (it.ipv4 || it.ipv6)
                        GeoDescription(
                            stringResource(
                                R.string.geo_families,
                                if (it.ipv4) "IPv4" else "—",
                                if (it.ipv6) "IPv6" else "—",
                            ),
                        )
                    if (it.inverseMatch)
                        GeoDescription(stringResource(R.string.geo_inverse_category))
                    if (it.attributeKeys.isNotEmpty()) {
                        Text(
                            stringResource(R.string.geo_attributes),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            it.attributeKeys.forEach { key -> GeoBadge(key) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CategoryList(
    dat: DatAssetManager,
    id: String,
    version: String,
    modifier: Modifier = Modifier,
    choose: (String) -> Unit,
) {
    var query by rememberSaveable(id, version) { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    var offset by remember(id, version, query) { mutableIntStateOf(0) }
    var retry by remember(id, version, query) { mutableIntStateOf(0) }
    var records by remember(id, version, query) { mutableStateOf(emptyList<DatCategory>()) }
    var matches by remember(id, version, query) { mutableIntStateOf(0) }
    val page =
        geoResult(id, version, query, offset, retry) {
            if (offset == 0) delay(300)
            dat.categories(id, version, query = query.trim(), offset = offset, pageSize = 50)
        }
    val result = page.value
    LaunchedEffect(result) {
        if (result != null) {
            records = if (offset == 0) result.categories else records + result.categories
            matches = result.matches
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GeoField(
            query,
            { query = it },
            R.string.geo_search,
            Modifier.padding(horizontal = 16.dp),
            leading = { Icon(Icons.Outlined.Search, null) },
        )
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = list) {
            items(records, key = { it.name }) { category ->
                GeoRow(
                    category.name,
                    Icons.Outlined.Category,
                    stringResource(R.string.geo_records, category.recordCount),
                ) {
                    choose(category.name)
                }
            }
            item {
                if (page.loading) GeoProgress()
                else if (page.error != null) {
                    GeoNotice(checkNotNull(page.error).geoMessage(), error = true)
                    TextButton(onClick = { retry++ }) { Text(stringResource(R.string.geo_retry)) }
                } else if (matches == 0)
                    GeoDescription(
                        stringResource(R.string.geo_no_categories),
                        Modifier.padding(16.dp),
                    )
                else if (records.size < matches)
                    TextButton(
                        onClick = { offset = records.size },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.geo_more_categories))
                    }
            }
        }
    }
}
