package com.zaneschepke.wireguardautotunnel.data.repository

import android.os.Build
import com.vdurmont.semver4j.Semver
import com.vdurmont.semver4j.SemverException
import com.zaneschepke.wireguardautotunnel.data.entity.GitHubRelease
import com.zaneschepke.wireguardautotunnel.data.network.GitHubApi
import com.zaneschepke.wireguardautotunnel.domain.model.AppUpdate
import com.zaneschepke.wireguardautotunnel.domain.repository.UpdateRepository
import com.zaneschepke.wireguardautotunnel.util.Constants
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

class GitHubUpdateRepository(
    private val gitHubApi: GitHubApi,
    private val githubOwner: String,
    private val githubRepo: String,
    private val ioDispatcher: CoroutineDispatcher,
) : UpdateRepository {

    override suspend fun checkForUpdate(currentVersion: String): Result<AppUpdate?> =
        withContext(ioDispatcher) {
            gitHubApi.getReleases(githubOwner, githubRepo).mapCatching {
                selectUpdate(it, currentVersion, Build.SUPPORTED_ABIS.toList())
            }
        }

    companion object {
        internal fun selectUpdate(
            releases: List<GitHubRelease>,
            currentVersion: String,
            supportedAbis: List<String>,
        ): AppUpdate? {
            val installed = Semver(currentVersion, Semver.SemverType.STRICT)
            var newest = installed
            var update: AppUpdate? = null
            for (release in releases) {
                if (release.draft || !release.tagName.startsWith("v")) continue
                val versionName = release.tagName.removePrefix("v")
                val version =
                    try {
                        Semver(versionName, Semver.SemverType.STRICT)
                    } catch (_: SemverException) {
                        continue
                    }
                if (installed.isStable && (release.prerelease || !version.isStable)) continue
                if (version <= newest) continue

                val apk = ApkAssetSelector.select(release.assets, versionName, supportedAbis)
                    ?: continue
                val releaseUrl = "${Constants.RELEASES_URL}/tag/${release.tagName}"
                if (release.htmlUrl != releaseUrl) continue
                newest = version
                update = AppUpdate(versionName, releaseUrl, apk.name)
            }
            return update
        }
    }
}
