package com.example.photoapp.data.api

import com.example.photoapp.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * API 配置管理
 */
object ApiConfig {
    private const val DEFAULT_BASE_URL = "http://10.0.2.2:8080/"
    private const val CONNECT_TIMEOUT = 30L
    private const val READ_TIMEOUT = 60L
    private const val WRITE_TIMEOUT = 60L

    private var currentBaseUrl: String = DEFAULT_BASE_URL
    private var photoApi: PhotoApi? = null

    /**
     * 获取当前基础 URL
     */
    fun getBaseUrl(): String = currentBaseUrl

    /**
     * 设置新的基础 URL
     */
    fun setBaseUrl(url: String): String {
        val normalized = normalizeUrl(url)
        if (normalized != currentBaseUrl) {
            currentBaseUrl = normalized
            photoApi = null // 重置 API 实例
        }
        return normalized
    }

    /**
     * 获取 PhotoApi 实例
     */
    fun getPhotoApi(): PhotoApi {
        return photoApi ?: createPhotoApi().also { photoApi = it }
    }

    /**
     * 重置 API 实例（用于 URL 变更后）
     */
    fun resetApi() {
        photoApi = null
    }

    /**
     * 规范化 URL
     */
    private fun normalizeUrl(url: String): String {
        var normalized = url.trim()
        // 添加协议前缀
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
            normalized = "http://$normalized"
        }
        // 确保以斜杠结尾
        if (!normalized.endsWith("/")) {
            normalized = "$normalized/"
        }
        return normalized
    }

    /**
     * 创建 PhotoApi 实例
     */
    private fun createPhotoApi(): PhotoApi {
        val loggingInterceptor = HttpLoggingInterceptor().apply {
            // 仅调试包输出完整网络日志，避免线上泄露敏感信息。
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT, TimeUnit.SECONDS)
            .addInterceptor(loggingInterceptor)
            .build()

        return Retrofit.Builder()
            .baseUrl(currentBaseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(PhotoApi::class.java)
    }

    /**
     * 构建原图 URL（公共 API）
     */
    fun buildRawPhotoUrl(path: String): String {
        val encodedPath = java.net.URLEncoder.encode(path, "UTF-8")
        return "${currentBaseUrl}api/v1/raw?path=$encodedPath"
    }

    /**
     * 构建管理员原图 URL
     */
    fun buildAdminRawPhotoUrl(path: String, token: String? = null): String {
        val encodedPath = java.net.URLEncoder.encode(path, "UTF-8")
        val base = "${currentBaseUrl}api/v1/admin/raw?path=$encodedPath"
        return if (token != null) {
            "$base&token=$token"
        } else {
            base
        }
    }

    /**
     * 构建预览图 URL
     */
    fun buildPreviewUrl(path: String, size: String = "viewer", token: String? = null): String {
        val encodedPath = java.net.URLEncoder.encode(path, "UTF-8")
        val base = "${currentBaseUrl}api/v1/admin/preview?path=$encodedPath&size=$size"
        return if (token != null) {
            "$base&token=$token"
        } else {
            base
        }
    }

    /**
     * 构建认证头
     */
    fun buildAuthHeader(token: String): String {
        return "Bearer $token"
    }
}
