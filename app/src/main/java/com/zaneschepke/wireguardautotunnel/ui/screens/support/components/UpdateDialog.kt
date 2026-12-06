package com.zaneschepke.wireguardautotunnel.ui.screens.support.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.domain.model.AppUpdate
import com.zaneschepke.wireguardautotunnel.ui.common.dialog.InfoDialog

@Composable
fun UpdateDialog(update: AppUpdate, dismiss: () -> Unit, openRelease: (String) -> Unit) {
    InfoDialog(
        title = stringResource(R.string.update_available),
        body = { Text(stringResource(R.string.update_release_asset, update.version, update.apkFileName)) },
        onDismiss = dismiss,
        onAttest = {
            openRelease(update.releaseUrl)
            dismiss()
        },
        confirmText = stringResource(R.string.open_releases),
        dismissText = stringResource(R.string.cancel),
    )
}
