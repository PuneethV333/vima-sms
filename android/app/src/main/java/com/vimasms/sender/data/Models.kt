package com.vimasms.sender.data

import com.google.gson.annotations.SerializedName

data class CountsDto(
    val total: Int = 0,
    val queued: Int = 0,
    val sending: Int = 0,
    val sent: Int = 0,
    val failed: Int = 0,
    val unknown: Int = 0,
    @SerializedName("to_call") val toCall: Int = 0,
    val contacted: Int = 0,
)

data class UsageDto(
    val used: Int = 0,
    val limit: Int = 95,
    val remaining: Int = 0,
)

data class ConfigDto(
    val dailyLimit: Int = 95,
    val groupSize: Int = 20,
    val groupGapSeconds: Int = 90,
    val messageGapMs: Long = 3000,
    val staleSendingMinutes: Int = 10,
)

data class StudentDto(
    val studentId: String = "",
    val contactNumber: String = "",
    val name: String = "",
    @SerializedName("class") val className: String = "",
    val section: String = "",
    val smsSent: Boolean = false,
    val status: String = "queued",
    val attempts: Int = 0,
    val error: String? = null,
    val sentAt: String? = null,
    val message: String? = null,
    val parts: Int = 1,
)

data class TodayResponse(
    val date: String = "",
    val batchExists: Boolean = false,
    val autoStartedAt: String? = null,
    val serverTime: String? = null,
    val config: ConfigDto = ConfigDto(),
    val usage: UsageDto = UsageDto(),
    val counts: CountsDto = CountsDto(),
    val students: List<StudentDto> = emptyList(),
)

data class ClaimRequest(
    val limit: Int? = null,
    val studentIds: List<String>? = null,
    val auto: Boolean? = null,
)

data class ClaimedStudent(
    val studentId: String = "",
    val contactNumber: String = "",
    val name: String = "",
    @SerializedName("class") val className: String = "",
    val section: String = "",
    val message: String = "",
    val parts: Int = 1,
    val attempt: Int = 1,
    val status: String = "sending",
)

data class ClaimResponse(
    val date: String = "",
    val autoStartedAt: String? = null,
    val students: List<ClaimedStudent> = emptyList(),
    val usage: UsageDto = UsageDto(),
    val counts: CountsDto = CountsDto(),
    val remainingQueued: Int = 0,
    val config: ConfigDto = ConfigDto(),
)

data class ResultRequest(
    val studentId: String,
    val status: String,
    val attempt: Int,
    val error: String? = null,
    val sentAt: String? = null,
)

data class ResultsRequest(
    val date: String,
    val results: List<ResultRequest>,
)

data class ResultsResponse(
    val applied: Int = 0,
    val ignored: Int = 0,
)

data class DeviceRequest(
    val token: String,
    val label: String? = null,
)

data class DeviceResponse(
    val token: String = "",
    val updated: Boolean = false,
)

data class PendingResult(
    val date: String,
    val result: ResultRequest,
)
