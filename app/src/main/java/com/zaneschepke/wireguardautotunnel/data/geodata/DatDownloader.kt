package com.zaneschepke.wireguardautotunnel.data.geodata

import com.wgtunnel.backend.GeoDatDestinationRejected
import com.wgtunnel.backend.GeoDatTransport
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class DatResponse(val length: Long?, val etag: String?, val lastModified: String?)

internal class DatDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(PublicDatDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun download(
        source: String,
        previous: DatVersion?,
        route: GeoDatTransport.Snapshot = GeoDatTransport.snapshot(),
        consume: suspend (InputStream, DatResponse) -> Unit,
    ): Boolean = try {
        withTimeout(120_000L) {
            for (attempt in 0..2) {
                try {
                    return@withTimeout request(source, previous, route, consume)
                } catch (failure: DatException) {
                    val retry = failure.code in setOf(DatError.NetworkUnavailable, DatError.Timeout) ||
                        failure.httpStatus in listOf(429, 500, 502, 503, 504)
                    if (!retry || attempt == 2) throw failure
                    delay(1_000L shl attempt)
                }
            }
            error("unreachable")
        }
    } catch (_: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        throw DatException(DatError.Timeout)
    }

    private suspend fun request(
        source: String,
        previous: DatVersion?,
        route: GeoDatTransport.Snapshot,
        consume: suspend (InputStream, DatResponse) -> Unit,
    ): Boolean = coroutineScope {
        var url = validatedUrl(source)
        val visited = mutableSetOf<HttpUrl>()
        repeat(6) { hop ->
            if (!visited.add(url)) throw DatException(DatError.UnsafeSource)
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
            if (hop == 0) {
                previous?.etag?.let { request.header("If-None-Match", it) }
                previous?.lastModified?.let { request.header("If-Modified-Since", it) }
            }
            val sockets = try {
                route.socketFactory(url.host, url.port)
            } catch (_: IOException) {
                throw DatException(DatError.NetworkUnavailable)
            }
            // A Geo connection is scoped to one origin, one hop and one runtime.
            // The route address below is only a placeholder consumed by the factory.
            val pool = sockets?.let { ConnectionPool(0, 1, TimeUnit.SECONDS) }
            val hopClient = if (sockets == null) client else client.newBuilder()
                .proxy(Proxy.NO_PROXY)
                .dns { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
                .socketFactory(sockets)
                .connectionPool(requireNotNull(pool))
                .build()
            val call = hopClient.newCall(request.build())
            val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                route.requireCurrent()
                call.execute().use { response ->
                    route.requireCurrent()
                    when (response.code) {
                        301, 302, 303, 307, 308 -> {
                            val location = response.header("Location") ?: throw DatException(DatError.UnsafeSource)
                            val redirect = url.resolve(location) ?: throw DatException(DatError.UnsafeSource)
                            url = validatedUrl(redirect.toString())
                        }
                        304 -> {
                            if (hop > 0 || (previous?.etag == null && previous?.lastModified == null)) {
                                throw DatException(DatError.HttpError, 304)
                            }
                            return@coroutineScope false
                        }
                        200 -> {
                            if (response.header("Content-Encoding")?.equals("identity", true) == false) {
                                throw DatException(DatError.InvalidFormat)
                            }
                            val body = response.body
                            val lengths = response.headers.values("Content-Length")
                            val length = lengths.singleOrNull()?.toLongOrNull()
                            if (lengths.isNotEmpty() && (length == null || length < 0 ||
                                    response.header("Transfer-Encoding") != null)) {
                                throw DatException(DatError.InvalidLength)
                            }
                            consume(
                                body.byteStream(),
                                DatResponse(
                                    length,
                                    response.header("ETag")?.validValidator()?.takeIf { hop == 0 },
                                    response.header("Last-Modified")?.validValidator()?.takeIf { hop == 0 },
                                ),
                            )
                            route.requireCurrent()
                            return@coroutineScope true
                        }
                        else -> throw DatException(DatError.HttpError, response.code)
                    }
                }
            } catch (_: SocketTimeoutException) {
                ensureActive()
                throw DatException(DatError.Timeout)
            } catch (_: SSLException) {
                ensureActive()
                throw DatException(DatError.TlsError)
            } catch (_: ProtocolException) {
                ensureActive()
                throw DatException(DatError.InvalidLength)
            } catch (failure: IOException) {
                ensureActive()
                throw DatException(
                    if (failure is UnsafeDatAddress || failure is GeoDatDestinationRejected) DatError.UnsafeSource
                    else DatError.NetworkUnavailable,
                )
            } finally {
                cancellation.cancel()
                pool?.evictAll()
            }
        }
        throw DatException(DatError.UnsafeSource)
    }

    companion object {
        fun validatedUrl(input: String): HttpUrl {
            if (input.length > 2048 || input.any { it <= ' ' || it.code == 92 }) throw DatException(DatError.UnsafeSource)
            val url = input.toHttpUrlOrNull() ?: throw DatException(DatError.UnsafeSource)
            val authority = input.substringAfter("://", "").takeWhile { it != '/' && it != '?' && it != '#' }
            val host = url.host.trimEnd('.')
            if (!url.isHttps || authority.isEmpty() || '@' in authority || url.fragment != null ||
                host == "localhost" || host.endsWith(".localhost")) throw DatException(DatError.UnsafeSource)
            // OkHttp can use a numeric host without consulting custom DNS.
            if (':' in host || host.all { it.isDigit() || it == '.' }) {
                val address = try {
                    InetAddress.getByName(host)
                } catch (_: UnknownHostException) {
                    throw DatException(DatError.UnsafeSource)
                }
                if (!PublicDatDns.allowed(address)) throw DatException(DatError.UnsafeSource)
            }
            return url
        }

        private fun String.validValidator() = takeIf { length <= 512 && all { it in ' '..'~' } }
    }
}

private class UnsafeDatAddress : UnknownHostException()

internal object PublicDatDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).also { addresses ->
            if (addresses.isEmpty() || addresses.any { !allowed(it) }) throw UnsafeDatAddress()
        }

    fun allowed(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 255
        val second = bytes[1].toInt() and 255
        val third = bytes[2].toInt() and 255
        return if (bytes.size == 4) {
            first in 1..223 && !(first == 100 && second in 64..127) &&
                !(first == 192 && (second == 0 || (second == 88 && third == 99))) &&
                !(first == 198 && (second in 18..19 || (second == 51 && third == 100))) &&
                !(first == 203 && second == 0 && third == 113)
        } else {
            first in 32..63 && !(first == 32 && second == 2) &&
                !(first == 32 && second == 1 && (third < 2 || (third == 13 && (bytes[3].toInt() and 255) == 184))) &&
                !(first == 63 && second == 255)
        }
    }
}
