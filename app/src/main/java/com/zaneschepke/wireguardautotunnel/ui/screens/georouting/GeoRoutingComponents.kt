package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.common.button.SurfaceRow
import com.zaneschepke.wireguardautotunnel.ui.common.button.ThemedSwitch
import com.zaneschepke.wireguardautotunnel.ui.common.label.GroupLabel
import com.zaneschepke.wireguardautotunnel.ui.common.sheet.CustomBottomSheet
import com.zaneschepke.wireguardautotunnel.ui.common.sheet.SheetOption
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import com.zaneschepke.wireguardautotunnel.ui.screens.pin.LocalAppLocked
import com.zaneschepke.wireguardautotunnel.ui.state.NavbarState

@Composable
internal fun GeoTopBar(
    route: Route,
    title: String?,
    action: (@Composable () -> Unit)? = null,
) {
    val nav = LocalNavController.current
    if (nav.currentRoute != route) return
    val currentAction by rememberUpdatedState(action)
    DisposableEffect(nav, route, title) {
        nav.toolbarOverrides[route] =
            NavbarState(
                topTitle = title,
                topTrailing = { currentAction?.invoke() },
            )
        onDispose { nav.toolbarOverrides.remove(route) }
    }
}

@Composable
internal fun GeoSection(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
) {
    GroupLabel(
        stringResource(title),
        modifier.padding(horizontal = horizontalPadding, vertical = 8.dp).semantics { heading() },
    )
}

