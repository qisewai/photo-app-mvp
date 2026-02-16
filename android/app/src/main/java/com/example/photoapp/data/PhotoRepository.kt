package com.example.photoapp.data

class PhotoRepository(
    private var cachedApi: PhotoApi? = null, // 缓存的 API 客户端
    private var cachedBaseUrl: String = "" // 当前缓存对应的后端地址
) {
    @Synchronized
    private fun api(baseUrl: String): PhotoApi {
        val normalized = ApiConfig.normalizeBaseUrl(baseUrl)
        if (cachedApi == null || cachedBaseUrl != normalized) {
            cachedApi = PhotoApiFactory.create(normalized)
            cachedBaseUrl = normalized
        }
        return cachedApi!!
    }

    suspend fun scan(baseUrl: String, rootPath: String? = null): ScanResponse {
        return api(baseUrl).scan(ScanRequest(root_path = rootPath))
    }

    suspend fun fetchPhotos(baseUrl: String, page: Int, pageSize: Int): List<PhotoItem> {
        return api(baseUrl).listPhotos(page = page, pageSize = pageSize).items
    }
}
