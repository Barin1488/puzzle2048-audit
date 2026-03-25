package com.shared.vault.network

import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

object ImgbbUploader {
    fun upload(
        httpClient: OkHttpClient,
        apiKey: String,
        photoBytes: ByteArray,
        fileName: String = "photo_${System.currentTimeMillis()}"
    ): String? {
        if (apiKey.isBlank()) return null

        return try {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("key", apiKey)
                .addFormDataPart("name", fileName)
                .addFormDataPart(
                    "image",
                    "photo.jpg",
                    photoBytes.toRequestBody("image/jpeg".toMediaType())
                )
                .build()

            val request = Request.Builder()
                .url("https://api.imgbb.com/1/upload")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string() ?: return null
                if (!response.isSuccessful) return null

                JsonParser.parseString(responseBody)
                    .asJsonObject
                    .getAsJsonObject("data")
                    ?.get("display_url")
                    ?.asString
            }
        } catch (_: Exception) {
            null
        }
    }
}