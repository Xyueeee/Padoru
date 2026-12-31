package com.padoru.controller

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.padoru.core.Hint
import com.padoru.core.MenuPath
import com.padoru.core.ModeSync
import com.padoru.core.Page
import com.padoru.core.Presets
import com.padoru.core.lights

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var gamepad: BluetoothGamepad
    private lateinit var wifi: WifiGamepad
    private lateinit var usb: UsbGamepad
    private lateinit var modes: ModeSync
    private lateinit var pad: PadView
    private lateinit var lightsView: LightsView
    private lateinit var words: TextView
    private lateinit var connections: Connections
    private val main = Handler(Looper.getMainLooper())
    private var wasDark = false

    private lateinit var topView: LinearLayout
    private lateinit var menu: MenuView
    private lateinit var connectionPage: ConnectionPage
    private lateinit var settingsPage: SettingsPage
    private lateinit var helpPage: HelpPage
    private var path = MenuPath()
    private lateinit var guideView: GuideView

    /** Null once the first start is over. */
    private var guide: StartGuide? = null
    private var hintUntilMs = 0L

    /** On from Android 13. Older versions call [onBackPressed]. */
    private var onBack: OnBackInvokedCallback? = null

    private var afterPermission: (() -> Unit)? = null
    private var wasRefused = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val look = Look.of(base)
        if (look == Look.SYSTEM) return
        applyOverrideConfiguration(Configuration().apply {
            fontScale = 0f // Not set, so it stays the user's.
            uiMode = if (look == Look.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
    }

    private fun isDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** When Android's theme changes, this only follows here, as starting over disconnects for a moment. */
    override fun onRestart() {
        super.onRestart()
        if (isDark() != wasDark) main.post(::recreate)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Also draws next to the camera, which would stay black before Android 15. The controls keep away from it by themselves.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        wasDark = isDark()
        val app = application as PadoruApp
        modes = app.modes
        gamepad = app.gamepad
        wifi = app.wifi
        usb = app.usb
        connections = Connections(this, app, ::isInFront).apply {
            onChange = ::showStatus
            onLetGo = { pad.releaseAll() }
            onAdopted = ::showAdopted
            onNext = { connectionPage.showNext(it) }
        }
        connectionPage = ConnectionPage(this, app, connections, screen)
        settingsPage = SettingsPage(this, ::open, ::recreate)
        helpPage = HelpPage(this, ::open, ::openGuide).apply { topic = savedInstanceState?.getString(TOPIC) }
        path = MenuPath(savedInstanceState?.getString(MENU).orEmpty())
        // Bluetooth that was set up connects by itself, and the guide would only get in its way.
        val saved = savedInstanceState?.getString(GUIDE)
        if (saved != null || app.isFirstStart && !gamepad.isRemembered) guide = StartGuide(this, app, connections, connectionPage, saved, onChange = ::showGuide)
        else app.isFirstStart = false
        pad = PadView(this, app.profiles.open(Presets.STANDARD.id)) {
            connections.send(it)
        }
        val density = resources.displayMetrics.density
        lightsView = LightsView(this).apply { setOnClickListener { open(Page.CONNECTION) } }
        words = TextView(this).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Always one line in the same place, as LB and RB are next to it on small phones. Longer ones move through it, unless
            // Android's switch for animations is off.
            if (ValueAnimator.areAnimatorsEnabled()) {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isHorizontalFadingEdgeEnabled = true
                isSelected = true // It only moves then.
            }
            // Larger text would cover the buttons below on small phones.
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14 * resources.configuration.fontScale.coerceAtMost(1.3f))
            setTextColor(getColor(R.color.text))
            minHeight = (48 * density).toInt()
            visibility = View.GONE
            setOnClickListener { onWordsTapped() }
        }
        lightsView.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ -> if (words.width != right - left) words.post { words.setWidth(right - left) } }
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        topView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(lightsView, LinearLayout.LayoutParams(wrap, wrap))
            addView(words, LinearLayout.LayoutParams(wrap, wrap))
            // In the middle of what the camera leaves free, as the controller is.
            setOnApplyWindowInsetsListener { view, insets ->
                val cutout = insets.displayCutout
                view.translationX = ((cutout?.safeInsetLeft ?: 0) - (cutout?.safeInsetRight ?: 0)) / 2f
                insets
            }
        }
        menu = MenuView(this, ::open, ::back, ::closeMenu) {
            helpPage.search = it
            showMenu()
        }
        guideView = GuideView(this, ::back) { guide?.skip() }
        setContentView(
            FrameLayout(this).apply {
                addView(pad)
                addView(topView, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                addView(guideView)
                addView(menu)
            },
        )
        showMenu()
        if (guide == null && modes.mode.isBluetooth && !connections.hasPermission()) requestPermissions(Connections.BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
    }

    override fun onStart() {
        super.onStart()
        connections.start()
        showGuide()
    }

    override fun onResume() {
        super.onResume()
        connections.mayLeave(false)
    }

    override fun onPause() {
        connections.mayLeave(true)
        super.onPause()
    }

    override fun onStop() {
        main.removeCallbacks(menuRunnable)
        main.removeCallbacks(guideRunnable)
        connections.stop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(MENU, path.toString()) // It stays open when the theme changes.
        outState.putString(TOPIC, helpPage.topic)
        guide?.let { outState.putString(GUIDE, it.toString()) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else pad.releaseAll()
        connections.focusChanged(hasFocus)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val then = afterPermission
        afterPermission = null
        connections.permissionChanged()
        if (then == null) return
        if (connections.hasPermission()) then()
        else if (!wasRefused && !shouldShowRequestPermissionRationale(Connections.BLUETOOTH_PERMISSIONS.first())) open(Page.HELP_PERMISSION)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // Both the "turn on" and "make visible" prompts can switch Bluetooth on.
        connections.startBluetooth()
        // The guide already shows what to do next, and still has the button after a no.
        if (requestCode == REQUEST_DISCOVERABLE && guide == null) connectionPage.answeredVisible(resultCode)
        showMenu()
    }

    /** Whether the user is in this app, including its own menus. */
    private fun isInFront() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() }
        else hasWindowFocus()

    private fun showAdopted() =
        Toast.makeText(this, getString(R.string.mode_adopted, connectionPage.nameOf(modes.mode)), Toast.LENGTH_LONG).show()

    private fun showStatus() {
        val shown = lights(connections.summary())
        lightsView.show(shown, connections.player)
        showMenu()
        val text = connections.words(isInMenu = false)?.let(connectionPage::textOf) ?: when {
            SystemClock.uptimeMillis() < hintUntilMs -> getString(R.string.hint_menu)
            Hint.NO_PC in connections.hints() -> getString(R.string.hint_no_pc)
            connections.hints().isNotEmpty() -> getString(R.string.hint_why)
            else -> ""
        }
        // This is called all the time, and setting it again would draw the whole screen again.
        if (words.text.toString() == text) return
        words.text = text
        words.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Does what they say. */
    private fun onWordsTapped() {
        val words = connections.words(isInMenu = false)
        if (words == null && Hint.NO_PC in connections.hints()) connectionPage.choosePc() else connectionPage.solve(words)
    }

    private fun open(page: Page) {
        hintUntilMs = 0 // They found it.
        path.open(page)
        showMenu()
    }

    private fun closeMenu() {
        path.close()
        showMenu()
    }

    private fun back() {
        if (!path.back()) guide?.back()
        showMenu()
    }

    private val guideRunnable = Runnable { showGuide() }

    /** Shows how the first start goes on. Repeats itself until it's over. */
    private fun showGuide() {
        main.removeCallbacks(guideRunnable)
        val now = guide?.show()
        if (now != null) {
            guideView.show(now)
            main.postDelayed(guideRunnable, GUIDE_MS)
        } else guide?.let {
            guide = null
            (application as PadoruApp).isFirstStart = false
            if (!it.isAgain) hintUntilMs = SystemClock.uptimeMillis() + HINT_MS
            else if (it.wasLeft) path.open(Page.HELP)
            else Toast.makeText(this, getString(R.string.guide_done), Toast.LENGTH_LONG).show()
            showStatus()
        }
        showMenu()
    }

    /** Again, from Help. */
    private fun openGuide() {
        path.close()
        guide = StartGuide(this, application as PadoruApp, connections, connectionPage, null, modes.mode, ::showGuide)
        showGuide()
    }

    private val menuRunnable = Runnable { showMenu() }

    /** Shows what the menu is about now. Repeats itself while it's open, as PCs come and go. */
    private fun showMenu() {
        main.removeCallbacks(menuRunnable)
        path.update(modes.mode, connections.isWired(), connections.hasPermission())
        val page = path.page
        val isOpen = page != null
        if (isOpen && menu.visibility != View.VISIBLE) pad.releaseAll()
        // Not only covered, or a screen reader would still find them.
        for (view in listOf(pad, topView)) view.visibility = if (isOpen || guide != null) View.INVISIBLE else View.VISIBLE
        guideView.visibility = if (isOpen || guide == null) View.GONE else View.VISIBLE
        takeBack(isOpen || guide?.canGoBack == true)
        if (page == null) {
            menu.hide()
            return
        }
        menu.showLights(lights(connections.summary()), connections.player)
        val section = path.section ?: page
        val name = if (page == Page.ANSWER) helpPage.question else connectionPage.titleOf(page)
        menu.show(page, section, connectionPage.titleOf(section), name, rowsOf(page))
        main.postDelayed(menuRunnable, MENU_MS)
    }

    private fun rowsOf(page: Page) = when (page) {
        Page.SETTINGS -> settingsPage.rows()
        Page.THEME -> settingsPage.themes()
        Page.HELP -> helpPage.rows()
        Page.ANSWER -> helpPage.answer()
        else -> connectionPage.rows(page)
    }

    private fun takeBack(isWanted: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || isWanted == (onBack != null)) return
        val callback = onBack ?: OnBackInvokedCallback(::back)
        onBack = if (isWanted) callback else null
        if (isWanted) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
    }

    @Deprecated("Only until Android 15")
    @Suppress("DEPRECATION")
    @SuppressLint("GestureBackNavigation") // See [takeBack].
    override fun onBackPressed() {
        if (path.page == null && guide?.canGoBack != true) super.onBackPressed() else back()
    }

    private val screen = object : ConnectionPage.Screen {
        override fun open(page: Page) = this@MainActivity.open(page)

        override fun back() = this@MainActivity.back()

        override fun askForPermission(then: () -> Unit) {
            afterPermission = then
            wasRefused = shouldShowRequestPermissionRationale(Connections.BLUETOOTH_PERMISSIONS.first())
            requestPermissions(Connections.BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
        }

        override fun turnOnBluetooth() = askAndroid(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE)

        override fun askToBeVisible(question: Intent) = askAndroid(question, REQUEST_DISCOVERABLE)

        override fun openSettings(page: Intent, otherwise: String) {
            // Not every phone has every page, and some keep apps out of theirs.
            for (intent in listOf(page, Intent(otherwise), Intent(Settings.ACTION_SETTINGS))) {
                try {
                    return startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    Log.w(TAG, "no such settings page", e)
                } catch (e: SecurityException) {
                    Log.w(TAG, "can't open that settings page", e)
                }
            }
        }
    }

    private fun askAndroid(question: Intent, code: Int) {
        try {
            startActivityForResult(question, code)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "no Bluetooth here", e) // The status says so too.
        }
    }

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
        const val TAG = "Padoru"
        const val MENU = "menu"
        const val MENU_MS = 500L
        const val GUIDE = "guide"
        const val TOPIC = "topic"
        const val GUIDE_MS = 250L

        /** Long enough to read it twice. */
        const val HINT_MS = 10_000L
        const val REQUEST_PERMISSION = 1
        const val REQUEST_ENABLE = 2
        const val REQUEST_DISCOVERABLE = 3
    }
}
