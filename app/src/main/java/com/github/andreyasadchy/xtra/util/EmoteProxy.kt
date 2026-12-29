package com.github.andreyasadchy.xtra.util

import okhttp3.Call
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.io.IOException

/** User-selected HTTP CONNECT proxy. Never install a process-wide proxy selector. */
internal object EmoteProxy {
    class Profile(val host: String, val port: Int, val user: String, val password: String) {
        val label get() = "$host:$port"
    }

    fun parse(host: String, port: String, user: String, password: String): Profile? {
        val address = host.trim()
        if (address.isEmpty() || address.any { it in "/?#@\\%" || it.isWhitespace() }) return null
        val normalized = runCatching { HttpUrl.Builder().scheme("https").host(address).build().host }.getOrNull() ?: return null
        val number = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (':' in user || (user.isBlank() && password.isNotEmpty())) return null
        return Profile(normalized, number, user, password)
    }

    fun supports(url: HttpUrl): Boolean {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        val path = url.encodedPath
        return when (url.host) {
            "cdn.7tv.app", "cdn.betterttv.net" -> path.startsWith("/emote/")
            "7tv.io" -> path.startsWith("/v3/emote-sets/") || path.startsWith("/v3/users/twitch/")
            "api.betterttv.net" -> path == "/3/cached/emotes/global" || path.startsWith("/3/cached/users/twitch/")
            else -> false
        }
    }

    private class Route(val profile: Profile) {
        val clients = mutableMapOf<OkHttpClient, OkHttpClient>()

        @Synchronized fun release(base: OkHttpClient) { clients.remove(base) }

        @Synchronized fun client(base: OkHttpClient) = clients.getOrPut(base) {
            val address = InetSocketAddress.createUnresolved(profile.host, profile.port)
            // Share the original dispatcher so previews still have a three-transfer limit.
            base.newBuilder()
                .proxy(Proxy(Proxy.Type.HTTP, address))
                .dns(Dns.SYSTEM)
                .followRedirects(false)
                .followSslRedirects(false)
                .proxyAuthenticator { _, response ->
                    if (response.code != 407 || response.request.method != "CONNECT" ||
                        profile.user.isBlank() || response.request.header("Proxy-Authorization") != null ||
                        response.header("Proxy-Authenticate") == "OkHttp-Preemptive") null
                    else response.request.newBuilder().header(
                        "Proxy-Authorization", Credentials.basic(profile.user, profile.password)
                    ).build()
                }
                .addInterceptor { chain ->
                    try {
                        chain.proceed(chain.request()).also {
                            Diagnostics.record(Diagnostics.Event.EMOTE_PROXY_HTTP, it.code.toLong())
                        }
                    } catch (e: IOException) {
                        Diagnostics.record(Diagnostics.Event.EMOTE_PROXY_ERROR)
                        throw e
                    }
                }.build()
        }
    }

    @Volatile private var route: Route? = null
    val current get() = route?.profile

    fun select(profile: Profile?) {
        route = profile?.let(::Route)
        Diagnostics.record(Diagnostics.Event.EMOTE_PROXY, if (profile == null) 0 else 1)
    }

    internal fun release(base: OkHttpClient) { route?.release(base) }

    fun forUrl(url: String, base: OkHttpClient): OkHttpClient? {
        val selected = route ?: return null
        val target = url.toHttpUrlOrNull() ?: return null
        return if (supports(target)) selected.client(base) else null
    }

    fun factory(base: OkHttpClient) = Call.Factory { request ->
        val selected = route
        if (selected != null && request.method == "GET" && supports(request.url)) {
            selected.client(base).newCall(request)
        } else base.newCall(request)
    }
}
