package com.zaneschepke.wireguardautotunnel.data.repository

import com.zaneschepke.wireguardautotunnel.data.entity.Asset
import com.zaneschepke.wireguardautotunnel.data.entity.GitHubRelease
import com.zaneschepke.wireguardautotunnel.util.Constants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubUpdateRepositoryTest {
    @Test
    fun betaComparesNumericPrereleaseAndPrefersDeviceAbi() {
        val releases = listOf(
            release("1.0.0-beta.2"),
            release("1.0.0-beta.10", "-armv7", "", "-arm64", prerelease = true),
            release("1.0.0-beta.11", "-armv7", prerelease = true),
            release("1.1.0", draft = true),
        )
        val update = GitHubUpdateRepository.selectUpdate(releases, "1.0.0-beta.1", listOf("arm64-v8a"))
        assertEquals("1.0.0-beta.10", update?.version)
        assertEquals("wgtunnel-next-v1.0.0-beta.10-arm64.apk", update?.apkFileName)
    }

    @Test
    fun stableIgnoresPrereleasesAndFallsBackToUniversal() {
        val releases = listOf(
            release("9.0.0-beta.1", prerelease = true),
            release("8.0.0-beta.1"),
            release("7.0.0", prerelease = true),
            release("1.0.1", "-arm64", ""),
            release("1.0.0"),
        )
        val update = GitHubUpdateRepository.selectUpdate(releases, "1.0.0", listOf("x86_64", "x86"))
        assertEquals("1.0.1", update?.version)
        assertEquals("wgtunnel-next-v1.0.1.apk", update?.apkFileName)
        assertNull(GitHubUpdateRepository.selectUpdate(releases, "1.0.1", listOf("x86_64")))
        assertNull(GitHubUpdateRepository.selectUpdate(emptyList(), "1.0.1", listOf("x86_64")))
    }

    private fun release(
        version: String,
        vararg suffixes: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): GitHubRelease {
        val tag = "v$version"
        val url = "${Constants.RELEASES_URL}/tag/$tag"
        return GitHubRelease(
            tagName = tag,
            htmlUrl = url,
            assets = suffixes.ifEmpty { arrayOf("") }.map { suffix ->
                val name = "wgtunnel-next-$tag$suffix.apk"
                Asset(name = name, browserDownloadUrl = "$url/$name")
            },
            draft = draft,
            prerelease = prerelease,
        )
    }
}
