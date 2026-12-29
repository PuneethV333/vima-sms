package com.vimasms.sender.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vimasms.sender.R
import com.vimasms.sender.data.StudentDto
import com.vimasms.sender.data.TodayResponse
import com.vimasms.sender.util.PhoneUtils
import kotlin.math.ceil

@Composable
fun BrandHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.logo_mark),
            contentDescription = "VimaSMS",
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = VimaText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(text = subtitle, color = VimaMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        color = VimaMuted,
        fontSize = 12.sp,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
fun SetupScreen(
    vm: VimaViewModel,
    canCancel: Boolean,
    hasPhonePermission: Boolean,
    onCancel: () -> Unit,
    onConnected: () -> Unit,
    onRequestPhonePermission: () -> Unit,
) {
    var simMenuOpen by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.logo_mark),
            contentDescription = "VimaSMS logo",
            modifier = Modifier.size(128.dp),
        )
        Spacer(Modifier.height(4.dp))
        Row {
            Text("Vima", color = VimaText, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("SMS", color = VimaAccent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Set up this phone as the college sender",
            color = VimaMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))

        Column(modifier = Modifier.fillMaxWidth()) {
            FieldLabel("Server address")
            VimaTextField(
                value = vm.serverUrlInput,
                onValueChange = { vm.serverUrlInput = it },
                placeholder = "https://sms.example.in",
                enabled = !vm.setupBusy,
            )
            Spacer(Modifier.height(14.dp))

            FieldLabel("Device key")
            VimaTextField(
                value = vm.deviceKeyInput,
                onValueChange = { vm.deviceKeyInput = it },
                placeholder = if (vm.configured) "Leave blank to keep the saved key" else "Device key from the server",
                enabled = !vm.setupBusy,
                isPassword = !showKey,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    text = if (showKey) "Hide key" else "Show key",
                    color = VimaAccent,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { showKey = !showKey },
                )
            }
            Spacer(Modifier.height(10.dp))

            FieldLabel("SIM to send from")
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VimaSurface)
                        .border(1.dp, VimaBorder, RoundedCornerShape(12.dp))
                        .clickable(enabled = !vm.setupBusy) { simMenuOpen = true }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = vm.selectedSimLabel,
                        color = VimaText,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text("▾", color = VimaMuted, fontSize = 16.sp)
                }
                DropdownMenu(
                    expanded = simMenuOpen,
                    onDismissRequest = { simMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Default SIM", color = VimaText) },
                        onClick = {
                            simMenuOpen = false
                            vm.selectSim(-1, "Default SIM")
                        },
                    )
                    vm.sims.forEach { sim ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(sim.label, color = VimaText)
                                    if (sim.carrier.isNotBlank()) {
                                        Text(sim.carrier, color = VimaMuted, fontSize = 11.sp)
                                    }
                                }
                            },
                            onClick = {
                                simMenuOpen = false
                                vm.selectSim(sim.subscriptionId, sim.label)
                            },
                        )
                    }
                }
            }
            if (!hasPhonePermission) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Allow phone access to list the SIMs in this phone.",
                        color = VimaMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Allow",
                        color = VimaAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clickable { onRequestPhonePermission() },
                    )
                }
            }
        }

        vm.setupError?.let { error ->
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaDanger.copy(alpha = 0.12f))
                    .border(1.dp, VimaDanger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(text = error, color = VimaDanger, fontSize = 13.sp)
            }
        }
        vm.setupNotice?.let { notice ->
            Spacer(Modifier.height(12.dp))
            Text(text = notice, color = VimaWarning, fontSize = 12.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(22.dp))
        GradientButton(
            text = when {
                vm.setupBusy -> "Connecting…"
                vm.configured -> "Save connection"
                else -> "Connect phone"
            },
            onClick = { vm.connect(onConnected) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !vm.setupBusy,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "SMS permission is asked next.",
            color = VimaMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "The phone talks to the server only over HTTPS. The device key is stored encrypted on this phone.",
            color = VimaMuted.copy(alpha = 0.75f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
        if (canCancel) {
            Spacer(Modifier.height(18.dp))
            OutlinePillButton(
                text = "Cancel",
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CountCell(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = value, color = VimaText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = VimaMuted, fontSize = 13.sp)
    }
}

@Composable
fun TodayScreen(
    vm: VimaViewModel,
    hasSmsPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val send = vm.sendState.collectAsState().value
    val data = vm.today
    val dateKey = data?.date?.takeIf { it.isNotBlank() } ?: PhoneUtils.todayIstDateKey()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        BrandHeader(
            title = "Today",
            subtitle = "${PhoneUtils.displayDate(dateKey)}, first run at 10:00",
        )
        Spacer(Modifier.height(18.dp))

        if (!hasSmsPermission) {
            SectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "SMS permission needed",
                        color = VimaText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "VimaSMS needs permission to send SMS from this phone. Without it, absentee messages cannot go out.",
                        color = VimaMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    GradientButton(
                        text = "Allow SMS permission",
                        onClick = onRequestPermissions,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinePillButton(
                        text = "Open app settings",
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (vm.offline) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaWarning.copy(alpha = 0.10f))
                    .border(1.dp, VimaWarning.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(
                    text = buildString {
                        append("Offline — showing the last saved list.")
                        vm.offlineMessage?.let { append(" $it") }
                    },
                    color = VimaWarning,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        vm.actionError?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaDanger.copy(alpha = 0.12f))
                    .border(1.dp, VimaDanger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(text = error, color = VimaDanger, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
        }

        if (vm.loading && data == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = VimaAccent)
                Spacer(Modifier.height(14.dp))
                Text("Loading today's list…", color = VimaMuted, fontSize = 13.sp)
            }
            return@Column
        }

        if (data == null) {
            SectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Could not load today's list",
                        color = VimaText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = vm.todayError ?: "Check the connection and try again.",
                        color = VimaMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinePillButton(
                        text = "Retry",
                        onClick = { vm.refreshToday() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        val counts = data.counts
        val total = counts.total
        val sent = counts.sent
        val failedCount = counts.failed + counts.unknown
        val fraction = if (total > 0) sent.toFloat() / total.toFloat() else 0f
        val groupSize = data.config.groupSize.coerceAtLeast(1)
        val totalGroups = if (total > 0) ceil(total.toDouble() / groupSize.toDouble()).toInt() else 0

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = sent.toString(),
                color = VimaText,
                fontSize = 64.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 68.sp,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "of $total sent",
                color = VimaMuted,
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xFF2A2342)),
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(VimaGradientBrush),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val groupLine = when {
            send.nextGroupInSeconds != null -> {
                val currentGroup = send.groupNumber.coerceAtLeast(1)
                val ofTotal = totalGroups.coerceAtLeast(currentGroup)
                "Group $currentGroup of $ofTotal. Next group in ${send.nextGroupInSeconds} s."
            }
            send.running && send.waitingForClaim -> "Checking for the next group…"
            send.running && send.sendingName.isNotBlank() -> {
                val ofTotal = totalGroups.coerceAtLeast(send.groupNumber)
                "Group ${send.groupNumber} of $ofTotal · sending to ${send.sendingName}"
            }
            send.running && send.groupTotal > 0 -> {
                val ofTotal = totalGroups.coerceAtLeast(send.groupNumber)
                "Group ${send.groupNumber} of $ofTotal · finishing group"
            }
            total == 0 -> "No absentees on today's list yet."
            vm.paused -> "Paused. Tap Resume sending to continue."
            counts.queued > 0 -> "Waiting to send. Tap Resume sending."
            counts.toCall > 0 -> "Remaining parents are listed to call."
            failedCount > 0 -> "Some messages failed. Check Needs action."
            else -> "All messages handled for today."
        }
        Text(text = groupLine, color = VimaMuted, fontSize = 13.sp)

        if (data.batchExists && total == 0) {
            Spacer(Modifier.height(16.dp))
            SectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "No absentees today",
                        color = VimaText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "The college office posted a list with nobody marked absent, or attendance is still being submitted.",
                        color = VimaMuted,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        if (!data.batchExists) {
            Spacer(Modifier.height(16.dp))
            SectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "No list yet",
                        color = VimaText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Today's absentee list will appear here once the college office submits attendance.",
                        color = VimaMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinePillButton(
                        text = "Check again",
                        onClick = { vm.refreshToday() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = VimaBorder.copy(alpha = 0.6f))
        Spacer(Modifier.height(16.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            CountCell(value = sent.toString(), label = "Sent", modifier = Modifier.weight(1f))
            CountCell(value = counts.queued.toString(), label = "Queued", modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            CountCell(value = failedCount.toString(), label = "Failed", modifier = Modifier.weight(1f))
            CountCell(value = counts.toCall.toString(), label = "To call", modifier = Modifier.weight(1f))
        }

        Spacer(Modifier.height(16.dp))
        val limitText = if (counts.toCall > 0) {
            "Daily limit is ${data.usage.limit} SMS. The other ${counts.toCall} are listed to call."
        } else {
            "Daily limit is ${data.usage.limit} SMS · ${data.usage.used} used today."
        }
        Text(text = limitText, color = VimaMuted, fontSize = 13.sp)

        Spacer(Modifier.height(16.dp))
        val running = send.running && !vm.paused
        if (running) {
            OutlinePillButton(
                text = "Pause sending",
                onClick = { vm.pauseSending() },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            val canSend = data.batchExists && (vm.paused || counts.queued > 0 || send.running)
            GradientButton(
                text = if (vm.paused) "Resume sending" else "Resume sending",
                onClick = { vm.resumeSending() },
                modifier = Modifier.fillMaxWidth(),
                enabled = canSend,
            )
        }
        val finishNote = send.finishedNote
        if (!send.running && finishNote != null) {
            Spacer(Modifier.height(10.dp))
            Text(text = finishNote, color = VimaMuted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun TabHeader(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            color = if (selected) VimaAccent else VimaMuted,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) VimaAccent else Color.Transparent),
        )
    }
}

@Composable
fun NeedsActionScreen(
    vm: VimaViewModel,
    onOpenSettings: () -> Unit,
) {
    val data = vm.today
    var tab by rememberSaveable { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        val failedEntries = data?.students?.filter { it.status == "failed" || it.status == "unknown" }.orEmpty()
        val toCallEntries = data?.students?.filter { it.status == "to_call" }.orEmpty()
        val notReached = data?.counts?.let { it.failed + it.unknown + it.toCall } ?: 0

        BrandHeader(
            title = "Needs action",
            subtitle = "$notReached parents not reached",
        )
        Spacer(Modifier.height(8.dp))

        if (vm.offline) {
            Text(
                text = "Offline — showing the last saved list.",
                color = VimaWarning,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        vm.actionError?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaDanger.copy(alpha = 0.12f))
                    .padding(10.dp),
            ) {
                Text(text = error, color = VimaDanger, fontSize = 12.sp)
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            TabHeader(
                text = "Failed ${failedEntries.size}",
                selected = tab == 0,
                modifier = Modifier.weight(1f),
                onClick = { tab = 0 },
            )
            TabHeader(
                text = "To call ${toCallEntries.size}",
                selected = tab == 1,
                modifier = Modifier.weight(1f),
                onClick = { tab = 1 },
            )
        }
        Spacer(Modifier.height(6.dp))

        if (data == null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("No list loaded yet", color = VimaText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    vm.todayError ?: "Connect to the server and refresh today's list.",
                    color = VimaMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
                OutlinePillButton(
                    text = "Retry",
                    onClick = { vm.refreshToday() },
                    modifier = Modifier.width(160.dp),
                )
            }
        } else if (tab == 0) {
            if (failedEntries.isEmpty()) {
                EmptyNeedsState(
                    title = "No failed messages",
                    body = "Messages that the carrier rejects will appear here so you can retry them individually or together.",
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(failedEntries, key = { it.studentId }) { student ->
                        FailedRow(
                            student = student,
                            onClick = { vm.openStudent(student.studentId) },
                            onRetry = { vm.retryStudents(listOf(student.studentId)) },
                        )
                        HorizontalDivider(color = VimaBorder.copy(alpha = 0.5f))
                    }
                }
                Spacer(Modifier.height(12.dp))
                GradientButton(
                    text = "Retry all ${failedEntries.size} failed",
                    onClick = { vm.retryStudents(failedEntries.map { it.studentId }) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
        } else {
            if (toCallEntries.isEmpty()) {
                EmptyNeedsState(
                    title = "No parents to call",
                    body = "Anyone who could not get an SMS because of the daily limit will be listed here to call instead.",
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(toCallEntries, key = { it.studentId }) { student ->
                        ToCallRow(
                            student = student,
                            onClick = { vm.openStudent(student.studentId) },
                            onCall = { dialParent(vm.context(), student.contactNumber) },
                        )
                        HorizontalDivider(color = VimaBorder.copy(alpha = 0.5f))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun EmptyNeedsState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(VimaAccent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("✓", color = VimaAccent, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(14.dp))
        Text(text = title, color = VimaText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            text = body,
            color = VimaMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 18.dp),
        )
    }
}

@Composable
private fun FailedRow(
    student: StudentDto,
    onClick: () -> Unit,
    onRetry: () -> Unit,
) {
    val isUnknown = student.status == "unknown"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = student.name, color = VimaText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${student.className}, ${student.section}",
                color = VimaMuted,
                fontSize = 12.sp,
            )
        }
        Text(
            text = if (isUnknown) "Unknown" else "Failed",
            color = if (isUnknown) VimaWarning else VimaDanger,
            fontSize = 12.sp,
        )
        Spacer(Modifier.width(10.dp))
        OutlinePillButton(
            text = "Retry",
            onClick = onRetry,
            modifier = Modifier.width(74.dp),
            compact = true,
        )
    }
}

@Composable
private fun ToCallRow(
    student: StudentDto,
    onClick: () -> Unit,
    onCall: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = student.name, color = VimaText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${student.className}, ${student.section}",
                color = VimaMuted,
                fontSize = 12.sp,
            )
        }
        Text(text = "To call", color = VimaWarning, fontSize = 12.sp)
        Spacer(Modifier.width(10.dp))
        OutlinePillButton(
            text = "Call",
            onClick = onCall,
            modifier = Modifier.width(74.dp),
            compact = true,
        )
    }
}

@Composable
fun StudentDetailScreen(
    vm: VimaViewModel,
    student: StudentDto?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", color = VimaText, fontSize = 30.sp, fontWeight = FontWeight.Light)
            }
            Spacer(Modifier.width(6.dp))
            Image(
                painter = painterResource(R.drawable.logo_mark),
                contentDescription = "VimaSMS",
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = student?.name ?: "Student",
                    color = VimaText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (student != null) "${student.className}, ${student.section}" else "",
                    color = VimaMuted,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        if (student == null) {
            SectionCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Student not in today's list",
                        color = VimaText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "The list may have been refreshed or the student was removed.",
                        color = VimaMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinePillButton(
                        text = "Back",
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            return@Column
        }

        vm.actionError?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaDanger.copy(alpha = 0.12f))
                    .padding(12.dp),
            ) {
                Text(text = error, color = VimaDanger, fontSize = 13.sp)
            }
        }

        Text("Parent number", color = VimaMuted, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            text = student.contactNumber,
            color = VimaText,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(18.dp))

        Text("Message", color = VimaMuted, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        SectionCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = student.message ?: "Message preview is not available for this student.",
                color = VimaText,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${student.parts} SMS part${if (student.parts == 1) "" else "s"}",
            color = VimaMuted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(18.dp))

        val time = PhoneUtils.timeIst(student.sentAt)
            ?: if (student.status == "sending") "Sending…" else "—"
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = time, color = VimaText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                val detail = when (student.status) {
                    "unknown" -> "This message may already be sent. Retrying uses another SMS from today's limit."
                    "failed" -> student.error ?: "Carrier rejected the message"
                    "to_call" -> "Daily SMS limit reached — call the parent"
                    "contacted" -> "Marked as contacted"
                    "queued" -> "Waiting in today's queue"
                    "sending" -> "Waiting for the carrier to confirm"
                    "sent" -> student.error ?: "Carrier accepted the message"
                    else -> student.error ?: ""
                }
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        color = if (student.status == "failed") VimaDanger else VimaMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = statusLabel(student.status),
                color = statusColor(student.status),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(20.dp))

        val retryEnabled = student.status == "failed" || student.status == "unknown"
        GradientButton(
            text = if (student.status == "unknown") "Retry SMS (may already be sent)" else "Retry SMS",
            onClick = { vm.retryStudents(listOf(student.studentId)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = retryEnabled,
        )
        if (!retryEnabled) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Retry is available for failed or unconfirmed messages only.",
                color = VimaMuted,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinePillButton(
            text = "Call parent",
            onClick = { dialParent(vm.context(), student.contactNumber) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        val canMarkContacted = student.status == "queued" || student.status == "failed" ||
            student.status == "unknown" || student.status == "to_call"
        OutlinePillButton(
            text = when {
                vm.contactedBusyId == student.studentId -> "Marking…"
                student.status == "contacted" -> "Contacted"
                else -> "Mark as contacted"
            },
            onClick = { vm.markContacted(student.studentId) },
            modifier = Modifier.fillMaxWidth(),
            enabled = canMarkContacted && vm.contactedBusyId == null,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Phone numbers are never written to logs. Use Call parent to open your dialer.",
            color = VimaMuted.copy(alpha = 0.75f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Server connection settings",
            color = VimaAccent,
            fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clickable(onClick = onOpenSettings),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SettingsScreen(
    vm: VimaViewModel,
    onEditConnection: () -> Unit,
    onDisableBatteryOptimization: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val send = vm.sendState.collectAsState().value
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        BrandHeader(title = "Settings", subtitle = "Connection, SIM and reliability")
        Spacer(Modifier.height(18.dp))

        vm.actionError?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(VimaDanger.copy(alpha = 0.12f))
                    .padding(12.dp),
            ) {
                Text(text = error, color = VimaDanger, fontSize = 13.sp)
            }
        }

        SectionCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Connection", color = VimaText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                SettingsRow("Server", vm.serverUrlInput.ifBlank { "Not set" })
                SettingsRow("Device key", if (vm.configured) "Saved (encrypted)" else "Not set")
                SettingsRow("SIM to send from", vm.selectedSimLabel)
                Spacer(Modifier.height(12.dp))
                OutlinePillButton(
                    text = "Edit connection",
                    onClick = onEditConnection,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinePillButton(
                    text = "Disconnect this phone",
                    onClick = { vm.disconnect() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        SectionCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Sending", color = VimaText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val status = when {
                    send.running && !vm.paused -> "Sending group ${send.groupNumber}…"
                    vm.paused -> "Paused"
                    else -> "Idle"
                }
                SettingsRow("Status", status)
                SettingsRow("Paused", if (vm.paused) "Yes" else "No")
                SettingsRow(
                    "Waiting uploads",
                    if (vm.pendingUploads == 0) "None" else "${vm.pendingUploads} result(s)",
                )
                Spacer(Modifier.height(10.dp))
                if (send.running && !vm.paused) {
                    OutlinePillButton(
                        text = "Pause sending",
                        onClick = { vm.pauseSending() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    GradientButton(
                        text = "Resume sending",
                        onClick = { vm.resumeSending() },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = vm.configured && (vm.paused || (vm.today?.counts?.queued ?: 0) > 0 || send.running),
                    )
                }
                if (vm.pendingUploads > 0) {
                    Spacer(Modifier.height(8.dp))
                    OutlinePillButton(
                        text = if (vm.uploadingNow) "Uploading…" else "Upload waiting results now",
                        onClick = { vm.uploadPendingNow() },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !vm.uploadingNow,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        SectionCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Keep VimaSMS awake", color = VimaText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Android may delay or stop messages if battery optimisation is on. Allow VimaSMS to run without restrictions so the 10:00 absentee list sends on time.",
                    color = VimaMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (vm.batteryOptimizedIgnored) {
                        "Battery optimisation is off for VimaSMS (good)."
                    } else {
                        "Battery optimisation is on for VimaSMS."
                    },
                    color = if (vm.batteryOptimizedIgnored) VimaSuccess else VimaWarning,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                if (!vm.batteryOptimizedIgnored) {
                    GradientButton(
                        text = "Disable battery optimisation",
                        onClick = onDisableBatteryOptimization,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinePillButton(
                        text = "Open battery settings",
                        onClick = onDisableBatteryOptimization,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinePillButton(
                    text = "Open app settings",
                    onClick = onOpenAppSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "VimaSMS 1.0.0 · Only this phone sends SMS. Keep the device key private.",
            color = VimaMuted.copy(alpha = 0.75f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(text = label, color = VimaMuted, fontSize = 13.sp, modifier = Modifier.width(120.dp))
        Text(text = value, color = VimaText, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

fun dialParent(context: Context, rawNumber: String) {
    val cleaned = rawNumber.filter { it.isDigit() || it == '+' }
    val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", cleaned, null)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

fun requestIgnoreBatteryOptimization(context: Context) {
    val direct = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(direct) }.isFailure) {
        runCatching { context.startActivity(fallback) }
    }
}