@Composable
internal fun GeoDescription(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun GeoRow(
    title: String,
    icon: ImageVector,
    description: String? = null,
    enabled: Boolean = true,
    chevron: ImageVector? = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    SurfaceRow(
        title =
            AnnotatedString(
                title,
                SpanStyle(color = if (destructive && enabled) colors.error else Color.Unspecified),
            ),
        leading = {
            Icon(
                icon,
                null,
                tint = if (destructive && enabled) colors.error else colors.onSurfaceVariant,
            )
        },
        description = description?.let { { GeoDescription(it) } },
        trailing =
            if (onClick != null && chevron != null) {
                { Icon(chevron, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else null,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun GeoExpandableRow(
    @StringRes label: Int,
    icon: ImageVector,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    val title = stringResource(label)
    SurfaceRow(
        title = title,
        titleContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
        modifier = Modifier.semantics { toggleableState = ToggleableState(expanded) },
        leading = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailing = {
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                null,
                Modifier.rotate(rotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        onClick = onClick,
    )
}

@Composable
internal fun GeoSwitchRow(
    @StringRes label: Int,
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector = Icons.Outlined.ToggleOn,
    description: String? = null,
    change: (Boolean) -> Unit,
) {
    val title = stringResource(label)
    SurfaceRow(
        title = title,
        leading = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        description = description?.let { { GeoDescription(it) } },
        trailingOutsideClickTarget = true,
        trailing = { modifier ->
            ThemedSwitch(
                checked,
                change,
                enabled,
                modifier.semantics { contentDescription = title },
            )
        },
        enabled = enabled,
        onClick = { change(!checked) },
    )
}

@Composable
internal fun GeoActionButton(
    @StringRes label: Int,
    icon: ImageVector,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    @StringRes compactLabel: Int? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (primary) colors.primary else colors.secondaryContainer
    val foreground = if (primary) colors.onPrimary else colors.onSecondaryContainer
    val contrast =
        (maxOf(background.luminance(), foreground.luminance()) + 0.05f) /
            (minOf(background.luminance(), foreground.luminance()) + 0.05f)
    // The classic palette overrides primary without replacing onPrimary.
    val content =
        when {
            contrast >= 4.5f -> foreground
            background.luminance() >= 0.179f -> Color.Black
            else -> Color.White
        }
    Button(
        onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding =
            PaddingValues(horizontal = if (compactLabel == null) 16.dp else 4.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = background, contentColor = content),
    ) {
        GeoButtonLabel(label, icon, compactLabel)
    }
}

@Composable
internal fun GeoButtonLabel(
    @StringRes label: Int,
    icon: ImageVector?,
    @StringRes compactLabel: Int? = null,
) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(if (compactLabel == null) 6.dp else 4.dp))
    }
    val fullLabel = stringResource(label)
    Text(
        compactLabel?.let { stringResource(it) } ?: fullLabel,
        modifier =
            if (compactLabel == null) Modifier
            else
                Modifier.clearAndSetSemantics {
                    contentDescription = fullLabel
                },
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun GeoBanner(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier =
            modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics {
                liveRegion = LiveRegionMode.Polite
            },
        shape = MaterialTheme.shapes.medium,
        color = if (error) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (error) colors.onErrorContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(icon, null, tint = if (error) colors.onErrorContainer else colors.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
                }
            }
            if (action != null) Row(Modifier.align(Alignment.End)) { action() }
        }
    }
}

@Composable
internal fun GeoNotice(@StringRes title: Int, error: Boolean = false, message: String? = null) {
    GeoBanner(
        title = stringResource(title),
        icon = if (error) Icons.Outlined.ErrorOutline else Icons.Outlined.Info,
        error = error,
    ) {
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun GeoBadge(
    label: String,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    foreground: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(shape = CircleShape, color = container, contentColor = foreground) {
        Text(
            label,
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun GeoPositiveBadge(label: String) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    if (dark) GeoBadge(label, Color(0xFF204834), Color(0xFFC2EFCE))
    else GeoBadge(label, Color(0xFFD9F0E1), Color(0xFF175333))
}

@Composable
internal fun GeoActionBadge(action: RoutingAction) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    when (action) {
        RoutingAction.VPN -> GeoPositiveBadge(action.name)
        RoutingAction.DIRECT -> {
            if (dark) GeoBadge(action.name, Color(0xFF233E62), Color(0xFFC8E1FF))
            else GeoBadge(action.name, Color(0xFFDCEBFF), Color(0xFF163F75))
        }
        RoutingAction.BLOCK -> {
            if (dark) GeoBadge(action.name, Color(0xFF5A2B30), Color(0xFFFFDAD9))
            else GeoBadge(action.name, Color(0xFFFBE2E1), Color(0xFF8A292A))
        }
    }
}

internal fun RoutingAction.description() =
    when (this) {
        RoutingAction.VPN -> R.string.geo_vpn_help
        RoutingAction.DIRECT -> R.string.geo_direct_help
        RoutingAction.BLOCK -> R.string.geo_block_help
    }

@Composable
internal fun GeoActionChoice(
    @StringRes label: Int,
    selected: RoutingAction,
    enabled: Boolean = true,
    compactDescription: Boolean = false,
    change: (RoutingAction) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    SurfaceRow(
        title = stringResource(label),
        leading = { Icon(Icons.Outlined.Security, null) },
        description = {
            GeoActionBadge(selected)
            val explanation =
                if (!compactDescription) selected.description()
                else
                    when (selected) {
                        RoutingAction.VPN -> R.string.geo_vpn_short
                        RoutingAction.DIRECT -> R.string.geo_direct_short
                        RoutingAction.BLOCK -> R.string.geo_block_short
                    }
            GeoDescription(stringResource(explanation))
        },
        trailing = { Icon(Icons.Outlined.KeyboardArrowDown, null) },
        enabled = enabled,
        onClick = { open = true },
    )
    if (open) {
        CustomBottomSheet(
            title = stringResource(label),
            expandFully = true,
            modifier = Modifier.testTag("geo-choice-sheet"),
            options =
                RoutingAction.entries.map { action ->
                    SheetOption(
                        leadingIcon =
                            when (action) {
                                RoutingAction.VPN -> Icons.Outlined.Security
                                RoutingAction.DIRECT -> Icons.AutoMirrored.Outlined.ArrowForward
                                RoutingAction.BLOCK -> Icons.Outlined.Block
                            },
                        label = action.name,
                        selected = selected == action,
                        description = stringResource(action.description()),
                        labelContent = { GeoActionBadge(action) },
                        onClick = {
                            open = false
                            change(action)
                        },
                    )
                },
            onDismiss = { open = false },
        )
    }
}

@Composable
internal fun <T> GeoChoice(
    @StringRes label: Int,
    selected: T,
    options: List<T>,
    text: @Composable (T) -> String,
    enabled: Boolean = true,
    icon: ImageVector = Icons.Outlined.Public,
    description: (@Composable (T) -> String?)? = null,
    optionIcon: (T) -> ImageVector = { icon },
    change: (T) -> Unit,
) =
    GeoChoice(
        stringResource(label),
        selected,
        options,
        text,
        enabled,
        icon,
        description,
        optionIcon,
        change,
    )

@Composable
internal fun <T> GeoChoice(
    title: String,
    selected: T,
    options: List<T>,
    text: @Composable (T) -> String,
    enabled: Boolean = true,
    icon: ImageVector = Icons.Outlined.Public,
    description: (@Composable (T) -> String?)? = null,
    optionIcon: (T) -> ImageVector = { icon },
    change: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    GeoRow(title, icon, text(selected), enabled, Icons.Outlined.KeyboardArrowDown) { open = true }
    if (open) {
        CustomBottomSheet(
            title = title,
            expandFully = true,
            modifier = Modifier.testTag("geo-choice-sheet"),
            options =
                options.map { option ->
                    SheetOption(
                        leadingIcon = optionIcon(option),
                        label = text(option),
                        selected = option == selected,
                        description = description?.invoke(option),
                        onClick = {
                            open = false
                            change(option)
                        },
                    )
                },
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GeoSheet(
    title: String,
    dismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalAppLocked.current) return
    val state =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.imePadding(),
    ) {
        Text(
            title,
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        content()
    }
}

@Composable
internal fun GeoFormSheet(
    title: String,
    dismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    GeoSheet(title, dismiss) {
        Column(
            Modifier.weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
        if (footer != null) {
            HorizontalDivider()
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                footer()
            }
        }
    }
}

@Composable
internal fun GeoCancel(dismiss: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = dismiss, enabled = enabled) { Text(stringResource(R.string.geo_cancel)) }
}
