package com.vimasms.sender

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vimasms.sender.ui.NavItem
import com.vimasms.sender.ui.NeedsActionScreen
import com.vimasms.sender.ui.SettingsScreen
import com.vimasms.sender.ui.SetupScreen
import com.vimasms.sender.ui.StudentDetailScreen
import com.vimasms.sender.ui.TodayScreen
import com.vimasms.sender.ui.VimaBackground
import com.vimasms.sender.ui.VimaBorder
import com.vimasms.sender.ui.VimaSurface
import com.vimasms.sender.ui.VimaTheme
import com.vimasms.sender.ui.VimaViewModel
import com.vimasms.sender.ui.openAppSettings
import com.vimasms.sender.ui.requestIgnoreBatteryOptimization
import com.vimasms.sender.util.PhoneUtils

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VimaTheme {
                VimaRoot()
            }
        }
    }
}

@Composable
private fun VimaRoot(vm: VimaViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var permissionTick by remember { mutableStateOf(0) }
    var tabIndex by rememberSaveable { mutableStateOf(0) }
    var setupVisible by rememberSaveable { mutableStateOf(!vm.configured) }

    LaunchedEffect(Unit) { vm.start() }
    LaunchedEffect(vm.configured) {
        if (!vm.configured) setupVisible = true
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionTick += 1
                vm.onResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasSms = remember(permissionTick) { PhoneUtils.hasSmsPermission(context) }
    val hasPhone = remember(permissionTick) { PhoneUtils.hasPhoneStatePermission(context) }

    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionTick += 1
        vm.onResume()
    }

    val requestSmsAndPhone: () -> Unit = {
        val permissions = mutableListOf<String>()
        if (!hasSms) permissions.add(Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!hasPhone) permissions.add(Manifest.permission.READ_PHONE_STATE)
        if (permissions.isNotEmpty()) {
            permissionLauncher.launch(permissions.toTypedArray())
        } else {
            permissionTick += 1
            vm.onResume()
        }
    }

    val requestPhone: () -> Unit = {
        if (hasPhone) {
            permissionTick += 1
            vm.refreshSims()
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
        }
    }

    LaunchedEffect(hasPhone) { vm.refreshSims() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VimaBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        when {
            setupVisible -> SetupScreen(
                vm = vm,
                canCancel = vm.configured,
                hasPhonePermission = hasPhone,
                onCancel = { setupVisible = false },
                onConnected = {
                    setupVisible = false
                    requestSmsAndPhone()
                },
                onRequestPhonePermission = requestPhone,
            )

            vm.selectedStudentId != null -> StudentDetailScreen(
                vm = vm,
                student = vm.selectedStudent(),
                onBack = { vm.closeStudent() },
                onOpenSettings = {
                    vm.closeStudent()
                    tabIndex = 2
                },
            )

            else -> Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (tabIndex) {
                        0 -> TodayScreen(
                            vm = vm,
                            hasSmsPermission = hasSms,
                            onRequestPermissions = requestSmsAndPhone,
                            onOpenSettings = { openAppSettings(context) },
                        )

                        1 -> NeedsActionScreen(vm = vm, onOpenSettings = { tabIndex = 2 })

                        else -> SettingsScreen(
                            vm = vm,
                            onEditConnection = {
                                vm.prepareSetup()
                                setupVisible = true
                            },
                            onDisableBatteryOptimization = {
                                requestIgnoreBatteryOptimization(context)
                                vm.refreshBattery()
                            },
                            onOpenAppSettings = { openAppSettings(context) },
                        )
                    }
                }
                VimaBottomBar(selected = tabIndex, onSelect = { tabIndex = it })
            }
        }
    }
}

@Composable
private fun VimaBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(VimaSurface.copy(alpha = 0.78f)),
    ) {
        HorizontalDivider(color = VimaBorder.copy(alpha = 0.6f))
        Row(modifier = Modifier.fillMaxWidth()) {
            NavItem(label = "Today", selected = selected == 0) { onSelect(0) }
            NavItem(label = "Needs action", selected = selected == 1) { onSelect(1) }
            NavItem(label = "Settings", selected = selected == 2) { onSelect(2) }
        }
    }
}
