package com.padoru.controller

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.padoru.controller.BluetoothGamepad.Status

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var gamepad: BluetoothGamepad
    private lateinit var pad: PadView
    private lateinit var statusText: TextView
    private var status: Status = Status.Starting

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        gamepad = (application as PadoruApp).gamepad
        pad = PadView(this, gamepad::send)
        val density = resources.displayMetrics.density
        statusText = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            maxLines = 3
            maxWidth = (200 * density).toInt()
            minHeight = (48 * density).toInt()
            setOnClickListener { onStatusTapped() }
        }
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        setContentView(
            FrameLayout(this).apply {
                addView(pad)
                addView(statusText, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            },
        )
        if (!hasPermission()) requestPermissions(BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
    }

    override fun onStart() {
        super.onStart()
        gamepad.onStatus = ::showStatus
        startGamepad()
    }

    override fun onStop() {
        pad.releaseAll()
        gamepad.stop()
        gamepad.onStatus = null
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else pad.releaseAll()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        startGamepad()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // Both the "turn on" and "make visible" prompts can switch Bluetooth on.
        startGamepad()
        if (requestCode == REQUEST_DISCOVERABLE && resultCode != RESULT_CANCELED) {
            AlertDialog.Builder(this)
                .setTitle(R.string.pair_new)
                .setMessage(R.string.pair_help)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun startGamepad() {
        if (hasPermission()) gamepad.start() else statusText.setText(R.string.status_permission)
    }

    private fun showStatus(new: Status) {
        status = new
        statusText.text = when (new) {
            Status.BluetoothOff -> getString(R.string.status_bluetooth_off)
            Status.Unsupported -> getString(R.string.status_unsupported)
            Status.Blocked -> getString(R.string.status_blocked)
            Status.Starting -> getString(R.string.status_starting)
            Status.Ready -> getString(R.string.status_ready)
            is Status.Connecting -> getString(R.string.status_connecting, nameOf(new.name))
            is Status.Connected -> getString(R.string.status_connected, nameOf(new.name))
        }
    }

    private fun nameOf(name: String?) = name ?: getString(R.string.unknown_device)

    private fun onStatusTapped() {
        when {
            !hasPermission() -> askForPermission()
            status == Status.BluetoothOff ->
                startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE)
            status == Status.Unsupported ->
                Toast.makeText(this, R.string.status_unsupported, Toast.LENGTH_LONG).show()
            status == Status.Blocked -> gamepad.start()
            else -> pickPc()
        }
    }

    private fun askForPermission() {
        // After two refusals Android stops showing the prompt, so send the user to settings instead.
        if (shouldShowRequestPermissionRationale(BLUETOOTH_PERMISSIONS.first())) {
            requestPermissions(BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
        } else {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
    }

    private fun pickPc() {
        val devices = gamepad.pairedDevices
        val names = devices.map { nameOf(it.name) } + getString(R.string.pair_new)
        AlertDialog.Builder(this)
            .setTitle(R.string.pick_pc)
            .setItems(names.toTypedArray()) { _, index ->
                if (index < devices.size) {
                    gamepad.connect(devices[index])
                } else {
                    val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)
                    startActivityForResult(intent, REQUEST_DISCOVERABLE)
                }
            }
            .show()
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        BLUETOOTH_PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @Suppress("DEPRECATION") // The replacement needs Android 11.
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.run {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    private companion object {
        const val REQUEST_PERMISSION = 1
        const val REQUEST_ENABLE = 2
        const val REQUEST_DISCOVERABLE = 3

        @SuppressLint("InlinedApi") // Only requested on Android 12+, where they exist.
        val BLUETOOTH_PERMISSIONS =
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    }
}
