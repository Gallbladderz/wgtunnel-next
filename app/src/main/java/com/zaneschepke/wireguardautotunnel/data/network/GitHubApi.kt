package com.zaneschepke.wireguardautotunnel.data.network

import com.zaneschepke.wireguardautotunnel.data.entity.GitHubRelease

interface GitHubApi {
    suspend fun getReleases(owner: String, repo: String): Result<List<GitHubRelease>>
}
