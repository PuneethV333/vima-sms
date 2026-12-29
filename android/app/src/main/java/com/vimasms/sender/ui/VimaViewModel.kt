package com.vimasms.sender.ui

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vimasms.sender.data.ApiClient
import com.vimasms.sender.data.SecurePrefs
import com.vimasms.sender.data.StudentDto
import com.vimasms.sender.data.TodayResponse
import com.vimasms.sender.data.VimaRepository
import com.vimasms.sender.service.SmsSendService
import com.vimasms.sender.sms.SendMonitor
import com.vimasms.sender.sms.SendState
import com.vimasms.sender.util.PhoneUtils
import com.vimasms.sender.util.SimOption
import com.vimasms.sender.work.UploadWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VimaViewModel(application: Application) : AndroidViewModel(application) {
    private val app: Application = application
    private val prefs = SecurePrefs(application)
    private val repo = VimaRepository(application)

    val sendState: StateFlow<SendState> = SendMonitor.state

    // ---- Setup / connection ----
    var configured by mutableStateOf(prefs.isConfigured)
        private set
    var serverUrlInput by mutableStateOf(prefs.serverUrl)
    var deviceKeyInput by mutableStateOf("")
    var setupBusy by mutableStateOf(false)
        private set
    var setupError by mutableStateOf<String?>(null)
        private set
    var setupNotice by mutableStateOf<String?>(null)
        private set
    var sims by mutableStateOf<List<SimOption>>(emptyList())
        private set
    var selectedSimId by mutableStateOf(prefs.simSubscriptionId)
        private set
    var selectedSimLabel by mutableStateOf(prefs.simLabel)
        private set

    // ---- Today / batch ----
    var today by mutableStateOf<TodayResponse?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var offline by mutableStateOf(false)
        private set
    var todayError by mutableStateOf<String?>(null)
        private set
    var offlineMessage by mutableStateOf<String?>(null)
        private set
    var actionError by mutableStateOf<String?>(null)
    var paused by mutableStateOf(prefs.paused)
        private set
    var pendingUploads by mutableStateOf(repo.pendingCount())
        private set
    var batteryOptimizedIgnored by mutableStateOf(isIgnoringBattery())
        private set
    var selectedStudentId by mutableStateOf<String?>(null)
        private set
    var contactedBusyId by mutableStateOf<String?>(null)
        private set
    var uploadingNow by mutableStateOf(false)
        private set

    private var refreshing = false
    private var pollJob: Job? = null
    private var autoStartAttemptedDate: String? = null

    fun start() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                if (configured) refreshToday()
                delay(3000)
            }
        }
        if (configured) refreshToday()
    }

    fun onResume() {
        refreshBattery()
        refreshSims()
        pendingUploads = repo.pendingCount()
        if (configured) refreshToday()
    }

    fun context(): Context = app

    fun prepareSetup() {
        serverUrlInput = prefs.serverUrl
        deviceKeyInput = ""
        setupError = null
        setupNotice = null
        refreshSims()
    }

    private fun isIgnoringBattery(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(app.packageName)
    }

    fun refreshBattery() {
        batteryOptimizedIgnored = isIgnoringBattery()
    }

    fun refreshSims() {
        sims = PhoneUtils.listSims(app)
    }

    fun selectSim(subscriptionId: Int, label: String) {
        selectedSimId = subscriptionId
        selectedSimLabel = label
        prefs.simSubscriptionId = subscriptionId
        prefs.simLabel = label
    }

    fun connect(onConnected: () -> Unit) {
        val url = serverUrlInput.trim().trimEnd('/')
        val oldUrl = prefs.serverUrl
        val oldKey = prefs.deviceKey
        val key = deviceKeyInput.trim().ifBlank { oldKey ?: "" }
        setupError = null
        setupNotice = null

        if (!ApiClient.isValidHttps(url)) {
            setupError = "Enter a valid https:// server address"
            return
        }
        if (key.length < 16) {
            setupError = "Enter the device key from the server (at least 16 characters)"
            return
        }

        viewModelScope.launch {
            setupBusy = true
            try {
                prefs.serverUrl = url
                prefs.deviceKey = key
                ApiClient.invalidate()

                // Verify the key and reachability before finishing setup.
                val data = repo.fetchTodayStrict()
                today = data
                offline = false
                todayError = null
                offlineMessage = null
                configured = true
                deviceKeyInput = ""

                val token = repo.currentFcmToken()
                if (token != null) {
                    prefs.rememberToken(token)
                    runCatching { repo.registerDevice(token) }
                } else {
                    setupNotice = "Phone connected. Push notifications need a real google-services.json in the build."
                }

                UploadWorker.schedulePeriodic(app)
                refreshSims()
                refreshBattery()
                pendingUploads = repo.pendingCount()
                onConnected()
            } catch (e: Exception) {
                setupError = VimaRepository.friendlyError(e)
                if (configured) {
                    prefs.serverUrl = oldUrl
                    prefs.deviceKey = oldKey
                } else {
                    prefs.clearConnection()
                }
                ApiClient.invalidate()
            } finally {
                setupBusy = false
            }
        }
    }

    fun disconnect() {
        prefs.clearConnection()
        ApiClient.invalidate()
        configured = false
        today = null
        offline = false
        todayError = null
        offlineMessage = null
        selectedStudentId = null
        serverUrlInput = ""
        deviceKeyInput = ""
        autoStartAttemptedDate = null
    }

    fun refreshToday() {
        if (!configured || refreshing) return
        refreshing = true
        if (today == null) loading = true
        viewModelScope.launch {
            try {
                val result = repo.fetchToday()
                if (result.data != null) {
                    today = result.data
                    offline = result.offline
                    offlineMessage = if (result.offline) result.error else null
                    if (!result.offline) todayError = null
                    maybeAutoStart(result.data)
                } else {
                    offline = result.offline
                    todayError = result.error ?: "Could not load today's list"
                }
                pendingUploads = repo.pendingCount()
            } finally {
                refreshing = false
                loading = false
            }
        }
    }

    private fun maybeAutoStart(data: TodayResponse) {
        if (!configured) return
        val todayKey = PhoneUtils.todayIstDateKey()
        if (data.autoStartedAt != null) {
            prefs.lastAutoDate = todayKey
            return
        }
        if (paused) return
        if (prefs.lastAutoDate == todayKey) return
        if (!data.batchExists || data.counts.queued <= 0) return
        if (!PhoneUtils.hasSmsPermission(app)) return
        if (SendMonitor.state.value.running) return
        if (autoStartAttemptedDate == todayKey) return

        autoStartAttemptedDate = todayKey
        try {
            prefs.lastAutoDate = todayKey
            SmsSendService.startAuto(app)
        } catch (e: Exception) {
            actionError = "Could not start automatic sending: ${e.message ?: "background start blocked"}"
        }
    }

    fun pauseSending() {
        paused = true
        prefs.paused = true
        runCatching { SmsSendService.pause(app) }
    }

    fun resumeSending() {
        if (!configured) return
        if (!PhoneUtils.hasSmsPermission(app)) {
            actionError = "SMS permission is required to send"
            return
        }
        val todayKey = PhoneUtils.todayIstDateKey()
        paused = false
        prefs.paused = false
        prefs.lastAutoDate = todayKey
        autoStartAttemptedDate = todayKey
        actionError = null
        try {
            SmsSendService.resume(app)
        } catch (e: Exception) {
            actionError = "Could not start sending: ${e.message ?: "background start blocked"}"
        }
    }

    fun retryStudents(studentIds: List<String>) {
        if (studentIds.isEmpty()) return
        if (!configured) return
        if (!PhoneUtils.hasSmsPermission(app)) {
            actionError = "SMS permission is required to retry"
            return
        }
        paused = false
        prefs.paused = false
        actionError = null
        try {
            SmsSendService.retry(app, studentIds)
        } catch (e: Exception) {
            actionError = "Could not start retry: ${e.message ?: "background start blocked"}"
        }
    }

    fun openStudent(studentId: String) {
        selectedStudentId = studentId
    }

    fun closeStudent() {
        selectedStudentId = null
    }

    fun markContacted(studentId: String) {
        if (contactedBusyId != null) return
        contactedBusyId = studentId
        actionError = null
        viewModelScope.launch {
            try {
                repo.markContacted(studentId)
                refreshToday()
            } catch (e: Exception) {
                actionError = VimaRepository.friendlyError(e)
            } finally {
                contactedBusyId = null
            }
        }
    }

    fun uploadPendingNow() {
        if (uploadingNow) return
        uploadingNow = true
        viewModelScope.launch {
            try {
                val remaining = repo.uploadPending()
                pendingUploads = remaining
                if (remaining > 0) {
                    actionError = "Still offline. $remaining result(s) will upload when the network returns."
                    UploadWorker.enqueueImmediate(app)
                } else {
                    actionError = null
                }
            } catch (e: Exception) {
                actionError = VimaRepository.friendlyError(e)
                UploadWorker.enqueueImmediate(app)
            } finally {
                uploadingNow = false
            }
        }
    }

    fun clearActionMessage() {
        actionError = null
    }

    fun selectedStudent(): StudentDto? {
        val id = selectedStudentId ?: return null
        return today?.students?.firstOrNull { it.studentId == id }
    }
}
