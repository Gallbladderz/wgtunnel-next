package com.zaneschepke.wireguardautotunnel.di

import android.os.StrictMode
import com.zaneschepke.wireguardautotunnel.BuildConfig
import com.zaneschepke.wireguardautotunnel.data.network.GitHubApi
import com.zaneschepke.wireguardautotunnel.data.network.KtorClient
import com.zaneschepke.wireguardautotunnel.data.network.KtorGitHubApi
import com.zaneschepke.wireguardautotunnel.data.repository.GitHubUpdateRepository
import com.zaneschepke.wireguardautotunnel.domain.repository.UpdateRepository
import com.zaneschepke.wireguardautotunnel.util.Constants
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

val networkModule = module {
    single {
        val client =
            if (BuildConfig.DEBUG) {
                val oldPolicy = StrictMode.allowThreadDiskReads()
                try {
                    KtorClient.create()
                } finally {
                    StrictMode.setThreadPolicy(oldPolicy)
                }
            } else {
                KtorClient.create()
            }
        client
    }
    singleOf(::KtorGitHubApi) bind GitHubApi::class

    single<UpdateRepository> {
        GitHubUpdateRepository(
            get(),
            Constants.RELEASE_REPOSITORY_OWNER,
            Constants.RELEASE_REPOSITORY_NAME,
            get(named(Dispatcher.IO)),
        )
    }
}
