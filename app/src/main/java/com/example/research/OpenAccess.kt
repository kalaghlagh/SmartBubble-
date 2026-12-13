package com.example.research

import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.encodeUtf8

/** A user-requested, direct open PDF only. No provider credentials, cookies, redirects or LAN access. */
object OpenAccess {
    private val client = OkHttpClient.Builder().addInterceptor(com.example.academic.NetworkBoundary).callTimeout(35,TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val ips = Dns.SYSTEM.lookup(hostname)
                if (ips.isEmpty() || !ips.all(::publicAddress)) throw UnknownHostException()
                return ips
            }
        }).build()

    internal fun publicAddress(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isSiteLocalAddress || ip.isLinkLocalAddress ||
            ip.isLoopbackAddress || ip.isMulticastAddress) return false
        val a = ip.address.map { it.toInt() and 255 }
        return if (a.size == 16) a[0] in 32..63 && !(a[0] == 32 && a[1] == 2)
        else a[0] in 1..223 && !(a[0] == 100 && a[1] in 64..127) &&
            !(a[0] == 198 && a[1] in 18..19)
    }

    suspend fun download(p: Paper): ByteArray {
        val url = p.openUrl.toHttpUrl()
        require(p.open == true && url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
        val call = client.newCall(Request.Builder().url(url).header("Accept","application/pdf").build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val bytes = response.use {
                            require(it.isSuccessful)
                            val body = requireNotNull(it.body)
                            require(body.contentLength() <= 12_000_000)
                            val source = body.source()
                            require(source.rangeEquals(0,"%PDF-".encodeUtf8()) && !source.request(12_000_001))
                            source.readByteArray()
                        }
                        continuation.resume(bytes)
                    } catch (e: Exception) { continuation.resumeWithException(e) }
                }
            })
        }
    }
}
