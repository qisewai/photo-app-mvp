package com.example.photoapp

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class PhotoApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        val dispatcher = Dispatcher().apply {
            // 以滚动稳定优先：适当收敛并发，减少解码/网络竞争引发的抖动。
            maxRequests = 12
            maxRequestsPerHost = 6
        }
        val connectionPool = ConnectionPool(
            maxIdleConnections = 8,
            keepAliveDuration = 3,
            timeUnit = TimeUnit.MINUTES
        )
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .dispatcher(dispatcher)
            .connectionPool(connectionPool)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    // 降低缓存占比，减少低内存机型 GC 压力。
                    .maxSizePercent(0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(200L * 1024 * 1024)
                    .build()
            }
            .build()
    }
}
