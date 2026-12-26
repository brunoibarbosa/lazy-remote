package dev.lazyremote.app.session

import android.content.Context
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.InputDevice
import android.view.OrientationEventListener
import dev.lazyremote.client.ConnectedDevice
import dev.lazyremote.client.Orientation
import dev.lazyremote.client.ScreenTurn

/** Tells [session] what happens to the phone: the keyboards and mice connected to it, and how the user holds it. */
class PhoneWatcher(private val context: Context, private val session: LiveSession) {
    private val handler = Handler(Looper.getMainLooper())
    private val inputs = context.getSystemService(InputManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var autoRotate = false
    private var held: Orientation? = null

    /** Nobody turns the phone while the app is out of sight, and its sensor uses the battery. */
    var isInSight = true
        set(value) {
            field = value
            followPhone()
        }

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = tellDevices()

        override fun onInputDeviceChanged(deviceId: Int) = tellDevices()

        override fun onInputDeviceRemoved(deviceId: Int) {
            session.deviceRemoved(deviceId)
            tellDevices()
        }
    }

    private val rotation = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = tellAutoRotate()
    }

    private val sensor = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            val now = ScreenTurn.heldAt(orientation, uprightIsPortrait())
            if (now == held) return
            held = now
            session.phoneHeld(now)
        }
    }

    fun start() {
        inputs.registerInputDeviceListener(devices, handler)
        val setting = Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION)
        context.contentResolver.registerContentObserver(setting, false, rotation)
        tellDevices()
        tellAutoRotate()
    }

    fun stop() {
        inputs.unregisterInputDeviceListener(devices)
        context.contentResolver.unregisterContentObserver(rotation)
        sensor.disable()
    }

    private fun tellDevices() = session.devicesChanged(
        InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice).mapNotNull {
            ConnectedDevice.of(it.descriptor, it.name, it.isExternal, it.sources, it.keyboardType)
        },
    )

    private fun tellAutoRotate() {
        val setting = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
        autoRotate = setting != 0
        session.autoRotateChanged(autoRotate)
        followPhone()
    }

    /** Without auto-rotate, the way the phone is held changes nothing. */
    private fun followPhone() {
        if (autoRotate && isInSight) sensor.enable() else sensor.disable()
    }

    /** The sensor counts the degrees from the way that is up for the screen, which on some tablets is lying down. */
    private fun uprightIsPortrait(): Boolean =
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.mode?.run { physicalWidth <= physicalHeight } ?: true
}
