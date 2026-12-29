package com.vimasms.sender.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vimasms.sender.data.ConfigDto
import com.vimasms.sender.data.ResultRequest
import com.vimasms.sender.data.SecurePrefs
import com.vimasms.sender.data.VimaRepository
import com.vimasms.sender.sms.SendMonitor
import com.vimasms.sender.sms.SmsSender
import com.vimasms.sender.util.Notifications
import com.vimasms.sender.util.PhoneUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.time.Instant

/**
 * Foreground service that claims groups from the VimaSMS server, sends each
 * SMS with SmsManager, waits for the carrier's sent result, and posts the
 * outcome back (queueing it locally if the network is down).
 *
 * It never re-sends a failed message unless the user explicitly asks to retry.
 */
class SmsSendService : Service() {
    private data class JobRequest(
        val auto: Boolean,
        val studentIds: List<String>,
        val retryOnly: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val jobsLock = Any()
    private var activeJobs = 0

    @Volatile
    private var stopRequested = false

    private lateinit var prefs: SecurePrefs
    private lateinit var sender: SmsSender

    override fun onCreate() {
        super.onCreate()
        prefs = SecurePrefs(this)
        sender = SmsSender(this)
        Notifications.createChannels(this)
        val notification = Notifications.sendingNotification(
            this,
            "VimaSMS",
            "Ready to send",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                Notifications.SENDING_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(Notifications.SENDING_NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        when (action) {
            ACTION_PAUSE -> {
                prefs.paused = true
                SendMonitor.setPaused(true)
                updateNotification("Paused", "Sending paused. Open VimaSMS to resume.")
                stopIfIdle()
            }
            ACTION_STOP -> {
                stopRequested = true
                scope.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_RESUME, ACTION_SEND_NEXT -> {
                prefs.paused = false
                SendMonitor.setPaused(false)
                enqueue(JobRequest(auto = false, studentIds = emptyList(), retryOnly = false))
            }
            ACTION_AUTO -> {
                enqueue(JobRequest(auto = true, studentIds = emptyList(), retryOnly = false))
            }
            ACTION_RETRY -> {
                val ids = intent.getStringArrayListExtra(EXTRA_STUDENT_IDS).orEmpty()
                if (ids.isNotEmpty()) {
                    prefs.paused = false
                    SendMonitor.setPaused(false)
                    enqueue(JobRequest(auto = false, studentIds = ids, retryOnly = true))
                } else {
                    stopIfIdle()
                }
            }
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopRequested = true
        scope.cancel()
        super.onDestroy()
    }

    private fun enqueue(request: JobRequest) {
        synchronized(jobsLock) { activeJobs += 1 }
        scope.launch {
            try {
                mutex.withLock { handle(request) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = VimaRepository.friendlyError(e)
                SendMonitor.setError(message)
                updateNotification("VimaSMS stopped", message)
            } finally {
                val shouldStop = synchronized(jobsLock) {
                    activeJobs -= 1
                    activeJobs == 0
                }
                if (shouldStop) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun stopIfIdle() {
        val shouldStop = synchronized(jobsLock) { activeJobs == 0 }
        if (shouldStop) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun handle(request: JobRequest) {
        if (!prefs.isConfigured) {
            SendMonitor.setError("Set up this phone first")
            updateNotification("Not set up", "Open VimaSMS and connect this phone.")
            return
        }
        if (request.retryOnly) {
            processRetry(request.studentIds)
        } else {
            processGroups(request.auto)
        }
    }

    private suspend fun processGroups(auto: Boolean) {
        val repo = VimaRepository(this)
        SendMonitor.resetForRun()
        var firstAttempt = true
        var groupNumber = 0

        while (!stopRequested) {
            awaitUnpaused()
            if (stopRequested) return

            SendMonitor.waitingForClaim()
            updateNotification("Checking list", "Fetching today's absentees")

            val autoFlag = auto && firstAttempt
            val claim = try {
                repo.claim(limit = null, studentIds = null, auto = autoFlag)
            } catch (e: HttpException) {
                val errorBody = runCatching { e.response()?.errorBody()?.string() }.getOrNull().orEmpty()
                if (autoFlag) prefs.lastAutoDate = PhoneUtils.todayIstDateKey()
                when {
                    autoFlag && e.code() == 409 && errorBody.contains("auto_already_started") -> {
                        SendMonitor.finished("Today's automatic run already started")
                        updateNotification("VimaSMS", "Automatic run already started today")
                        return
                    }
                    e.code() == 404 -> {
                        SendMonitor.finished("No absentee list yet")
                        updateNotification("VimaSMS", "No absentee list has arrived yet")
                        return
                    }
                    else -> throw e
                }
            }
            firstAttempt = false
            if (auto) prefs.lastAutoDate = PhoneUtils.todayIstDateKey()

            val date = claim.date
            val students = claim.students
            val msgGapMs = claim.config.messageGapMs.coerceAtLeast(0L)
            val groupGapMs = claim.config.groupGapSeconds.coerceAtLeast(0) * 1000L

            if (students.isEmpty()) {
                val note = if (claim.usage.remaining <= 0 && claim.remainingQueued > 0) {
                    "Daily SMS limit reached. Remaining parents are listed to call."
                } else if (claim.remainingQueued > 0) {
                    "No messages could be claimed right now."
                } else {
                    "All absentees handled"
                }
                SendMonitor.finished(note)
                updateNotification("VimaSMS", note)
                return
            }

            groupNumber += 1
            SendMonitor.groupStarted(groupNumber, students.size)
            updateNotification("Sending group $groupNumber", "0 of ${students.size} sent")

            students.forEachIndexed { index, student ->
                if (stopRequested) return
                if (index > 0) delay(msgGapMs)
                awaitUnpaused()
                if (stopRequested) return

                SendMonitor.sendingStudent(student.name, index)
                updateNotification(
                    "Sending group $groupNumber",
                    "${index + 1} of ${students.size} · ${student.name}",
                )

                val outcome = sender.send(
                    contactNumber = student.contactNumber,
                    message = student.message,
                    subscriptionId = prefs.simSubscriptionId.takeIf { it >= 0 },
                )
                val result = ResultRequest(
                    studentId = student.studentId,
                    status = if (outcome.sent) "sent" else "failed",
                    attempt = student.attempt,
                    error = if (outcome.sent) null else outcome.error,
                    sentAt = if (outcome.sent) Instant.now().toString() else null,
                )
                // Failed messages are recorded as failed and left for a manual
                // retry; they are never resent automatically.
                repo.sendResultOrQueue(date, result)
            }
            SendMonitor.update { it.copy(groupSent = students.size, sendingName = "") }

            val remainingQueued = claim.remainingQueued
            val remainingCap = claim.usage.remaining
            if (remainingQueued <= 0 || remainingCap <= 0) {
                val note = if (remainingQueued > 0) {
                    "Daily SMS limit reached. Remaining parents are listed to call."
                } else {
                    "All queued messages handled"
                }
                SendMonitor.finished(note)
                updateNotification("VimaSMS", note)
                return
            }

            if (groupGapMs > 0) {
                waitGap(groupGapMs) { seconds ->
                    SendMonitor.waiting(seconds)
                    updateNotification(
                        "Group $groupNumber done",
                        "Next group in ${seconds}s. Open VimaSMS to pause.",
                    )
                }
            }
        }
    }

    private suspend fun processRetry(ids: List<String>) {
        val repo = VimaRepository(this)
        SendMonitor.resetForRun()
        val uniqueIds = ids.distinct().filter { it.isNotBlank() }
        if (uniqueIds.isEmpty()) {
            SendMonitor.finished("Nothing to retry")
            return
        }

        val config = runCatching { repo.fetchTodayStrict().config }.getOrElse { ConfigDto() }
        val maxGroup = config.groupSize.coerceIn(1, 20)
        val chunks = uniqueIds.chunked(maxGroup)
        var groupNumber = 0
        var gapMs = config.groupGapSeconds.coerceAtLeast(0) * 1000L

        chunks.forEachIndexed { chunkIndex, chunk ->
            if (stopRequested) return
            awaitUnpaused()
            if (stopRequested) return

            groupNumber += 1
            SendMonitor.waitingForClaim()
            updateNotification("Retrying", "Checking ${chunk.size} failed message(s)")

            val claim = try {
                repo.claim(limit = chunk.size.coerceAtMost(maxGroup), studentIds = chunk, auto = false)
            } catch (e: Exception) {
                val message = VimaRepository.friendlyError(e)
                SendMonitor.setError(message)
                updateNotification("Retry failed", message)
                return
            }
            val students = claim.students
            val msgGapMs = claim.config.messageGapMs.coerceAtLeast(0L)
            gapMs = claim.config.groupGapSeconds.coerceAtLeast(0) * 1000L

            if (students.isNotEmpty()) {
                SendMonitor.groupStarted(groupNumber, students.size)
                students.forEachIndexed { index, student ->
                    if (stopRequested) return
                    if (index > 0) delay(msgGapMs)
                    awaitUnpaused()
                    if (stopRequested) return

                    SendMonitor.sendingStudent(student.name, index)
                    updateNotification(
                        "Retrying",
                        "${index + 1} of ${students.size} · ${student.name}",
                    )
                    val outcome = sender.send(
                        contactNumber = student.contactNumber,
                        message = student.message,
                        subscriptionId = prefs.simSubscriptionId.takeIf { it >= 0 },
                    )
                    val result = ResultRequest(
                        studentId = student.studentId,
                        status = if (outcome.sent) "sent" else "failed",
                        attempt = student.attempt,
                        error = if (outcome.sent) null else outcome.error,
                        sentAt = if (outcome.sent) Instant.now().toString() else null,
                    )
                    repo.sendResultOrQueue(claim.date, result)
                }
                SendMonitor.update { it.copy(groupSent = students.size, sendingName = "") }
            }

            if (chunkIndex < chunks.lastIndex) {
                if (gapMs > 0) {
                    waitGap(gapMs) { seconds ->
                        SendMonitor.waiting(seconds)
                        updateNotification("Retry paused", "Next retry group in ${seconds}s")
                    }
                }
            }
        }
        SendMonitor.finished("Retry finished")
        updateNotification("VimaSMS", "Retry complete")
    }

    private suspend fun awaitUnpaused() {
        if (!prefs.paused) {
            SendMonitor.setPaused(false)
            return
        }
        SendMonitor.setPaused(true)
        updateNotification("Paused", "Sending paused. Open VimaSMS to resume.")
        while (prefs.paused && !stopRequested) {
            delay(400)
        }
        SendMonitor.setPaused(false)
    }

    private suspend fun waitGap(totalMs: Long, onTick: (Int) -> Unit) {
        var remaining = totalMs
        while (remaining > 0 && !stopRequested) {
            if (prefs.paused) {
                SendMonitor.setPaused(true)
                delay(300)
                continue
            }
            SendMonitor.setPaused(false)
            val seconds = ((remaining + 999) / 1000).toInt().coerceAtLeast(1)
            onTick(seconds)
            val step = minOf(500L, remaining)
            delay(step)
            remaining -= step
        }
    }

    private fun updateNotification(title: String, text: String) {
        try {
            NotificationManagerCompat.from(this).notify(
                Notifications.SENDING_NOTIFICATION_ID,
                Notifications.sendingNotification(this, title, text),
            )
        } catch (_: SecurityException) {
            // Notification permission revoked while running; service continues.
        }
    }

    companion object {
        const val ACTION_AUTO = "com.vimasms.sender.action.AUTO"
        const val ACTION_SEND_NEXT = "com.vimasms.sender.action.SEND_NEXT"
        const val ACTION_RESUME = "com.vimasms.sender.action.RESUME"
        const val ACTION_PAUSE = "com.vimasms.sender.action.PAUSE"
        const val ACTION_STOP = "com.vimasms.sender.action.STOP"
        const val ACTION_RETRY = "com.vimasms.sender.action.RETRY"
        const val EXTRA_STUDENT_IDS = "student_ids"

        fun startAuto(context: Context) {
            val intent = Intent(context, SmsSendService::class.java).setAction(ACTION_AUTO)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startNextGroup(context: Context) {
            val intent = Intent(context, SmsSendService::class.java).setAction(ACTION_SEND_NEXT)
            ContextCompat.startForegroundService(context, intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, SmsSendService::class.java).setAction(ACTION_RESUME)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, SmsSendService::class.java).setAction(ACTION_PAUSE)
            context.startService(intent)
        }

        fun retry(context: Context, studentIds: List<String>) {
            val intent = Intent(context, SmsSendService::class.java).apply {
                action = ACTION_RETRY
                putStringArrayListExtra(EXTRA_STUDENT_IDS, ArrayList(studentIds))
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
