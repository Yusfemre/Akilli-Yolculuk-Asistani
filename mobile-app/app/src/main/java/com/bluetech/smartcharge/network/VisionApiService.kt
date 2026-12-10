package com.bluetech.smartcharge.network

import com.google.gson.annotations.SerializedName
import okhttp3.MultipartBody
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part

data class HealthResponse(
    val status: String = ""
)

data class VisionMetrics(
    val ear: Double = 0.0,
    val mar: Double = 0.0,
    val gesture: String = "NONE",
    val angle: Double = 0.0,
    @SerializedName("rep_count")
    val repCount: Int = 0
)

data class AnalyzeResponse(
    val mode: String = "DRIVING",
    val status: String = "SAFE",
    val metrics: VisionMetrics = VisionMetrics(),
    val message: String = "",
    @SerializedName("annotated_image")
    val annotatedImage: String = ""
)

interface VisionApiService {

    @GET("health")
    suspend fun checkHealth(): Response<HealthResponse>

    @Multipart
    @POST("analyze")
    suspend fun analyzeFrame(
        @Part file: MultipartBody.Part,
        @Part("mode") mode: RequestBody,
        @Part("reset_counter") resetCounter: RequestBody
    ): Response<AnalyzeResponse>
}
