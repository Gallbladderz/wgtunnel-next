package com.zaneschepke.wireguardautotunnel.ui.screens.support

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.dokar.sonner.ToastType
import com.zaneschepke.wireguardautotunnel.BuildConfig
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.domain.sideeffect.GlobalSideEffect
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.common.button.SurfaceRow
import com.zaneschepke.wireguardautotunnel.ui.common.functions.rememberClipboardHelper
import com.zaneschepke.wireguardautotunnel.ui.common.label.GroupLabel
import com.zaneschepke.wireguardautotunnel.ui.common.text.DescriptionText
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import com.zaneschepke.wireguardautotunnel.ui.screens.support.components.UpdateDialog
import com.zaneschepke.wireguardautotunnel.util.Constants
import com.zaneschepke.wireguardautotunnel.util.StringValue
import com.zaneschepke.wireguardautotunnel.util.extensions.launchSupportEmail
import com.zaneschepke.wireguardautotunnel.util.extensions.openWebUrl
import com.zaneschepke.wireguardautotunnel.viewmodel.SupportViewModel
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.orbitmvi.orbit.compose.collectAsState

@Composable
fun SupportScreen(
    viewModel: SupportViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val supportState by viewModel.collectAsState()

    val clipboardManager = rememberClipboardHelper()

    fun openWebUrl(url: String) {
        context.openWebUrl(url).onFailure {
            scope.launch {
                viewModel.postSideEffect(
                    GlobalSideEffect.Snackbar(
                        StringValue.StringResource(R.string.no_browser_detected),
                        ToastType.Error,
                    ),
                )
            }
        }
    }

    val version = remember { "v${BuildConfig.VERSION_NAME}" }
    supportState.appUpdate?.let { update ->
        UpdateDialog(update, { viewModel.dismissUpdate() }, ::openWebUrl)
    }

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Top),
    ) {
        Column {
            GroupLabel(stringResource(R.string.resources), Modifier.padding(horizontal = 16.dp))
            SurfaceRow(
                leading = { Icon(Icons.Outlined.Balance, contentDescription = null) },
                title = stringResource(R.string.licenses),
                onClick = { navController.push(Route.License) },
                requestInitialFocus = true,
            )
        }
        Column {
            GroupLabel(
                stringResource(R.string.contact),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SurfaceRow(
                leading = {
                    Icon(
                        ImageVector.vectorResource(R.drawable.github),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                },
                title = stringResource(R.string.open_issue),
                trailing = { Icon(Icons.AutoMirrored.Outlined.Launch, null) },
                onClick = { openWebUrl(Constants.ISSUES_URL) },
            )
            SurfaceRow(
                leading = { Icon(Icons.Outlined.Mail, contentDescription = null) },
                title = stringResource(R.string.email_description),
                trailing = { Icon(Icons.AutoMirrored.Outlined.Launch, null) },
                onClick = {
                    context.launchSupportEmail().onFailure {
                        scope.launch {
                            viewModel.postSideEffect(
                                GlobalSideEffect.Snackbar(
                                    StringValue.StringResource(R.string.no_email_detected),
                                    ToastType.Error,
                                ),
                            )
                        }
                    }
                },
            )
        }
        Column {
            val attribution = stringResource(R.string.upstream_attribution)
            val attributionStyle =
                TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary))
            GroupLabel(
                stringResource(R.string.other),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SurfaceRow(
                leading = { Icon(Icons.Outlined.Memory, contentDescription = null) },
                title = stringResource(R.string.about),
                description = {
                    Column {
                        DescriptionText(stringResource(R.string.version_template, version))
                        DescriptionText(
                            stringResource(
                                R.string.flavor_template,
                                "${BuildConfig.FLAVOR} / ${BuildConfig.BUILD_TYPE}",
                            ),
                        )
                    }
                },
                expandedContent = {
                    DescriptionText(
                        buildAnnotatedString {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = Constants.UPSTREAM_URL,
                                    styles = attributionStyle,
                                    linkInteractionListener = { openWebUrl(Constants.UPSTREAM_URL) },
                                ),
                            ) {
                                append(attribution)
                            }
                        },
                    )
                },
                onClick = {
                    clipboardManager.copy(if (BuildConfig.DEBUG) "$version-debug" else version)
                },
            )
            if (BuildConfig.BUILD_TYPE != "geoCandidate") {
                val isNext = BuildConfig.FLAVOR == Constants.NEXT_FLAVOR
                SurfaceRow(
                    leading = { Icon(Icons.Outlined.InstallMobile, contentDescription = null) },
                    title = stringResource(
                        if (isNext) R.string.check_for_update else R.string.open_releases,
                    ),
                    onClick = {
                        if (isNext) viewModel.checkForUpdate() else openWebUrl(Constants.RELEASES_URL)
                    },
                    trailingOutsideClickTarget = isNext,
                    trailing = { modifier ->
                        if (isNext) {
                            IconButton(
                                onClick = { openWebUrl(Constants.RELEASES_URL) },
                                modifier = modifier,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Launch,
                                    stringResource(R.string.open_releases),
                                )
                            }
                        } else {
                            Icon(Icons.AutoMirrored.Outlined.Launch, null)
                        }
                    },
                )
            }
        }
    }
}
