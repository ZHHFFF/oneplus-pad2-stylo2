package io.github.ardyln.stylo2

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.UUID

/**
 * Keeps an auto-reconnecting GATT connection to the bonded Stylo 2. On every connection it
 * sends the writing feedback setting (the pen forgets it when disconnected) and subscribes
 * to the thumb button.
 */
// targetSdk 28: the legacy BLUETOOTH/BLUETOOTH_ADMIN permissions apply, not BLUETOOTH_CONNECT,
// and the pre-33 GATT API is the one that matches it.
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class PenService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val ops = ArrayDeque<() -> Unit>()
    private var busy = false
    private lateinit var settings: Settings
    private var gatt: BluetoothGatt? = null
    private var com: BluetoothGattCharacteristic? = null
    private var ready = false
    private var battery = -1
    private var onCharger = false
    /** The charger state as last reported in this connection; null until the pen reports it. */
    private var chargerState: Boolean? = null
    private var readyAt = 0L
    private var tapCount = 0
    private var surfaceDownAt = 0L
    private var lastFeedbackBuzz = 0L
    /** What the pen was last told about presentation mode; null after a reconnect. */
    private var sentPresentation: Boolean? = null
    private var sentPresentationMode = -1
    private val runner by lazy {
        ShortcutRunner(
            this, settings,
            buzz = { write(PenProtocol.buzz()) },
            key = { bridge.key(it) },
            click = { button, holdMs -> bridge.click(button, holdMs) },
            scroll = { bridge.scroll(it) },
        )
    }
    private lateinit var bridge: StylusBridge
    private lateinit var foreground: ForegroundApp
    private var saberTool: Int? = null
    private var lastFeedback: ByteArray? = null

    private fun bridgeReady() = this::bridge.isInitialized && bridge.ready

    /** The app the pen is working in: the focused window, or the last resumed app as a fallback. */
    private val activeApp get() = if (FocusService.running) FocusService.focused else foreground.current

    private val foregroundPoll = object : Runnable {
        override fun run() {
            // Fallback when the accessibility service is off (misses focus changes between windows)
            if (!FocusService.running && getSystemService(PowerManager::class.java).isInteractive &&
                foreground.update()
            ) {
                onForegroundChanged()
            }
            handler.postDelayed(this, FOREGROUND_POLL_MS)
        }
    }

    private val opTimeout = Runnable {
        Log.w(TAG, "GATT operation timed out")
        fail()
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null) {
            // All settings replaced at once (a preset was applied): send everything to the pen again
            lastFeedback = null
            sendFeedbackSetting()
            sendPresentation(force = true)
            SettingTile.requestUpdate(this)
            return@OnSharedPreferenceChangeListener
        }
        if (key == Settings.KEY_PRESENTATION || key == Settings.KEY_PRESENTATION_MODE ||
            key == Settings.KEY_FEEDBACK || key == Settings.KEY_TEXTURE
        ) SettingTile.requestUpdate(this)
        if ((key == Settings.KEY_SABER_ERASER || key == Settings.KEY_STYLUS_BUTTON_APPS) &&
            bridge.pressed && activeApp !in settings.stylusButtonApps
        ) bridge.setPressed(false)
        if (key in Settings.FEEDBACK_KEYS || key?.startsWith("saber_") == true || key?.startsWith("stylus_") == true) {
            sendFeedbackSetting()
        }
        if (key == Settings.KEY_PRESENTATION || key == Settings.KEY_PRESENTATION_MODE) sendPresentation()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED ->
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                        BluetoothAdapter.STATE_OFF -> {
                            disconnect()
                            setStatus(getString(R.string.status_bluetooth_off))
                        }
                        BluetoothAdapter.STATE_ON -> connect()
                    }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    if (gatt?.device?.bondState != BluetoothDevice.BOND_BONDED) disconnect()
                    connect()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        instance = this
        FocusService.ensureEnabled(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_status), NotificationManager.IMPORTANCE_MIN)
        )
        startForeground(NOTIFICATION_ID, notification(getString(R.string.status_waiting)))
        registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })
        settings.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        foreground = ForegroundApp(this)
        bridge = StylusBridge(
            this,
            onSaberTool = { tool -> handler.post { onSaberTool(tool) } },
            onPenKey = { key, value -> handler.post { if (instance === this) onPenKey(key, value) } },
        )
        bridge.start()
        bridge.setGrab(false)
        FocusService.listener = { handler.post { onForegroundChanged() } }
        handler.post(foregroundPoll)
        connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_BUZZ) write(PenProtocol.buzz(), test = true)
        return START_STICKY
    }

    override fun onDestroy() {
        settings.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        unregisterReceiver(receiver)
        handler.removeCallbacks(foregroundPoll)
        FocusService.listener = null
        disconnect()
        bridge.stop()
        status = null
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // --- connection ---

    private fun connect() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) {
            setStatus(getString(R.string.status_bluetooth_off))
            return
        }
        if (gatt != null) return
        val pen = adapter.bondedDevices.singleOrNull { PenPolicy.supported(it.name) }
        if (pen == null) {
            setStatus(getString(R.string.status_not_paired))
            return
        }
        Log.i(TAG, "connecting to the pen (autoConnect)")
        setStatus(getString(R.string.status_waiting))
        oppo = pen.name == PenPolicy.OPPO
        gatt = pen.connectGatt(this, true, callback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun resetConnectionState() {
        handler.removeCallbacks(hidTimeout)
        hid.clear()
        handler.removeCallbacks(reconnect)
        handler.removeCallbacks(discoveryTimeout)
        handler.removeCallbacks(singleTap)
        handler.removeCallbacks(fireGesture)
        tapCount = 0
        surfaceDownAt = 0
        touchDownSince = 0
        bridge.setGrab(false)
        if (bridge.pressed) bridge.setPressed(false)
        discovering = false
        eligible = false
        pending = null
        subscribed = emptyList()
        ready = false
        buzzObservation.clear()
        sentPresentation = null
        lastFeedback = null
        com = null
        battery = -1
        onCharger = false
        chargerState = null
        ops.clear()
        busy = false
        handler.removeCallbacks(opTimeout)
    }

    private fun disconnect() {
        resetConnectionState()
        gatt?.close()
        gatt = null
    }

    private var discovering = false
    private var eligible = false
    private var oppo = false
    private var pending: Any? = null
    private var subscribed = emptyList<BluetoothGattCharacteristic>()
    private val discoveryTimeout = Runnable { fail() }

    private val buzzObservation = BuzzObservation()

    private fun fail(reason: String? = null) {
        val failedStage = reason ?: when {
            pending is BluetoothGattDescriptor -> {
                val index = subscribed.indexOfFirst { it === (pending as BluetoothGattDescriptor).characteristic }
                if (index >= 0) "通知订阅失败 ${index + 1}/4" else "通知订阅失败"
            }
            pending != null && !ready -> "电量读取失败"
            ready -> "连接或指令请求失败"
            else -> "连接或 GATT 布局校验失败"
        }
        disconnect()
        setStatus(if (oppo) "OPPO · 已停止 · $failedStage · 重新连接后再试"
            else getString(R.string.status_unsupported))
    }

    private fun current(g: BluetoothGatt): Boolean =
        g === gatt && g.device.bondState == BluetoothDevice.BOND_BONDED &&
            if (oppo) g.device.name == PenPolicy.OPPO &&
                (com == null || hid.valid(g, SystemClock.elapsedRealtime()))
            else g.device.name?.startsWith(PenProtocol.NAME_PREFIX) == true

    private fun complete(g: BluetoothGatt, target: Any, st: Int) {
        if (g !== gatt || !busy || target !== pending) return
        if (!current(g) || st != BluetoothGatt.GATT_SUCCESS) return fail()
        pending = null
        done()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, state: Int) {
            handler.post {
                if (g !== gatt) return@post
                if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    disconnect()
                    setStatus(getString(R.string.status_waiting))
                    // Fresh GATT identity prevents stale callbacks crossing sessions.
                    handler.postDelayed(reconnect, 5000)
                } else if (!current(g) || st != BluetoothGatt.GATT_SUCCESS) fail()
                else if (state == BluetoothProfile.STATE_CONNECTED && !discovering && !eligible && !hid.active() && com == null) {
                    discovering = true
                    setStatus(getString(R.string.status_connecting))
                    handler.postDelayed(discoveryTimeout, 15000)
                    if (!g.discoverServices()) fail()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
            handler.post {
                if (g !== gatt || !discovering) return@post
                discovering = false
                handler.removeCallbacks(discoveryTimeout)
                if (st != BluetoothGatt.GATT_SUCCESS || !current(g)) return@post fail()
                val attrs = g.services.flatMap { s ->
                    s.characteristics.map { c ->
                        if (oppo) {
                            val info = "service=${s.uuid} characteristic=${c.uuid} properties=${c.properties}"
                            Log.i(TAG, info)
                            EventLog.add(EventLog.Source.PEN, info, info)
                        }
                        PenPolicy.Attribute(s.uuid, c.uuid, c.properties,
                            c.descriptors.count { it.uuid == PenProtocol.CCC })
                    }
                }
                val unique = listOf(PenProtocol.COM_SERVICE, PenProtocol.STATUS_SERVICE).all { id ->
                    g.services.count { it.uuid == id } == 1
                }
                if (!unique || !PenPolicy.compatible(attrs)) return@post fail()
                if (oppo) {
                    eligible = true
                    setStatus("OPPO · 只读 · GATT 已匹配 · 点击开启本次增强")
                } else activate(g)
            }
        }

        override fun onServiceChanged(g: BluetoothGatt) {
            handler.post { if (g === gatt) fail() }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) {
            handler.post { complete(g, d, st) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
            handler.post {
                if (oppo && busy && c === pending && c === com && current(g) &&
                    st == BluetoothGatt.GATT_SUCCESS) {
                    if (buzzObservation.written()) setStatus(connectedText())
                }
                complete(g, c, st)
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) =
            readBattery(g, c, c.value?.clone(), st)

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, st: Int) =
            readBattery(g, c, value.clone(), st)

        private fun readBattery(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray?, st: Int) {
            handler.post {
                if (g !== gatt || !busy || c !== pending || c.uuid != PenProtocol.BATTERY_READ) return@post
                if (!current(g) || st != BluetoothGatt.GATT_SUCCESS) return@post fail()
                when (batteryDecision(oppo, v)) {
                    BatteryDecision.STOP -> return@post fail("电量响应格式不符 · 未发增强指令")
                    BatteryDecision.USE -> battery = v!![0].toInt()
                    BatteryDecision.SKIP -> Unit
                }
                complete(g, c, st)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            changed(g, c, c.value?.clone() ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            changed(g, c, value.clone())

        private fun changed(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray) {
            val received = SystemClock.elapsedRealtime()
            handler.post {
                if (!ready || !current(g) || subscribed.none { it === c }) return@post
                if (c === com) {
                    if (oppo && buzzObservation.observe(received, v)) setStatus(connectedText())
                    return@post
                }
                if (v.size != 1) return@post
                val value = v[0].toInt()
                when (c.uuid) {
                    PenProtocol.BUTTON -> if (value == 1) onButton()
                    PenProtocol.BATTERY -> if (value in 0..100) onValue(c.uuid, v)
                    PenProtocol.MAGNET -> if (value == 32 || value == 33) onValue(c.uuid, v)
                }
            }
        }
    }

    private val reconnect = Runnable { connect() }

    private val hid = HidLease()
    private var androidNodes = ""
    private val hidTimeout = Runnable {
        if (hid.active()) rejectHid(if (hid.waiting()) "未收到新版 helper 数据，请确认已重启" else "helper 核验已过期")
    }

    // Logical Android devices may combine subdevices. These counts are diagnostics only.
    private fun androidCounts(): String = try {
        val devices = android.view.InputDevice.getDeviceIds().asList().mapNotNull {
            android.view.InputDevice.getDevice(it)
        }.filter { !it.isVirtual && it.vendorId == 0x22d9 && it.productId == 0x386a }
        val mouse = devices.count { it.name == "OPPO Pencil 2 Pro Mouse" }
        val keys = devices.count { it.name == "OPPO Pencil 2 Pro Keyboard" }
        "Android 鼠标 $mouse 键盘 $keys"
    } catch (_: RuntimeException) {
        "Android 枚举不可用"
    }

    private fun requestHid(g: BluetoothGatt) {
        if (!oppo || !eligible || !current(g)) return
        eligible = false
        androidNodes = androidCounts()
        hid.begin(g, SystemClock.elapsedRealtime())
        setStatus("OPPO · 只读 · 等待内核核验 · $androidNodes")
        handler.postDelayed(hidTimeout, 6000)
    }

    private fun rejectHid(reason: String) {
        if (com != null) {
            disconnect()
            handler.postDelayed(reconnect, 5000)
        } else {
            handler.removeCallbacks(hidTimeout)
            hid.clear()
            eligible = true
        }
        setStatus("OPPO · 只读 · $reason · $androidNodes")
    }

    private fun onHid(value: String) {
        val g = gatt ?: return
        if (!oppo || !hid.active()) return
        when (val result = hid.sample(g, SystemClock.elapsedRealtime(), value)) {
            HidLease.Result.IGNORE -> return
            HidLease.Result.BLOCK -> rejectHid(hid.diagnostic)
            else -> {
                handler.removeCallbacks(hidTimeout)
                handler.postDelayed(hidTimeout, 5500)
                if (result == HidLease.Result.ACCEPT) {
                    setStatus("OPPO · ${hid.diagnostic} · 订阅中")
                    activate(g)
                }
            }
        }
    }

    private fun activate(g: BluetoothGatt) {
        if (!current(g) || (oppo && !hid.valid(g, SystemClock.elapsedRealtime()))) return fail()
        eligible = false
        val cmd = g.getService(PenProtocol.COM_SERVICE) ?: return fail()
        val status = g.getService(PenProtocol.STATUS_SERVICE) ?: return fail()
        val channel = cmd.getCharacteristic(PenProtocol.COM_WRITE) ?: return fail()
        val level = cmd.getCharacteristic(PenProtocol.BATTERY_READ) ?: return fail()
        com = channel
        subscribed = listOf(channel) + listOf(PenProtocol.BUTTON, PenProtocol.BATTERY, PenProtocol.MAGNET)
            .map { status.getCharacteristic(it) ?: return fail() }
        for (c in subscribed) {
            val d = c.getDescriptor(PenProtocol.CCC) ?: return fail()
            ops.addLast {
                pending = d
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (!current(g) || !g.setCharacteristicNotification(c, true) || !g.writeDescriptor(d)) fail()
            }
        }
        ops.addLast {
            pending = level
            if (!current(g) || !g.readCharacteristic(level)) fail()
        }
        ops.addLast {
            if (!current(g)) fail() else {
                ready = true
                readyAt = SystemClock.uptimeMillis()
                sendFeedbackSetting()
                sendPresentation(force = true)
                setStatus(connectedText())
                done()
            }
        }
        next()
    }

    /** Presentation mode state, sent on every connection like the stock app does. */
    private fun sendPresentation(force: Boolean = false) {
        val on = presentationActive()
        val mode = settings.presentationMode
        if (!force && on == sentPresentation && (!on || mode == sentPresentationMode)) return
        if (!ready) return
        sentPresentation = on
        sentPresentationMode = mode
        bridge.setGrab(on, oppo)
        write(PenProtocol.presentation(on))
        if (on) write(PenProtocol.presentationMode(mode))
    }

    /**
     * Presentation mode as the pen should have it: the setting, paused while a stylus-button app
     * such as Saber is focused so that the double tap there toggles the eraser.
     */
    private fun presentationActive() = settings.presentation && activeApp !in settings.stylusButtonApps

    /**
     * Runs the charger actions on a change. The first report of a connection only counts as a
     * change when it comes well after connecting; right after connecting it's the current state.
     */
    private fun onChargerReport(attached: Boolean) {
        val previous = chargerState
        chargerState = attached
        val sinceReady = SystemClock.uptimeMillis() - readyAt
        Log.i(TAG, "charger: ${if (attached) "attached" else "detached"} (was $previous, ${sinceReady} ms after connecting)")
        if (previous == true && !attached) {
            // The pen can lose the writing feedback while on the magnet without disconnecting
            lastFeedback = null
            sendFeedbackSetting()
        }
        if (previous == attached) return
        if (previous == null && sinceReady < CHARGER_INITIAL_MS) return
        val trigger = ChargerTrigger.of(attached)
        val a = trigger.action(settings)
        EventLog.add(
            EventLog.Source.APP, trigger.gesture,
            "Pen ${if (attached) "attached to" else "removed from"} the charger → " +
                a.action.name.lowercase().replace('_', ' ') + if (settings.broadcastAll) ", broadcast sent" else "",
        )
        if (settings.broadcastAll) {
            sendBroadcast(
                Intent(ShortcutRunner.ACTION_CHARGER)
                    .putExtra(ShortcutRunner.EXTRA_ATTACHED, attached)
                    .putExtra(ShortcutRunner.EXTRA_GESTURE, trigger.gesture)
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
            )
        }
        runner.run(a, 1, battery, trigger.gesture)
    }

    private fun onValue(u: UUID, v: ByteArray) {
        when (u) {
            PenProtocol.BATTERY, PenProtocol.BATTERY_READ -> battery = v[0].toInt() and 0xff
            PenProtocol.MAGNET -> {
                onCharger = (v[0].toInt() and 0x01) == 0
                onChargerReport(onCharger)
                if (settings.presentation) {
                    if (onCharger && !settings.presentationStays) {
                        // Like OxygenOS: presentation mode lasts until the pen is attached again.
                        EventLog.add(EventLog.Source.APP, "presentation=false", "Pen attached: presentation mode turned off")
                        settings.setPresentation(false)
                    } else if (!onCharger) {
                        // Kept on: make sure the pen is in presentation mode again once it's picked up.
                        sendPresentation(force = true)
                    }
                }
            }
            else -> return
        }
        setStatus(connectedText())
    }

    private fun connectedText(): String = (if (oppo) "OPPO · 增强已开启 · ${buzzObservation.label()}${hid.diagnostic} · $androidNodes · " else "") + when {
        battery < 0 -> getString(R.string.status_connected)
        onCharger -> getString(R.string.status_battery_charger, battery)
        else -> getString(R.string.status_battery, battery)
    }

    // --- commands ---

    /**
     * Sends the writing feedback setting if it changed. In Saber the texture follows its tool, even
     * when the main switch is off (like OxygenOS, where notes apps have their own feedback).
     */
    private fun sendFeedbackSetting() {
        var on = settings.feedbackOn
        var texture = settings.texture
        var level = settings.level
        val tool = saberTool?.let { Saber.Tool.byId(it) }
        if (settings.saberTexture && activeApp == Saber.PACKAGE && tool != null) {
            val t = tool.texture(settings.prefs)
            on = t != Saber.TEXTURE_OFF
            if (on) texture = t
            tool.level(settings.prefs).let { if (it != Saber.LEVEL_MAIN) level = it }
        } else if (settings.stylusAppsFeel && activeApp != null && activeApp in settings.otherStylusApps) {
            // No per-tool integration for the other apps: one texture for all their tools
            val t = settings.stylusAppsTexture
            on = t != Saber.TEXTURE_OFF
            if (on) texture = t
            level = settings.stylusAppsLevel
        }
        val cmd = PenProtocol.texture(on, texture, level)
        if (cmd.contentEquals(lastFeedback) || !ready) return
        lastFeedback = cmd
        Log.i(TAG, "writing feedback: ${cmd.toHex()}")
        write(cmd)
    }

    private fun onSaberTool(tool: Int?) {
        saberTool = tool
        val t = tool?.let { Saber.Tool.byId(it) }
        if (t != null) {
            val texture = t.texture(settings.prefs)
            val level = t.level(settings.prefs).takeIf { it != Saber.LEVEL_MAIN } ?: settings.level
            EventLog.add(
                EventLog.Source.SABER, "lastTool=$tool",
                "Active tool: ${getString(t.label)} → " +
                    PenEvents.textureSetting(texture != Saber.TEXTURE_OFF, texture, level) +
                    if (activeApp == Saber.PACKAGE) "" else " (applies when Saber is focused)",
            )
        }
        sendFeedbackSetting()
    }

    private fun onForegroundChanged() {
        if (!ready) return
        EventLog.add(
            EventLog.Source.FOCUS, activeApp ?: "?",
            "Focused app" + when {
                activeApp == Saber.PACKAGE -> ": Saber. Its tool settings apply"
                activeApp in settings.stylusButtonApps -> ": double tap holds the primary stylus button" +
                    if (settings.stylusAppsFeel) ", the other apps texture applies" else ""
                else -> ": shortcuts and the main texture apply"
            } + if (FocusService.running) "" else " (usage stats fallback)",
        )
        if (bridge.pressed && activeApp !in settings.stylusButtonApps) bridge.setPressed(false)
        sendFeedbackSetting()
        val wasActive = sentPresentation
        sendPresentation()
        if (settings.presentation && wasActive != sentPresentation) {
            EventLog.add(
                EventLog.Source.APP, "presentation=${sentPresentation}",
                if (sentPresentation == true) "Presentation mode resumed"
                else "Presentation mode paused in this app: the double tap acts as the stylus button",
            )
        }
    }

    private fun write(value: ByteArray, test: Boolean = false) {
        if (!ready) return
        queue {
            val c = com
            val g = gatt
            if (c == null || g == null) {
                done()
                return@queue
            }
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = value
            pending = c
            if (!current(g) || !PenPolicy.safe(value)) return@queue fail()
            val started = SystemClock.elapsedRealtime()
            if (!g.writeCharacteristic(c)) return@queue fail()
            if (oppo && test && value.contentEquals(PenProtocol.buzz())) {
                buzzObservation.start(started)
                setStatus(connectedText())
            }
            EventLog.add(EventLog.Source.PEN, "→ ${value.toHex()}", PenEvents.outgoing(value))
        }
    }

    /**
     * The pen reports each double tap on the thumb button (single taps, holds and slides are
     * filtered out by its firmware). Consecutive double taps within the tap window form one
     * gesture; it runs once no shortcut can use more taps, or when the window passes.
     */
    private fun onButton() {
        handler.removeCallbacks(singleTap)
        if (!FocusService.running) foreground.update()
        // In stylus-button apps (Saber) presentation mode pauses, so the double tap toggles the eraser.
        if (!presentationActive() && bridge.ready && activeApp in settings.stylusButtonApps) {
            // In notes apps the double tap holds or releases a virtual stylus button (Saber: eraser).
            bridge.setPressed(!bridge.pressed)
            Log.i(TAG, "stylus button ${if (bridge.pressed) "held" else "released"} in $activeApp")
            EventLog.add(
                EventLog.Source.BUTTON, "BTN_STYLUS=${if (bridge.pressed) 1 else 0}",
                if (bridge.pressed) "Virtual stylus button held: Android adds it to the pen's input; Saber erases"
                else "Virtual stylus button released: Saber goes back to the previous tool",
            )
            val buzz = settings.buttonBuzz || if (activeApp == Saber.PACKAGE) settings.saberEraserBuzz else settings.stylusAppsBuzz
            if (buzz) write(PenProtocol.buzz())
            return
        }
        tapCount++
        Log.i(TAG, "double tap #$tapCount")
        tapListener?.invoke(tapCount)
        if (settings.buttonBuzz) write(PenProtocol.buzz())
        handler.removeCallbacks(fireGesture)
        // The broadcast reports any count, so then it always waits for the window to close.
        // In presentation mode one double tap clicks, so that counts as a gesture too.
        val last = maxOf(settings.shortcuts.load().size, if (clicksOnDoubleTap()) 1 else 0)
        if (!settings.broadcastAll && tapCount >= last) {
            fireGesture.run()
        } else {
            handler.postDelayed(fireGesture, settings.tapWindowMs)
        }
    }

    private val fireGesture = Runnable {
        val taps = tapCount
        tapCount = 0
        if (taps == 0) return@Runnable
        Log.i(TAG, "gesture: $taps double tap(s)")
        if (taps == 1 && doubleTapAction() != null) {
            // In presentation mode a single double tap runs its gesture action; chained ones run shortcuts.
            val a = doubleTapAction()!!
            EventLog.add(EventLog.Source.APP, "presentation double tap", "Double tap → ${a.action.name.lowercase().replace('_', ' ')}")
            runner.run(a, 1, battery, PresentationGesture.DOUBLE_TAP.key)
            return@Runnable
        }
        val shortcut = settings.shortcuts.load().getOrNull(taps - 1)
        EventLog.add(
            EventLog.Source.APP, "gesture taps=$taps",
            "$taps double tap(s) → " + (shortcut?.action?.name?.lowercase()?.replace('_', ' ') ?: "no shortcut") +
                if (settings.broadcastAll) ", broadcast sent" else "",
        )
        if (settings.broadcastAll) sendBroadcast(ShortcutRunner.gestureIntent(ShortcutRunner.ACTION_GESTURE, taps))
        settings.shortcuts.load().getOrNull(taps - 1)?.let { runner.run(it, taps, battery) }
    }

    /**
     * The pen's presentation keys (forwarded by the root helper): F19 is held while a finger is on
     * the touch surface near the tip. A short touch counts as a tap and clicks at the pointer.
     */
    private fun onPenKey(key: String, value: String) {
        if (key == "HID2") return onHid(value)
        if (!ready || (oppo && gatt?.let { current(it) } != true)) return
        val now = SystemClock.uptimeMillis()
        val down = value == "DOWN"
        if (key == "REL_WHEEL") {
            // Only arrives while the pointer helper holds the pen's mouse, so Android didn't scroll itself
            val gesture = if (value == "UP") PresentationGesture.SWIPE_TOWARD_TIP else PresentationGesture.SWIPE_AWAY
            val a = gesture.action(settings)
            EventLog.add(
                EventLog.Source.PEN, "REL_WHEEL $value",
                "Swipe ${if (value == "UP") "toward the tip" else "away from the tip"} → ${a.action.name.lowercase().replace('_', ' ')}",
            )
            lastInput = LastInput("REL_WHEEL $value", -1, gesture, presentationActive())
            record(TimedInput(if (value == "UP") InputKind.SWIPE_UP else InputKind.SWIPE_DOWN, now, now))
            if (presentationActive()) {
                runner.run(a, 1, battery, gesture.key)
                if (settings.vibrateScroll) feedbackBuzz(now)
            }
            return
        }
        if (key == "KEY_F19") {
            if (down) {
                Log.i(TAG, "touch area pressed (presentation active=${presentationActive()})")
                surfaceDownAt = now
                touchDownSince = now
                return
            }
            // A release without a press (e.g. the press came before the helper connected) says nothing
            if (surfaceDownAt == 0L) return
            val held = now - surfaceDownAt
            record(TimedInput(InputKind.TOUCH, surfaceDownAt, now))
            surfaceDownAt = 0L
            touchDownSince = 0L
            val tap = held <= settings.tapMaxMs
            EventLog.add(EventLog.Source.PEN, "KEY_F19 ${held}ms", if (tap) "Tap on the touch area" else "Touch area held (air mouse)")
            Log.i(TAG, "touch area released after ${held} ms (${if (tap) "tap" else "hold"})")
            lastInput = LastInput("KEY_F19", held, if (tap) PresentationGesture.TAP else null, tap && presentationActive())
            if (!tap || !presentationActive()) return
            if (handler.hasCallbacks(singleTap)) {
                // Second tap of a double tap: the double tap (F20 and the Bluetooth notification) handles it
                handler.removeCallbacks(singleTap)
                return
            }
            // A double tap on the touch area is two taps; wait to see whether a second one follows,
            // unless the user chose instant taps.
            val wait = settings.tapWaitMs
            if (wait <= 0) singleTap.run() else handler.postDelayed(singleTap, wait)
        } else if (key == "KEY_F20" && down) {
            Log.i(TAG, "KEY_F20 (double tap on the touch area)")
            lastInput = LastInput("KEY_F20", -1, PresentationGesture.DOUBLE_TAP, presentationActive())
            record(TimedInput(InputKind.DOUBLE_TAP, now, now))
            handler.removeCallbacks(singleTap)
            EventLog.add(EventLog.Source.PEN, key, "Double tap on the touch area (the Bluetooth double tap handles it)")
        }
    }

    /** A single tap on the touch area that wasn't followed by a second one. */
    private val singleTap = Runnable {
        if (!presentationActive()) return@Runnable
        val a = PresentationGesture.TAP.action(settings)
        EventLog.add(EventLog.Source.APP, "presentation tap", "Single tap → ${a.action.name.lowercase().replace('_', ' ')}")
        runner.run(a, 1, battery, PresentationGesture.TAP.key)
        if (settings.vibrateTap) feedbackBuzz(SystemClock.uptimeMillis())
    }

    /** A short vibration for presentation gestures, at most one per [FEEDBACK_GAP_MS]. */
    private fun feedbackBuzz(now: Long) {
        if (now - lastFeedbackBuzz < FEEDBACK_GAP_MS) return
        lastFeedbackBuzz = now
        write(PenProtocol.buzz())
    }

    /** The double-tap action while presentation mode is active, or null to run shortcuts as usual. */
    private fun doubleTapAction(): Shortcut? {
        if (!presentationActive()) return null
        return PresentationGesture.DOUBLE_TAP.action(settings).takeIf { it.action != Shortcut.Action.NOTHING }
    }

    private fun clicksOnDoubleTap() = doubleTapAction() != null

    // --- one GATT operation at a time ---

    private fun queue(op: () -> Unit) {
        ops.addLast(op)
        next()
    }

    private fun next() {
        if (busy || ops.isEmpty()) return
        busy = true
        handler.postDelayed(opTimeout, OP_TIMEOUT_MS)
        ops.removeFirst()()
    }

    private fun done() {
        handler.removeCallbacks(opTimeout)
        busy = false
        next()
    }

    // --- status ---

    private fun setStatus(s: String) {
        status = s
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(s))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stylus)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val TAG = "Stylo2"
        const val ACTION_BUZZ = "io.github.ardyln.stylo2.BUZZ"
        private const val CHANNEL = "status"
        private const val NOTIFICATION_ID = 1
        private const val OP_TIMEOUT_MS = 5000L
        private const val CHARGER_INITIAL_MS = 5000L
        private const val FOREGROUND_POLL_MS = 1000L

        private const val FEEDBACK_GAP_MS = 150L

        /** The last presentation input, for the presentation page's live card. */
        @Volatile var lastInput: LastInput? = null

        /** Recent touch-area inputs for the presentation page's timeline, oldest first. */
        private val recentInputs = ArrayDeque<TimedInput>()

        /** When the touch area was pressed, while it's held; 0 otherwise. */
        @Volatile var touchDownSince = 0L

        fun record(i: TimedInput) = synchronized(recentInputs) {
            recentInputs.addLast(i)
            while (recentInputs.size > 60) recentInputs.removeFirst()
        }

        fun snapshotInputs(): List<TimedInput> = synchronized(recentInputs) { recentInputs.toList() }

        /** Called on the main thread with the running count after each double tap (for the UI). */
        @Volatile var tapListener: ((Int) -> Unit)? = null

        /** Whether the root helper's virtual stylus button is available (for the settings screen). */
        val stylusBridgeReady get() = instance?.bridgeReady() == true
        val canBuzz get() = instance?.ready == true
        val canEnable get() = instance?.eligible == true
        fun enableSession() {
            val service = instance ?: return
            if (service.eligible) service.gatt?.let { service.requestHid(it) }
        }
        private var instance: PenService? = null

        /** Last known state for the settings screen; null while the service isn't running. */
        @Volatile var status: String? = null
            private set

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}

/**
 * One input from the pen's touch area: the key it sent ("KEY_F19", "KEY_F20", "REL_WHEEL UP"), how
 * long it was held (-1 if that doesn't apply), the gesture it counted as (null: a hold, which moves
 * the pointer) and whether its action ran.
 */
data class LastInput(val key: String, val heldMs: Long, val gesture: PresentationGesture?, val ran: Boolean)

/** A touch-area input for the timeline: a touch (pressed and released), a double tap or a swipe. */
enum class InputKind { TOUCH, DOUBLE_TAP, SWIPE_UP, SWIPE_DOWN }
data class TimedInput(val kind: InputKind, val downAt: Long, val upAt: Long)
