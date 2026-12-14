package app.rig.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var bubble: RigView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var transcript: TextView? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null

    private var voice: VoiceController? = null

    private val history = ArrayList<Pair<String, String>>()
    private val log = StringBuilder()
    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        addBubble()
        startVoice()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        voice?.stop()
        voice = null
        bubble?.let { runCatching { wm.removeView(it) } }
        panel?.let { runCatching { wm.removeView(it) } }
        bubble = null
        panel = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Rig", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = Notification.Builder(this, CHANNEL)
            .setContentTitle("Rig is on duty")
            .setContentText("Tap the robot, or press your glasses button and talk")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            // Only claim the microphone type when allowed, or Android refuses to start the service.
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(1, notif, type)
        } else {
            startForeground(1, notif)
        }
    }

    private fun addBubble() {
        val view = RigView(this)
        val size = dp(76)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(12)
        lp.y = dp(160)

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        wm.updateViewLayout(view, lp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) togglePanel()
                }
            }
            true
        }

        wm.addView(view, lp)
        bubble = view
        bubbleLp = lp
    }

    private fun togglePanel() {
        if (panel != null) closePanel() else openPanel()
    }

    private fun closePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        transcript = null
        scroll = null
        input = null
        if (!busy) bubble?.state = RigView.State.IDLE
    }

    private fun openPanel() {
        val ctx = ContextThemeWrapper(this, android.R.style.Theme_Material)
        val pad = dp(12)

        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)
        val bg = GradientDrawable()
        bg.setColor(0xF02C2C2A.toInt())
        bg.cornerRadius = dp(14).toFloat()
        bg.setStroke(dp(2), 0xFFD85A30.toInt())
        root.background = bg

        val header = LinearLayout(ctx)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(ctx)
        title.text = "Rig"
        title.textSize = 16f
        title.setTextColor(0xFFEF9F27.toInt())
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val close = Button(ctx)
        close.text = "Close"
        close.setOnClickListener { closePanel() }
        header.addView(close)
        root.addView(header)

        val sv = ScrollView(ctx)
        val tv = TextView(ctx)
        tv.textSize = 15f
        tv.setTextColor(0xFFF1EFE8.toInt())
        tv.setTextIsSelectable(true)
        tv.text = if (log.isEmpty()) "What do you want?" else log.toString()
        sv.addView(tv)
        root.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))

        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val et = EditText(ctx)
        et.hint = "Ask Rig"
        et.setTextColor(0xFFFFFFFF.toInt())
        et.setHintTextColor(0xFF888780.toInt())
        et.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        et.maxLines = 3
        row.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val talk = Button(ctx)
        talk.text = "Talk"
        talk.setOnClickListener { voiceButton() }
        row.addView(talk)
        val send = Button(ctx)
        send.text = "Send"
        send.setOnClickListener { sendMessage() }
        row.addView(send)
        root.addView(row)

        val width = resources.displayMetrics.widthPixels - dp(24)
        val lp = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.y = dp(24)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE

        wm.addView(root, lp)
        panel = root
        transcript = tv
        scroll = sv
        input = et
        if (!busy) bubble?.state = RigView.State.LISTENING
        scrollToEnd()
    }

    private fun appendLog(line: String) {
        if (log.isNotEmpty()) log.append("\n\n")
        log.append(line)
        transcript?.text = log.toString()
        scrollToEnd()
    }

    private fun scrollToEnd() {
        val sv = scroll ?: return
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    private fun sendMessage() {
        if (busy) return
        val text = input?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        input?.setText("")
        ask(text, spoken = false)
    }

    // ---- voice (glasses) ----

    private fun startVoice() {
        val v = VoiceController(
            this,
            onButton = { voiceButton() },
            onHeard = { text -> ask(text, spoken = true) },
            onListening = { on ->
                if (on) bubble?.state = RigView.State.LISTENING
                else if (!busy) restState()
            },
            onSpeaking = { on ->
                if (on) bubble?.state = RigView.State.LOOKING
                else if (!busy && voice?.listening != true) restState()
            },
            onProblem = { msg ->
                appendLog("Rig: $msg")
                voice?.speak(msg)
            },
        )
        v.start()
        voice = v
    }

    /** Glasses button or Talk: stop talking if Rig is talking, otherwise listen. */
    private fun voiceButton() {
        val v = voice ?: return
        when {
            v.speaking -> v.stopSpeaking()
            v.listening -> v.cancelListening()
            busy -> {}
            else -> v.startListening()
        }
    }

    private fun restState() {
        bubble?.state = if (panel != null) RigView.State.LISTENING else RigView.State.IDLE
    }

    private fun ask(text: String, spoken: Boolean) {
        if (busy) return
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_API, "").orEmpty()
        val model = prefs.getString(KEY_MODEL, DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }
        if (key.isBlank()) {
            appendLog("Rig: No API key. Open the Rig app and add one.")
            if (spoken) voice?.speak("No API key. Open the Rig app and add one.")
            return
        }

        val notes = prefs.getString(KEY_NOTES, "").orEmpty()
        appendLog(if (spoken) "You (voice): $text" else "You: $text")
        history.add(Pair("user", text))
        while (history.size > 20) history.removeAt(0)
        while (history.isNotEmpty() && history[0].first != "user") history.removeAt(0)

        busy = true
        bubble?.state = RigView.State.THINKING
        val snapshot = ArrayList(history)

        Thread {
            var reply: String? = null
            var error: String? = null
            try {
                reply = ClaudeClient.ask(key, model, snapshot, spoken, notes)
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            main.post {
                busy = false
                if (reply != null) {
                    history.add(Pair("assistant", reply))
                    appendLog("Rig: $reply")
                    if (spoken) voice?.speak(reply)
                } else {
                    if (history.isNotEmpty() && history.last().first == "user") {
                        history.removeAt(history.size - 1)
                    }
                    appendLog("Rig: Something broke. $error")
                    if (spoken) voice?.speak("Something broke. Check the screen.")
                }
                if (voice?.speaking != true) restState()
            }
        }.start()
    }

    companion object {
        const val CHANNEL = "rig_overlay"
        const val PREFS = "rig"
        const val KEY_API = "api_key"
        const val KEY_MODEL = "model"
        const val KEY_NOTES = "notes"
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
    }
}
