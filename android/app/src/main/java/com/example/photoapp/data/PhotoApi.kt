package com.example.photoapp.data

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

interface PhotoApi {
    @POST("api/v1/scan")
    suspend fun scan(@Body request: ScanRequest = ScanRequest()): ScanResponse

    @GET("api/v1/photos")
    suspend fun listPhotos(
        @Query("page") page: Int,
        @Query("page_size") pageSize: Int
    ): PhotoListResponse
}

object PhotoApiFactory {
    fun create(baseUrl: String): PhotoApi {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(PhotoApi::class.java)
    }
}
