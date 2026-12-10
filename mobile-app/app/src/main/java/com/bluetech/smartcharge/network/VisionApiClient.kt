package com.bluetech.smartcharge.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Ana Ekranda kaydedilen yerel ağ IP/Port adresine göre dinamik Retrofit istemcisi sağlar.
 */
object VisionApiClient {

    private var cachedBaseUrl: String? = null
    private var cachedService: VisionApiService? = null

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun getService(rawBaseUrl: String): VisionApiService {
        val normalizedBaseUrl = rawBaseUrl.trim().trimEnd('/') + "/"
        val existing = cachedService
        if (cachedBaseUrl == normalizedBaseUrl && existing != null) {
            return existing
        }

        val created = Retrofit.Builder()
            .baseUrl(normalizedBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(VisionApiService::class.java)

        cachedBaseUrl = normalizedBaseUrl
        cachedService = created
        return created
    }

    suspend fun sendFrame(
        baseUrl: String,
        jpegBytes: ByteArray,
        mode: String,
        resetCounter: Boolean = false
    ): Response<AnalyzeResponse> {
        val imageBody = jpegBytes.toRequestBody("image/jpeg".toMediaType())
        val filePart = MultipartBody.Part.createFormData("file", "frame.jpg", imageBody)
        val textMediaType = "text/plain".toMediaType()
        val modeBody = mode.toRequestBody(textMediaType)
        val resetBody = resetCounter.toString().toRequestBody(textMediaType)

        return getService(baseUrl).analyzeFrame(
            file = filePart,
            mode = modeBody,
            resetCounter = resetBody
        )
    }
}
