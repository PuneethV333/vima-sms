package com.vimasms.sender.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

interface VimaApi {
    @GET("api/batches/today")
    suspend fun getToday(): TodayResponse

    @POST("api/batches/today/claim")
    suspend fun claim(@Body body: ClaimRequest): ClaimResponse

    @POST("api/results")
    suspend fun postResults(@Body body: ResultsRequest): ResultsResponse

    @PATCH("api/students/{studentId}")
    suspend fun markContacted(@Path("studentId") studentId: String): StudentDto

    @POST("api/device")
    suspend fun registerDevice(@Body body: DeviceRequest): DeviceResponse
}
