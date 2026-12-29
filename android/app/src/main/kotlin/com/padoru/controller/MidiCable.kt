package com.padoru.controller

import android.content.Context
import android.hardware.usb.UsbDevice
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.util.Log
import com.padoru.core.MidiFraming
import java.io.IOException

/**
 * The cable while the phone's USB is in MIDI mode, which the user has to choose. Everything happens on [worker], except
 * that messages arrive on a thread of Android's.
 */
class MidiCable(
    context: Context,
    private val worker: Handler,
    private val onMessage: (ByteArray) -> Unit,
    private val onOpen: (write: (ByteArray) -> Unit) -> Unit,
    private val onGone: () -> Unit,
) {
    private val midi = context.getSystemService(MidiManager::class.java) // Null on phones without MIDI.
    private var isStarted = false
    private var device: MidiDevice? = null
    private var toPc: MidiInputPort? = null
    private var fromPc: MidiOutputPort? = null

    private val changed = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = open(info)

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (info == device?.info) close()
        }
    }

    @Suppress("DEPRECATION") // The replacements need Android 13.
    fun start() {
        if (isStarted || midi == null) return
        isStarted = true
        midi.registerDeviceCallback(changed, worker)
        midi.devices.forEach(::open)
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        midi?.unregisterDeviceCallback(changed)
        close()
    }

    private fun open(info: MidiDeviceInfo) {
        // Music keyboards plugged into the phone have a USB device, but the PC doesn't.
        @Suppress("DEPRECATION") val keyboard = info.properties.getParcelable<UsbDevice>(MidiDeviceInfo.PROPERTY_USB_DEVICE)
        if (info.type != MidiDeviceInfo.TYPE_USB || keyboard != null || info.inputPortCount == 0 || info.outputPortCount == 0) return
        midi?.openDevice(info, { opened -> if (opened != null) use(opened) }, worker)
    }

    private fun use(opened: MidiDevice) {
        val input = if (isStarted && device == null) opened.openInputPort(0) else null
        val output = if (input != null) opened.openOutputPort(0) else null
        if (input == null || output == null) { // Another app has it, or this one does already.
            closeAll(input, opened)
            return
        }
        Log.i(TAG, "midi opened")
        device = opened
        toPc = input
        fromPc = output
        val framing = MidiFraming()
        output.connect(object : MidiReceiver() {
            override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) =
                framing.read(data, offset, count, onMessage)
        })
        onOpen { message ->
            val wrapped = MidiFraming.wrap(message)
            input.send(wrapped, 0, wrapped.size)
        }
    }

    private fun close() {
        if (device == null) return
        closeAll(fromPc, toPc, device)
        device = null
        Log.i(TAG, "midi closed")
        onGone()
    }

    private fun closeAll(vararg parts: java.io.Closeable?) {
        for (part in parts) {
            try {
                part?.close()
            } catch (e: IOException) {
                Log.d(TAG, "closing midi failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "Padoru"
    }
}
