package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAvailability
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileError
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileException
import com.zaneschepke.wireguardautotunnel.domain.model.InverseMatchMode
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAttributes
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.domain.model.UnknownDomainPolicy
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.common.button.ThemedSwitch
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import org.koin.compose.viewmodel.koinActivityViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun RoutingEditorScreen(
    id: String?,
    shared: GeoRoutingViewModel = koinActivityViewModel(),
    vm: RoutingEditorViewModel = koinViewModel(parameters = { parametersOf(id) }),
) {
    val nav = LocalNavController.current
    val keyboard = LocalSoftwareKeyboardController.current
    var exit by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var confirmReload by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = vm.draft
    val failure = vm.failure
    val profileFailure = failure as? RoutingProfileException
    val ruleErrorIndex =
        if (draft != null && profileFailure != null) {
            profileFailure.ruleId
                ?.let { ruleId -> draft.rules.indexOfFirst { it.id == ruleId } }
                ?.takeIf { it >= 0 } ?: profileFailure.ruleIndex
        } else null
    val list = rememberLazyListState()
    val reorder =
        rememberReorderableLazyListState(
            list,
            scrollThresholdPadding = WindowInsets.systemBars.asPaddingValues(),
        ) { from, to ->
            val source = from.key as? String
            val destination = to.key as? String
            if (source != null && destination != null) vm.moveRule(source, destination)
        }
    GeoTopBar(
        Route.GeoEditor(id),
        draft?.name?.takeIf { it.isNotBlank() }
            ?: stringResource(
                if (id == null) R.string.geo_new_profile else R.string.geo_edit_profile,
            ),
    ) {
        IconButton(
            modifier = Modifier.testTag("geo-save-profile"),
            onClick = {
                keyboard?.hide()
                vm.save { if (id == null) nav.pop() }
            },
            enabled =
                draft != null &&
                    !vm.busy &&
                    (vm.dirty || draft.baseRevision == null) &&
                    draft.name.isNotBlank(),
        ) {
            Icon(Icons.Outlined.Save, stringResource(R.string.save))
        }
    }
    BackHandler(enabled = vm.dirty || vm.busy) {
        if (!vm.busy) exit = true
    }
    LaunchedEffect(Unit) { shared.refreshAssets() }
    LaunchedEffect(failure, ruleErrorIndex) {
        if (ruleErrorIndex != null && draft != null && ruleErrorIndex in draft.rules.indices) {
            keyboard?.hide()
            list.animateScrollToItem(ruleErrorIndex + 1)
        }
    }

    if (draft == null) {
        GeoScroll {
            when {
                vm.busy -> GeoProgress()
                failure != null -> GeoNotice(failure.geoMessage(), error = true)
                vm.loaded -> GeoNotice(R.string.geo_not_found, error = true)
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        val status =
            when {
                vm.dirty -> R.string.geo_unsaved
                draft.baseRevision == null -> R.string.geo_draft
                else -> R.string.geo_saved
            }
        Text(
            stringResource(status),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics {
                liveRegion = LiveRegionMode.Polite
            },
            color =
                if (vm.dirty) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
        if (vm.busy) GeoProgress()
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).testTag("geo-profile-editor"),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item {
                GeoSection(R.string.geo_basic_options)
                GeoField(
                    draft.name,
                    { name -> vm.change { copy(name = name) } },
                    R.string.geo_name,
                    modifier = Modifier.padding(horizontal = 16.dp).testTag("geo-profile-name"),
                )
                if (profileFailure?.code == RoutingProfileError.Conflict) {
                    GeoBanner(
                        stringResource(R.string.geo_revision_conflict),
                        Icons.Outlined.ErrorOutline,
                        error = true,
                        action = {
                            TextButton(onClick = { confirmReload = true }) {
                                Text(stringResource(R.string.geo_reload))
                            }
                        },
                    ) {
                        Text(stringResource(R.string.geo_conflict))
                    }
                } else if (
                    failure != null &&
                        (ruleErrorIndex == null || ruleErrorIndex !in draft.rules.indices)
                ) {
                    GeoNotice(failure.geoMessage(), error = true)
                }
                GeoActionChoice(
                    R.string.geo_default_action,
                    draft.defaultAction,
                    !vm.busy,
                    compactDescription = true,
                ) {
                    vm.change { copy(defaultAction = it) }
                }
                GeoExpandableRow(R.string.geo_advanced, Icons.Outlined.Settings, advanced) {
                    advanced = !advanced
                }
                AnimatedVisibility(advanced) {
                    Column {
                        GeoChoice(
                            R.string.geo_unknown_domain,
                            draft.unknownDomainPolicy,
                            UnknownDomainPolicy.entries,
                            { it.name },
                            enabled = !vm.busy,
                            icon = Icons.Outlined.Language,
                        ) {
                            vm.change { copy(unknownDomainPolicy = it) }
                        }
                        GeoDescription(
                            stringResource(R.string.geo_unknown_help),
                            Modifier.padding(horizontal = 16.dp),
                        )
                        GeoChoice(
                            R.string.geo_inverse,
                            draft.inverseMatchMode,
                            InverseMatchMode.entries,
                            { if (it == InverseMatchMode.XRAY) "Xray" else "V2Fly" },
                            enabled = !vm.busy,
                            icon = Icons.Outlined.CompareArrows,
                        ) {
                            vm.change { copy(inverseMatchMode = it) }
                        }
                        GeoDescription(
                            stringResource(R.string.geo_inverse_help),
                            Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GeoSection(
                        R.string.geo_rules,
                        Modifier.align(Alignment.CenterVertically),
                        horizontalPadding = 0.dp,
                    )
                    GeoActionButton(
                        R.string.geo_add_rule,
                        Icons.Outlined.Add,
                        primary = true,
                        enabled =
                            !vm.busy && draft.rules.size < RoomRoutingProfileRepository.MAX_RULES,
                        onClick = {
                            keyboard?.hide()
                            vm.rule = RoutingRule(RoutingRuleType.GEOSITE, "", RoutingAction.VPN)
                        },
                    )
                }
                GeoDescription(
                    stringResource(R.string.geo_first_match),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            itemsIndexed(draft.rules, key = { _, rule -> rule.id }) { index, rule ->
                ReorderableItem(reorder, rule.id) { dragging ->
                    val database =
                        rule.assetId?.let { idOfAsset ->
                            shared.assets?.find { it.asset.id == idOfAsset }
                        }
                    val missing =
                        rule.assetId != null &&
                            shared.assets != null &&
                            (database == null || database.availability == DatAvailability.MISSING)
                    RuleRow(
                        rule = rule,
                        index = index,
                        database = database?.asset?.name,
                        missingDatabase = missing,
                        error = failure?.takeIf { ruleErrorIndex == index }?.geoMessage(),
                        dragging = dragging,
                        enabled = !vm.busy,
                        dragHandle = Modifier.draggableHandle(enabled = !vm.busy),
                        canMoveUp = index > 0,
                        canMoveDown = index < draft.rules.lastIndex,
                        edit = {
                            keyboard?.hide()
                            vm.rule = rule
                        },
                        toggle = { vm.putRule(rule.copy(enabled = it)) },
                        moveUp = { vm.moveRule(rule.id, draft.rules[index - 1].id) },
                        moveDown = { vm.moveRule(rule.id, draft.rules[index + 1].id) },
                        delete = { deleteId = rule.id },
                    )
                }
            }
        }
    }

    val editing = vm.rule
    if (editing != null && nav.currentRoute == Route.GeoEditor(id)) {
        RuleEditor(
            rule = editing,
            update = { vm.rule = it },
            dismiss = { vm.rule = null },
            save = {
                vm.putRule(it)
                vm.rule = null
            },
            openDatabases = { nav.push(Route.GeoDatabases) },
            shared = shared,
        )
    }
    deleteId?.let { ruleId ->
        GeoConfirm(
            R.string.geo_delete_rule,
            R.string.geo_delete_rule_confirm,
            R.string.geo_delete,
            { deleteId = null },
        ) {
            vm.change { copy(rules = rules.filterNot { it.id == ruleId }) }
            deleteId = null
        }
    }
    if (confirmReload) {
        GeoConfirm(
            R.string.geo_reload,
            R.string.geo_reload_confirm,
            R.string.geo_reload,
            { confirmReload = false },
        ) {
            confirmReload = false
            vm.reload()
        }
    }
    if (exit) {
        AlertDialog(
            onDismissRequest = { exit = false },
            title = { Text(stringResource(R.string.geo_unsaved)) },
            text = { Text(stringResource(R.string.geo_unsaved_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        exit = false
                        vm.save { nav.pop() }
                    },
                    enabled = draft.name.isNotBlank(),
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                FlowRow {
                    GeoCancel({ exit = false })
                    TextButton(
                        onClick = {
                            exit = false
                            nav.pop()
                        },
                    ) {
                        Text(stringResource(R.string.geo_discard))
                    }
                }
            },
        )
    }
}

@Composable
private fun RuleRow(
    rule: RoutingRule,
    index: Int,
    database: String?,
    missingDatabase: Boolean,
    error: Int?,
    dragging: Boolean,
    enabled: Boolean,
    dragHandle: Modifier,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    edit: () -> Unit,
    toggle: (Boolean) -> Unit,
    moveUp: () -> Unit,
    moveDown: () -> Unit,
    delete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (dragging) colors.surfaceContainerHigh else colors.surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("geo-rule-${index + 1}"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).then(dragHandle),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.DragHandle,
                        stringResource(R.string.geo_drag),
                        tint = colors.onSurfaceVariant,
                    )
                }
                Column(
                    Modifier.weight(1f)
                        .clickable(enabled = enabled && !dragging, onClick = edit)
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            stringResource(
                                R.string.geo_rule_number_type,
                                index + 1,
                                stringResource(rule.type.label()),
                            ),
                            Modifier.align(Alignment.CenterVertically),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant,
                        )
                        GeoActionBadge(rule.action)
                    }
                    Text(
                        rule.value,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (rule.enabled) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metadata =
                        listOfNotNull(
                            database,
                            rule.attributes.require
                                .takeIf { it.isNotEmpty() }
                                ?.let {
                                    stringResource(
                                        R.string.geo_rule_required_attrs,
                                        it.joinToString(),
                                    )
                                },
                            rule.attributes.exclude
                                .takeIf { it.isNotEmpty() }
                                ?.let {
                                    stringResource(
                                        R.string.geo_rule_excluded_attrs,
                                        it.joinToString(),
                                    )
                                },
                        )
                    if (metadata.isNotEmpty()) GeoDescription(metadata.joinToString(" · "))
                }
                val label = stringResource(R.string.geo_rule_enabled, index + 1)
                ThemedSwitch(
                    rule.enabled,
                    toggle,
                    enabled && !dragging,
                    Modifier.padding(end = 8.dp).semantics { contentDescription = label },
                )
            }
            if (error != null || missingDatabase) {
                Surface(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ) {
                    Row(
                        Modifier.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp))
                        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                            if (missingDatabase) Text(stringResource(R.string.geo_missing_asset))
                            if (
                                error != null &&
                                    !(missingDatabase && error == R.string.geo_missing_asset)
                            ) {
                                Text(stringResource(error))
                            }
                        }
                    }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(end = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(
                    onClick = moveUp,
                    modifier = Modifier.testTag("geo-move-up-${index + 1}"),
                    enabled = canMoveUp && enabled,
                ) {
                    Icon(Icons.Default.ArrowUpward, stringResource(R.string.move_up))
                }
                IconButton(onClick = moveDown, enabled = canMoveDown && enabled) {
                    Icon(Icons.Default.ArrowDownward, stringResource(R.string.move_down))
                }
                IconButton(onClick = delete, enabled = enabled) {
                    Icon(
                        Icons.Outlined.Delete,
                        stringResource(R.string.geo_delete_rule),
                        tint = if (enabled) colors.error else LocalContentColor.current,
                    )
                }
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun RuleEditor(
    rule: RoutingRule,
    update: (RoutingRule) -> Unit,
    dismiss: () -> Unit,
    save: (RoutingRule) -> Unit,
    openDatabases: () -> Unit,
    shared: GeoRoutingViewModel,
) {
    val assets =
        shared.assets
            .orEmpty()
            .filter {
                it.asset.type.wireName == rule.type.wireName &&
                    it.asset.activeVersionId != null &&
                    it.availability != DatAvailability.MISSING
            }
            .map { it.asset }
    val asset = assets.find { it.id == rule.assetId }
    val versionId = asset?.activeVersionId
    var pickCategory by rememberSaveable(rule.id) { mutableStateOf(false) }
    var advanced by rememberSaveable(rule.id) { mutableStateOf(false) }
    val value = rule.value.trim()
    val missing = rule.type.requiresAsset && asset == null
    val detail =
        if (asset != null && versionId != null && value.isNotEmpty()) {
            val selector = (listOf(value) + rule.attributes.require).joinToString("@")
            geoResult(asset.id, versionId, selector) {
                shared.dat.categories(asset.id, versionId, pageSize = 1, selector = selector)
            }
        } else null

    GeoFormSheet(
        title = stringResource(R.string.geo_edit_rule),
        dismiss = dismiss,
        footer = {
            GeoCancel(dismiss)
            Button(
                modifier = Modifier.testTag("geo-save-rule"),
                onClick = { save(rule.copy(value = value)) },
                enabled =
                    value.isNotBlank() &&
                        value.length <= 2048 &&
                        (!rule.type.requiresAsset || rule.assetId != null),
            ) {
                Text(stringResource(R.string.save))
            }
        },
    ) {
        GeoChoice(
            R.string.geo_rule_type,
            rule.type,
            RoutingRuleType.entries,
            { stringResource(it.label()) },
            icon = Icons.Outlined.FilterAlt,
            optionIcon = { it.icon() },
        ) {
            if (it != rule.type)
                update(
                    rule.copy(
                        type = it,
                        value = "",
                        assetId = null,
                        attributes = RoutingAttributes(),
                    ),
                )
        }
        if (rule.type.requiresAsset) {
            GeoChoice(
                R.string.geo_database,
                asset,
                assets,
                { it?.name ?: stringResource(R.string.geo_choose_database) },
                enabled = assets.isNotEmpty(),
                icon = rule.type.icon(),
            ) { chosen ->
                if (chosen != null && chosen.id != rule.assetId) {
                    update(
                        rule.copy(
                            value = "",
                            assetId = chosen.id,
                            attributes = RoutingAttributes(),
                        ),
                    )
                }
            }
            if (missing && (rule.assetId != null || assets.isEmpty())) {
                GeoBanner(
                    stringResource(R.string.geo_missing_asset),
                    Icons.Outlined.ErrorOutline,
                    error = true,
                    action = {
                        TextButton(onClick = openDatabases) {
                            Text(stringResource(R.string.geo_databases))
                        }
                    },
                )
            }
            GeoRow(
                stringResource(R.string.geo_category),
                Icons.Outlined.Category,
                value.ifBlank { stringResource(R.string.geo_choose_category) },
                enabled = versionId != null,
            ) {
                pickCategory = true
            }
            detail?.error?.let { GeoError(it.geoMessage(), Modifier.padding(horizontal = 16.dp)) }
            detail?.value?.let { result ->
                Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (rule.attributes.exclude.isEmpty()) {
                        result.selectedRecords?.let {
                            GeoDescription(stringResource(R.string.geo_records, it))
                        }
                        if (result.selectedRecords == 0) GeoError(R.string.geo_zero_records)
                    } else {
                        GeoDescription(stringResource(R.string.geo_exclude_preview))
                    }
                    if (rule.type == RoutingRuleType.GEOIP) {
                        GeoDescription(
                            stringResource(
                                R.string.geo_families,
                                if (result.ipv4) "IPv4" else "—",
                                if (result.ipv6) "IPv6" else "—",
                            ),
                        )
                        if (result.inverseMatch)
                            GeoDescription(stringResource(R.string.geo_inverse_category))
                    }
                }
            }
            if (rule.type == RoutingRuleType.GEOSITE && value.isNotEmpty()) {
                GeoExpandableRow(R.string.geo_attributes, Icons.Outlined.Tune, advanced) {
                    advanced = !advanced
                }
                AnimatedVisibility(advanced) {
                    Column {
                        GeoDescription(
                            stringResource(R.string.geo_attributes_help),
                            Modifier.padding(horizontal = 16.dp),
                        )
                        val keys =
                            (detail?.value?.attributeKeys.orEmpty() +
                                    rule.attributes.require +
                                    rule.attributes.exclude)
                                .distinct()
                        keys.forEach { key ->
                            val current =
                                when (key) {
                                    in rule.attributes.require -> R.string.geo_attr_required
                                    in rule.attributes.exclude -> R.string.geo_attr_excluded
                                    else -> R.string.geo_attr_any
                                }
                            GeoChoice(
                                key,
                                current,
                                listOf(
                                    R.string.geo_attr_any,
                                    R.string.geo_attr_required,
                                    R.string.geo_attr_excluded,
                                ),
                                { stringResource(it) },
                                icon = Icons.Outlined.Label,
                            ) { choice ->
                                val require = rule.attributes.require - key
                                val exclude = rule.attributes.exclude - key
                                update(
                                    rule.copy(
                                        attributes =
                                            RoutingAttributes(
                                                if (choice == R.string.geo_attr_required)
                                                    require + key
                                                else require,
                                                if (choice == R.string.geo_attr_excluded)
                                                    exclude + key
                                                else exclude,
                                            ),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GeoField(rule.value, { update(rule.copy(value = it)) }, R.string.geo_value)
                GeoDescription(
                    stringResource(
                        when (rule.type) {
                            RoutingRuleType.IP -> R.string.geo_ip_help
                            RoutingRuleType.CIDR -> R.string.geo_cidr_help
                            RoutingRuleType.FULL -> R.string.geo_full_help
                            RoutingRuleType.DOMAIN -> R.string.geo_domain_help
                            RoutingRuleType.KEYWORD -> R.string.geo_keyword_help
                            else -> R.string.geo_regexp_help
                        },
                    ),
                )
            }
        }
        GeoActionChoice(R.string.geo_action, rule.action) { update(rule.copy(action = it)) }
        GeoSwitchRow(R.string.geo_enabled, rule.enabled) { update(rule.copy(enabled = it)) }
    }

    if (pickCategory && asset != null && versionId != null) {
        GeoSheet(stringResource(R.string.geo_choose_category), dismiss = { pickCategory = false }) {
            CategoryList(shared.dat, asset.id, versionId) { category ->
                if (category != rule.value)
                    update(rule.copy(value = category, attributes = RoutingAttributes()))
                pickCategory = false
            }
        }
    }
}

internal fun RoutingRuleType.icon() =
    when (this) {
        RoutingRuleType.GEOIP,
        RoutingRuleType.IP,
        RoutingRuleType.CIDR -> Icons.Outlined.SettingsEthernet
        RoutingRuleType.GEOSITE,
        RoutingRuleType.FULL,
        RoutingRuleType.DOMAIN -> Icons.Outlined.Language
        RoutingRuleType.KEYWORD,
        RoutingRuleType.REGEXP -> Icons.Outlined.FilterAlt
    }
