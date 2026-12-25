package onl.sunny.openbeat

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import onl.sunny.openbeat.ui.App
import onl.sunny.openbeat.ui.OpenBeatTheme
import onl.sunny.openbeat.ui.PairingScreen

class MainActivity : ComponentActivity() {
    private val watches get() = (application as OpenBeatApp).watchManager
    private var permissionDenied by mutableStateOf(false)

    /** What the user asked for, resumed once permission and Bluetooth are sorted out. */
    private var afterReady: (() -> Unit)? = null

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionDenied = !hasPermissions()
        if (!permissionDenied) afterReady?.let(::whenReady)
    }

    private val askBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (watches.bluetoothOn) afterReady?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app is always dark, whatever the phone is set to.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        setContent {
            val state by watches.state.collectAsState()
            OpenBeatTheme {
                val app = application as OpenBeatApp
                App(state, app.stats, app.profile, app.faces, onSync = watches::sync, onSendFace = watches::sendFace, onFaceResultSeen = watches::clearFaceResult) { header, footer ->
                    PairingScreen(
                        state = state,
                        permissionDenied = permissionDenied,
                        onScan = { whenReady(watches::startScan) },
                        onStopScan = watches::stopScan,
                        onPair = { watch -> whenReady { watches.pair(watch) } },
                        onConnect = { whenReady(watches::connect) },
                        onForget = watches::forget,
                        onOpenSettings = ::openAppSettings,
                        header = header,
                        footer = footer,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        watches.setForeground(true)
        if (hasPermissions()) {
            permissionDenied = false
            if (watches.bluetoothOn) watches.connect()
        }
    }

    override fun onStop() {
        watches.setForeground(false)
        super.onStop()
    }

    @SuppressLint("MissingPermission") // Checked on the first line.
    private fun whenReady(action: () -> Unit) {
        afterReady = action
        when {
            !hasPermissions() -> askPermissions.launch(PERMISSIONS)
            !watches.bluetoothOn -> askBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> action()
        }
    }

    private fun hasPermissions() =
        PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun openAppSettings() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )

    private companion object {
        val PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }
}
