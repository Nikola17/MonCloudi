package com.lagradost.cloudstream3.network

import android.webkit.CookieManager
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.Interceptor
import okhttp3.Response
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Android bridge for CloudStream extensions that instantiate `CloudflareKiller`. */
class CloudflareKiller : Interceptor {
    companion object {
        const val TAG = "CloudflareKiller"
        private val shared = ConcurrentHashMap<String, Map<String, String>>()

        fun parseCookieMap(cookie: String): Map<String, String> = cookie.split(";").associate {
            val split = it.split("=", limit = 2)
            (split.getOrNull(0)?.trim() ?: "") to (split.getOrNull(1)?.trim() ?: "")
        }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
    }

    val savedCookies: MutableMap<String, Map<String, String>> = shared

    fun getCookieHeaders(url: String): Headers {
        val host = runCatching { URI(url).host }.getOrNull()
        val cookies = host?.let { savedCookies[it] }
            ?: runCatching { CookieManager.getInstance().getCookie(url)?.let(::parseCookieMap) }.getOrNull()
            ?: emptyMap()
        val cookieHeader = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val map = mutableMapOf<String, String>()
        if (cookieHeader.isNotEmpty()) map["cookie"] = cookieHeader
        return map.toHeaders()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val existing = savedCookies[req.url.host]
            ?: runCatching { CookieManager.getInstance().getCookie(req.url.toString())?.let(::parseCookieMap) }.getOrNull()
        if (!existing.isNullOrEmpty()) {
            val merged = (req.header("cookie")?.let(::parseCookieMap).orEmpty() + existing)
                .entries.joinToString("; ") { "${it.key}=${it.value}" }
            val next = req.newBuilder().header("cookie", merged).build()
            return chain.proceed(next)
        }
        return chain.proceed(req)
    }
}
