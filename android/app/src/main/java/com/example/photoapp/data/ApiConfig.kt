package com.example.photoapp.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object ApiConfig {
    private const val DEFAULT_BASE_URL: String = "http://10.0.2.2:8080/"

    @Volatile
    var currentBaseUrl: String = DEFAULT_BASE_URL
        private set

    fun normalizeBaseUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) {
            return DEFAULT_BASE_URL
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        if (!url.endsWith("/")) {
            url += "/"
        }
        return url
    }

    fun setBaseUrl(raw: String): String {
        currentBaseUrl = normalizeBaseUrl(raw)
        return currentBaseUrl
    }

    fun rawPhotoUrl(path: String): String {
        val encodedPath = URLEncoder.encode(path, StandardCharsets.UTF_8.toString())
        return "${currentBaseUrl}api/v1/raw?path=$encodedPath"
    }
}
