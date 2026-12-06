package com.zaneschepke.wireguardautotunnel.data.network

import com.zaneschepke.wireguardautotunnel.data.entity.GitHubRelease
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

class GitHubRateLimitException : Exception("GitHub release API rate limit reached")

class KtorGitHubApi(private val client: HttpClient) : GitHubApi {
    override suspend fun getReleases(owner: String, repo: String): Result<List<GitHubRelease>> {
        return try {
            val releases = mutableListOf<GitHubRelease>()
            var page = 1
            do {
                val response = client.get("https://api.github.com/repos/$owner/$repo/releases") {
                    parameter("per_page", 100)
                    parameter("page", page++)
                    timeout { requestTimeoutMillis = 15_000 }
                }
                if (
                    response.status == HttpStatusCode.TooManyRequests ||
                        (response.status == HttpStatusCode.Forbidden &&
                            (response.headers["X-RateLimit-Remaining"] == "0" ||
                                response.headers["Retry-After"] != null))
                ) {
                    return Result.failure(GitHubRateLimitException())
                }
                if (response.status != HttpStatusCode.OK) {
                    return Result.failure(Exception("GitHub release API returned HTTP ${response.status.value}"))
                }
                releases.addAll(response.body<List<GitHubRelease>>())
            } while (response.headers["Link"]?.contains("rel=\"next\"") == true)
            Result.success(releases)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
