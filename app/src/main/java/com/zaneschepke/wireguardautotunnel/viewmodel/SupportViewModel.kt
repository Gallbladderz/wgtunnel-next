package com.zaneschepke.wireguardautotunnel.viewmodel

import androidx.lifecycle.ViewModel
import com.dokar.sonner.ToastType
import com.zaneschepke.wireguardautotunnel.BuildConfig
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.data.network.GitHubRateLimitException
import com.zaneschepke.wireguardautotunnel.domain.repository.GlobalEffectRepository
import com.zaneschepke.wireguardautotunnel.domain.repository.UpdateRepository
import com.zaneschepke.wireguardautotunnel.domain.sideeffect.GlobalSideEffect
import com.zaneschepke.wireguardautotunnel.ui.state.SupportUiState
import com.zaneschepke.wireguardautotunnel.util.StringValue
import java.io.IOException
import org.orbitmvi.orbit.OrbitContainerHost
import org.orbitmvi.orbit.viewmodel.orbitContainer
import timber.log.Timber

class SupportViewModel(
    private val updateRepository: UpdateRepository,
    private val globalEffectRepository: GlobalEffectRepository,
) : OrbitContainerHost<SupportUiState, SupportUiState, Nothing>, ViewModel() {

    override val container = orbitContainer<SupportUiState, Nothing>(SupportUiState())

    fun checkForUpdate() = intent {
        if (state.isLoading) return@intent
        reduce { state.copy(isLoading = true, appUpdate = null) }
        showMessage(R.string.checking_for_update, ToastType.Info)
        updateRepository.checkForUpdate(BuildConfig.VERSION_NAME).fold(
            onSuccess = { update ->
                reduce { state.copy(isLoading = false, appUpdate = update) }
                if (update == null) showMessage(R.string.no_compatible_update, ToastType.Info)
            },
            onFailure = { error ->
                reduce { state.copy(isLoading = false) }
                Timber.w(error, "GitHub release check failed")
                val message = when (error) {
                    is GitHubRateLimitException -> R.string.update_rate_limited
                    is IOException -> R.string.update_network_unavailable
                    else -> R.string.update_check_failed
                }
                showMessage(message, ToastType.Error)
            },
        )
    }

    private suspend fun showMessage(message: Int, type: ToastType) {
        postSideEffect(GlobalSideEffect.Snackbar(StringValue.StringResource(message), type))
    }

    suspend fun postSideEffect(globalSideEffect: GlobalSideEffect) {
        globalEffectRepository.post(globalSideEffect)
    }

    fun dismissUpdate() = intent { reduce { state.copy(appUpdate = null) } }
}
