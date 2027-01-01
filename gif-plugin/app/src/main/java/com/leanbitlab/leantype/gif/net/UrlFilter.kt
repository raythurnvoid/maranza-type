package com.leanbitlab.leantype.gif.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UrlFilter {
    private val IMAGE_HOSTS = setOf(
        "en.wikipedia.org", "wordpress.org", "pd.w.org",
        "api.tvmaze.com", "static.tvmaze.com", "api.memegen.link"
    )
    private val ALLOWED_DOMAINS = setOf(
        "tenor.com",
        "giphy.com",
        "klipy.com",
        "klipy.co",
        "commons.wikimedia.org",
        "thumb.wikimedia.org",
        "upload.wikimedia.org",
        "google.com",
        "gstatic.com"
    )

    fun validateUrl(rawUrl: String): HttpUrl? {
        val httpUrl = rawUrl.toHttpUrlOrNull() ?: return null
        if (httpUrl.scheme != "https") return null
        if (httpUrl.username.isNotEmpty() || httpUrl.password.isNotEmpty()) return null
        if (httpUrl.port != 443) return null

        val host = httpUrl.host.lowercase()
        val isAllowed = host in IMAGE_HOSTS || ALLOWED_DOMAINS.any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
        return if (isAllowed) httpUrl else null
    }
}
