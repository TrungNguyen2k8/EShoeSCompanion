package com.eshoes.companion

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.eshoes.companion.ui.screens.EShoeSDashboardScreen
import com.eshoes.companion.ui.theme.EShoeSTheme
import com.eshoes.companion.viewmodel.EShoeSViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: EShoeSViewModel by viewModels()

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val locationGranted = isLocationGranted(permissions)
        val bleGranted = isBluetoothGranted(locationGranted, permissions)
        viewModel.onLocationPermissionResult(locationGranted)
        viewModel.onBluetoothPermissionResult(bleGranted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        requestRequiredPermissionsIfNeeded()

        setContent {
            EShoeSTheme {
                EShoeSDashboardScreen(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }

    private fun requestRequiredPermissionsIfNeeded() {
        val locationGranted = isLocationGranted()

        val missingPermissions = buildList {
            if (!locationGranted) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                    add(Manifest.permission.BLUETOOTH_SCAN)
                }
                if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }
        }

        if (missingPermissions.isEmpty()) {
            viewModel.onLocationPermissionResult(true)
            viewModel.onBluetoothPermissionResult(true)
        } else {
            permissionsLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun isLocationGranted(result: Map<String, Boolean> = emptyMap()): Boolean =
        result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun isBluetoothGranted(
        locationGranted: Boolean,
        result: Map<String, Boolean> = emptyMap()
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scanGranted = result[Manifest.permission.BLUETOOTH_SCAN] == true ||
                hasPermission(Manifest.permission.BLUETOOTH_SCAN)
            val connectGranted = result[Manifest.permission.BLUETOOTH_CONNECT] == true ||
                hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
            scanGranted && connectGranted
        } else {
            locationGranted
        }
    }
}
