package com.padoru.controller

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.padoru.core.Area
import com.padoru.core.Font
import com.padoru.core.Hint
import com.padoru.core.Macro
import com.padoru.core.MenuPath
import com.padoru.core.ModeSync
import com.padoru.core.Page
import com.padoru.core.Profile
import com.padoru.core.Profiles
import com.padoru.core.lights

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var gamepad: BluetoothGamepad
    private lateinit var wifi: WifiGamepad
    private lateinit var usb: UsbGamepad
    private lateinit var modes: ModeSync
    private lateinit var pad: PadView

    /** The macro whose name is shown. Short ones stay for a moment, or nobody could read them. */
    private var running: Macro? = null
    private var runningSinceMs = 0L
    private val macroOver = Runnable {
        running = null
        showStatus()
    }
    private lateinit var connections: Connections
    private val main = Handler(Looper.getMainLooper())
    private var wasDark = false

    private lateinit var status: StatusView
    private lateinit var menu: MenuView
    private lateinit var connectionPage: ConnectionPage
    private lateinit var settingsPage: SettingsPage
    private val settings by lazy { AppSettings(this) }
    private lateinit var helpPage: HelpPage
    private lateinit var layoutPage: LayoutPage
    private val files = LayoutFiles(this)
    private lateinit var profiles: Profiles
    private lateinit var editor: EditorView
    private lateinit var macrosPage: MacrosPage
    private lateinit var macroView: MacroView
    private var path = MenuPath()
    private lateinit var guideView: GuideView

    /** Null once the first start is over. */
    private var guide: StartGuide? = null
    private var hintUntilMs = 0L

    /** Whether only the controller is there. Then Back mustn't work too easily. */
    private var isPlaying = true

    /** On from Android 13. Older versions call [onBackPressed]. */
    private var onBack: OnBackInvokedCallback? = null

    private var afterPermission: (() -> Unit)? = null
    private var wasRefused = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val theme = Theme.of(base)
        if (theme == Theme.SYSTEM) return
        applyOverrideConfiguration(Configuration().apply {
            fontScale = 0f // Not set, so it stays the user's.
            uiMode = if (theme == Theme.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
    }

    private fun isDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        followTheme()
    }

    private val themeRunnable = Runnable { followTheme() }

    /** Android became dark or light. Only what's seen is made again, as starting over would disconnect for a moment. */
    private fun followTheme() {
        main.removeCallbacks(themeRunnable)
        if (isDark() == wasDark) return
        // Or what the player holds would be let go of.
        if (isPlaying && !pad.isIdle) {
            main.postDelayed(themeRunnable, THEME_MS)
            return
        }
        wasDark = isDark()
        window.setBackgroundDrawable(ColorDrawable(getColor(R.color.background)))
        pad.releaseAll()
        macroView.letGo()
        val (oldEditor, oldMacro) = editor to macroView
        build()
        editor.take(oldEditor)
        macroView.take(oldMacro)
        showGuide()
        showStatus()
        hideSystemBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySettings()
        // Also draws next to the camera, which would stay black before Android 15. The controls keep away from it by themselves.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Android 11 to 14 would still move everything away from it. Before that, hideSystemBars says the same.
        drawEverywhere()

        wasDark = isDark()
        val app = application as PadoruApp
        modes = app.modes
        gamepad = app.gamepad
        wifi = app.wifi
        usb = app.usb
        connections = Connections(this, app, ::isInFront).apply {
            onChange = ::showStatus
            onLetGo = { pad.releaseAll() }
            onLost = { pad.stopMacros() }
            onAdopted = ::showAdopted
            onNext = { connectionPage.showNext(it) }
            onRumble = { large, small -> if (isPlaying && hasWindowFocus()) app.vibrate.hear(large, small) }
        }
        connectionPage = ConnectionPage(this, app, connections, screen)
        settingsPage = SettingsPage(this, settingsHost)
        helpPage = HelpPage(this, ::open, ::openGuide).apply { topic = savedInstanceState?.getString(TOPIC) }
        path = MenuPath(savedInstanceState?.getString(MENU).orEmpty())
        // Bluetooth that was set up connects by itself, and the guide would only get in its way.
        val saved = savedInstanceState?.getString(GUIDE)
        if (saved != null || app.isFirstStart && !gamepad.isRemembered) guide = StartGuide(this, app, connections, connectionPage, saved, onChange = ::showGuide)
        else app.isFirstStart = false
        profiles = app.profiles
        layoutPage = LayoutPage(this, profiles, app.macros, app.backups, layoutScreen)
        layoutPage.shown = savedInstanceState?.getString(LAYOUT).orEmpty()
        macrosPage = MacrosPage(this, app.macros, ::openMacro)
        build()
        savedInstanceState?.getString(EDITING)?.let(::edit)
        savedInstanceState?.getString(MACRO)?.let(::openMacro)
        showMenu()
        if (guide == null && modes.mode.isBluetooth && !connections.hasPermission()) requestPermissions(Connections.BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
    }

    /** Everything that's seen, in the colours of now. */
    private fun build() {
        val app = application as PadoruApp
        editor = EditorView(this, editorScreen)
        macroView = MacroView(this, app.macros, macroScreen)
        pad = PadView(this, profiles.current, connections::send).apply {
            onMacro = ::showMacro
            onFelt = app.vibrate::press
            macros = app.macros.byId
        }
        app.vibrate.rumble = profiles.current.rumble
        val density = resources.displayMetrics.density
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        status = StatusView(this).apply {
            lights.setOnClickListener { open(Page.CONNECTION) }
            words.setOnClickListener { onWordsTapped() }
            // Also where the words would be, as a dot is too small for a finger. Screen readers only need the lights.
            setOnClickListener { open(Page.CONNECTION) }
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeLights() }
            setOnApplyWindowInsetsListener { _, insets ->
                placeLights()
                hideBarsSoon(insets)
                insets
            }
        }
        menu = MenuView(this, ::open, ::back, ::closeMenu) {
            helpPage.search = it
            showMenu()
        }.apply {
            nameBefore = { layoutPage.name }
            onName = { layoutPage.typed = it }
            onNameDone = { layoutPage.rename() }
        }
        guideView = GuideView(this, ::back) { guide?.skip() }
        setContentView(
            FrameLayout(this).apply {
                addView(pad)
                addView(status, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.LEFT))
                addView(editor)
                addView(macroView)
                addView(guideView)
                addView(menu)
            },
        )
    }

    override fun onStart() {
        super.onStart()
        (application as PadoruApp).backups.onChange = ::showMenu
        connections.start()
        followTheme()
        showGuide()
    }

    override fun onResume() {
        super.onResume()
        connections.mayLeave(false)
        // It may only just have been allowed.
        Quiet.set(this, settings.isQuiet)
        if (path.page == Page.SETTINGS) showMenu()
    }

    private val settingsHost = object : SettingsPage.Host {
        override fun open(page: Page) = this@MainActivity.open(page)
        override fun showTheme() = recreate()
        override fun openQuietSettings() = screen.openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), Settings.ACTION_SETTINGS)
        override fun applySettings() {
            this@MainActivity.applySettings()
            Quiet.set(this@MainActivity, settings.isQuiet)
            showMenu()
        }
    }

    private fun applySettings() {
        if (settings.staysOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = when (settings.side) {
            null -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Surface.ROTATION_180, Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    override fun onPause() {
        connections.mayLeave(true)
        super.onPause()
    }

    override fun onStop() {
        main.removeCallbacks(menuRunnable)
        main.removeCallbacks(guideRunnable)
        main.removeCallbacks(barsRunnable)
        main.removeCallbacks(themeRunnable)
        connections.stop()
        (application as PadoruApp).backups.onChange = null
        stopRumble()
        Quiet.set(this, false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(MENU, path.toString()) // It stays open when the theme changes.
        outState.putString(TOPIC, helpPage.topic)
        guide?.let { outState.putString(GUIDE, it.toString()) }
        outState.putString(EDITING, editor.profile?.id)
        outState.putString(MACRO, macroView.macro?.id)
        outState.putString(LAYOUT, layoutPage.shown)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else {
            pad.releaseAll()
            macroView.letGo()
            stopRumble()
        }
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
        if (requestCode == REQUEST_PICTURE || requestCode == REQUEST_FONT) return onPicture(data?.data)
        if (requestCode == REQUEST_IMPORT || requestCode == REQUEST_EXPORT) return onFileChosen(requestCode, data?.data ?: return)
        // Both the "turn on" and "make visible" prompts can switch Bluetooth on.
        connections.startBluetooth()
        // The guide already shows what to do next, and still has the button after a no.
        if (requestCode == REQUEST_DISCOVERABLE && guide == null) connectionPage.answeredVisible(resultCode)
        showMenu()
    }

    /** What to do with the picture or the font that the user is choosing. Gone if Android closed the app meanwhile, and then they choose again. */
    private var forPicture: ((Uri) -> Unit)? = null

    private fun onPicture(chosen: Uri?) {
        val then = forPicture
        forPicture = null
        if (chosen != null) then?.invoke(chosen)
    }

    private fun onFileChosen(requestCode: Int, file: Uri) {
        if (requestCode == REQUEST_IMPORT) files.read(file, layoutPage.opening())
        else layoutPage.export()?.let { files.write(it, file, layoutPage::onExported) }
    }

    /** Whether the user is in this app, including its own menus. */
    private fun isInFront() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() }
        else hasWindowFocus()

    private fun showAdopted() =
        Toast.makeText(this, getString(R.string.mode_adopted, connectionPage.nameOf(modes.mode)), Toast.LENGTH_LONG).show()

    private fun showMacro(macro: Macro?) {
        main.removeCallbacks(macroOver)
        val now = SystemClock.uptimeMillis()
        if (macro == null) {
            main.postDelayed(macroOver, (runningSinceMs + MACRO_MS - now).coerceAtLeast(0))
            return
        }
        running = macro
        runningSinceMs = now
        showStatus()
    }

    private fun showStatus() {
        val shown = lights(connections.summary())
        status.lights.show(shown, connections.player)
        editor.showLights(shown, connections.player)
        showMenu()
        val text = connections.words(isInMenu = false)?.let(connectionPage::textOf) ?: when {
            SystemClock.uptimeMillis() < hintUntilMs -> getString(R.string.hint_menu)
            Hint.NO_PC in connections.hints() -> getString(R.string.hint_no_pc)
            connections.hints().isNotEmpty() -> getString(R.string.hint_why)
            else -> running?.let { getString(R.string.macro_active, it.name) }.orEmpty()
        }
        status.say(text)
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
        hideSystemBars() // The swipe can bring them up, and they'd cover what's at the top.
        if (path.back()) return showMenu()
        if (editor.isOpen) return editor.back()
        if (macroView.isOpen) return macroView.back()
        guide?.back()
        showMenu()
    }

    private fun edit(id: String) {
        val saved = profiles.find(id)
        val draft = profiles.draftOf(id)
        pad.releaseAll()
        editor.open(saved ?: draft ?: return, if (saved == null) null else draft, isNew = saved == null)
        closeMenu()
    }

    /** Null for a new one. */
    private fun openMacro(id: String?) {
        pad.releaseAll()
        macroView.open(id)
        closeMenu()
    }

    private val macroScreen = object : MacroView.Screen {
        override val profile get() = profiles.current

        override fun changed() {
            pad.macros = (application as PadoruApp).macros.byId
        }

        override fun leave() = open(Page.MACROS)
    }

    /** Whether a layout or a macro is being changed. */
    private val isEditing get() = editor.isOpen || macroView.isOpen

    private val editorScreen = object : EditorView.Screen {
        override fun changed(profile: Profile) = profiles.keep(profile)

        override fun save(profile: Profile, name: String) {
            profiles.save(profile, name)
            close()
        }

        override fun leave(profile: Profile) {
            profiles.drop(profile.id)
            close()
        }

        override fun choosePicture(isLarge: Boolean, onStart: () -> Unit, onDone: (String?) -> Unit): Boolean {
            forPicture = { chosen ->
                onStart()
                (application as PadoruApp).pictures.choose(chosen, isLarge) {
                    if (isDestroyed) return@choose
                    onDone(it)
                    if (editor.isOpen) editor.refresh() // It may be another one by now, if the app became dark or light meanwhile.
                }
            }
            return files.askPicture(REQUEST_PICTURE)
        }

        override fun chooseFont(onStart: () -> Unit, onDone: (Font?, Int) -> Unit): Boolean {
            forPicture = { chosen ->
                onStart()
                (application as PadoruApp).fonts.choose(chosen) { font, problem ->
                    if (isDestroyed) return@choose
                    onDone(font, problem)
                    if (editor.isOpen) editor.refresh()
                }
            }
            return files.askWhich(REQUEST_FONT)
        }

        private fun close() {
            editor.close()
            pad.profile = profiles.current
            placeLights()
            open(Page.LAYOUT)
        }
    }

    /** Also takes back what the editor let the user try. The PC says it again if the game goes on. */
    private fun stopRumble() = (application as PadoruApp).vibrate.run {
        stop()
        rumble = profiles.current.rumble
    }

    /** Where the user put them, or in the middle of what the camera leaves free, as the controller is. */
    private fun placeLights() {
        if (pad.width == 0 || pad.height == 0) return
        val cutout = pad.rootWindowInsets?.displayCutout
        val left = (cutout?.safeInsetLeft ?: 0).toFloat()
        val right = (cutout?.safeInsetRight ?: 0).toFloat()
        status.place(profiles.current, Area(pad.width - left - right, pad.height.toFloat(), left, right))
    }

    private val barsRunnable = Runnable { hideSystemBars() }

    /** Outside of the game, Android leaves its bars on once they're there. */
    private fun hideBarsSoon(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT < 30 || isPlaying || !insets.isVisible(WindowInsets.Type.statusBars())) return
        main.removeCallbacks(barsRunnable)
        main.postDelayed(barsRunnable, BARS_MS)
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
        for (view in listOf(pad, status)) view.visibility = if (isOpen || guide != null || isEditing) View.INVISIBLE else View.VISIBLE
        editor.visibility = if (isOpen || guide != null || !editor.isOpen) View.GONE else View.VISIBLE
        macroView.visibility = if (isOpen || guide != null || !macroView.isOpen) View.GONE else View.VISIBLE
        guideView.visibility = if (isOpen || guide == null) View.GONE else View.VISIBLE
        val isAlone = !isOpen && guide == null && !isEditing
        if (isAlone != isPlaying) {
            isPlaying = isAlone
            stopRumble()
            hideSystemBars()
        }
        takeBack(isOpen || isEditing || guide?.canGoBack == true)
        if (page == null) {
            menu.hide()
            return
        }
        menu.showLights(lights(connections.summary()), connections.player)
        val section = path.section ?: page
        val name = if (page == Page.ANSWER) helpPage.question else if (page == Page.PROFILE) layoutPage.name else connectionPage.titleOf(page)
        menu.show(page, section, connectionPage.titleOf(section), name, rowsOf(page))
        main.postDelayed(menuRunnable, MENU_MS)
    }

    private fun rowsOf(page: Page) = when (page) {
        Page.LAYOUT, Page.PROFILE, Page.NEW, Page.IMPORT, Page.RENAME, Page.DELETE, Page.BACKUP, Page.BACKUPS -> layoutPage.rows(page)
        Page.MACROS -> macrosPage.rows()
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
        if (path.page == null && !isEditing && guide?.canGoBack != true) super.onBackPressed() else back()
    }

    private val layoutScreen = object : LayoutPage.Screen {
        override fun open(page: Page) = this@MainActivity.open(page)

        override fun back() = this@MainActivity.back()

        override fun edit(id: String) = this@MainActivity.edit(id)

        override fun create(profile: Profile) {
            profiles.keep(profile) // Or it would be gone if Android closes the app.
            pad.releaseAll()
            editor.open(profile, isNew = true, isFirst = true)
            closeMenu()
        }

        override fun changed() {
            pad.profile = profiles.current
            pad.macros = (application as PadoruApp).macros.byId // An imported one can bring some.
            placeLights()
            showMenu()
        }

        override fun refresh() = showMenu()

        override fun isOpen(page: Page) = path.page == page

        override fun chooseFile() = files.askWhich(REQUEST_IMPORT)

        override fun chooseWhere(name: String) = files.askWhere(name, REQUEST_EXPORT)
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

    @Suppress("DEPRECATION") // From Android 15, it's always so.
    private fun drawEverywhere() {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    }

    @Suppress("DEPRECATION") // The replacement needs Android 11.
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.run {
                // While playing, the first swipe only shows the bars. Everywhere else, it goes back.
                systemBarsBehavior = if (isPlaying) WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE else WindowInsetsController.BEHAVIOR_DEFAULT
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
        const val MACRO_MS = 1000L
        const val GUIDE = "guide"
        const val TOPIC = "topic"
        const val EDITING = "editing"
        const val MACRO = "macro"
        const val LAYOUT = "layout"
        const val GUIDE_MS = 250L
        const val THEME_MS = 250L

        /** As long as Android shows them itself while playing. */
        const val BARS_MS = 3000L

        /** Long enough to read it twice. */
        const val HINT_MS = 10_000L
        const val REQUEST_PERMISSION = 1
        const val REQUEST_ENABLE = 2
        const val REQUEST_DISCOVERABLE = 3
        const val REQUEST_IMPORT = 4
        const val REQUEST_EXPORT = 5
        const val REQUEST_PICTURE = 6
        const val REQUEST_FONT = 7
    }
}
