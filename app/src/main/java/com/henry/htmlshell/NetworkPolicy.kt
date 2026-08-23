package com.henry.htmlshell

import android.net.Uri

val ASSET_HOST = "appassets.androidplatform.net"

// Keep this set easy to edit. No regex.
val ALLOWED_HTTPS_HOSTS = setOf(
    "api.deepseek.com",
    "api.moonshot.cn",
    "api.moonshot.ai",
    "openrouter.ai",
    "api.tavily.com",
    "cdn.jsdelivr.net"
)

fun isAssetUrl(url: Uri): Boolean =
    url.scheme == "https" && url.host == ASSET_HOST

fun isAllowedHttps(url: Uri): Boolean {
    if (url.scheme != "https") return false
    val host = url.host ?: return false
    return host in ALLOWED_HTTPS_HOSTS ||
        ALLOWED_HTTPS_HOSTS.any { host == it || host.endsWith(".$it") }
}
