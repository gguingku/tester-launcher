package com.jace.testerlauncher

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 체크한 앱을 하나씩 열고, 정해진 초가 지나면 다음 앱으로 넘어간다.
 * 안드로이드는 뒤에 있는 앱이 다른 앱을 여는 것을 막기 때문에
 * '다른 앱 위에 표시' 권한으로 작은 카운트다운 창을 띄운 상태에서 실행한다.
 *
 * 정지 방법 (어느 것이든 즉시 멈춤):
 *  - 위쪽 막대의 ■ 정지
 *  - 알림의 ■ 정지
 *  - 실행기 앱을 열면 자동 일시정지 → 정지/계속 선택
 *  - 최근 앱 목록에서 실행기를 밀어서 닫기
 */
class LauncherService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var store: Store

    private var queue: List<String> = emptyList()
    private var index = -1
    private var remaining = 0
    private var opened = 0
    private var running = false
    private var paused = false

    private var overlay: View? = null
    private var titleText: TextView? = null
    private var nameText: TextView? = null

    private var tapWarning = false
    /** 미리 재생: 실행 기록을 남기지 않음 */
    private var preview = false
    /** 지금 앱을 연 시각 (실행 중 녹화할 때 기준) */
    private var launchedAt = 0L
    private var recording = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running || paused) return
            remaining--
            if (remaining <= 0) next() else {
                updateText()
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        store = Store(this)
        Notifs.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopNow(bringBack = intent.getBooleanExtra(EXTRA_BRING_BACK, true)); return START_NOT_STICKY }
            ACTION_SKIP -> { if (running && !recording) next(); return START_NOT_STICKY }
            ACTION_PAUSE -> { pause(); return START_NOT_STICKY }
            ACTION_RESUME -> { resume(); return START_NOT_STICKY }
        }
        startFg()
        if (running) return START_NOT_STICKY
        val pkgs = intent?.getStringArrayListExtra(EXTRA_PACKAGES) ?: arrayListOf()
        if (pkgs.isEmpty() || !Settings.canDrawOverlays(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        queue = pkgs
        preview = intent?.getBooleanExtra(EXTRA_PREVIEW, false) ?: false
        index = -1
        opened = 0
        skipped.clear()
        running = true
        paused = false
        active = true
        showOverlay()
        next()
        return START_NOT_STICKY
    }

    /** 최근 앱 목록에서 실행기를 밀어서 닫으면 자동 실행도 같이 멈춤 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        stopNow(bringBack = false)
        super.onTaskRemoved(rootIntent)
    }

    private fun startFg() {
        val stopPi = PendingIntent.getService(
            this, 30,
            Intent(this, LauncherService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, Notifs.CH_RUN)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(tr("테스트 앱 자동 실행 중", "Opening test apps"))
            .setContentText(tr("멈추려면 '■ 정지'를 누르세요", "Tap '■ Stop' to stop"))
            .setOngoing(true)
            .setContentIntent(stopPi)
            .addAction(Notification.Action.Builder(null as Icon?, tr("■ 정지", "■ Stop"), stopPi).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifs.ID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifs.ID_RUN, n)
        }
    }

    // ---------- 진행 ----------

    private fun next() {
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        if (!running) return
        paused = false
        while (true) {
            index++
            if (index >= queue.size) { finishRun(stopped = false, bringBack = true); return }
            val pkg = queue[index]
            if (!Launch.isInstalled(this, pkg)) {
                skip(pkg, "removed")
                store.selected = store.selected - pkg
                continue
            }
            val launch = Launch.intentFor(this, pkg)
            if (launch == null) {
                skip(pkg, "nointent")
                continue
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            try {
                startActivity(launch)
                launchedAt = SystemClock.uptimeMillis()
                run {
                    store.markRun(pkg)
                    store.setResult(pkg, "ok")
                }
                opened++
            } catch (_: Exception) {
                skip(pkg, "error")
                continue
            }
            // 녹화한 동작을 같은 간격으로 재생 예약
            var acc = 0L
            tapWarning = false
            if (store.tapsOn(pkg)) {
                val gs = store.gestures(pkg)
                if (gs.isNotEmpty() && TapService.instance == null) tapWarning = true
                val start = SystemClock.uptimeMillis()
                for (g in gs) {
                    acc += g.delay
                    handler.postAtTime({ if (running && !paused) TapService.instance?.play(g) }, TAP_TOKEN, start + acc)
                    acc += g.duration
                }
                acc = maxOf(acc, store.recLength(pkg))
            }
            remaining = maxOf(store.seconds(pkg), ((acc + 999) / 1000).toInt() + 3)
            updateText()
            handler.postDelayed(tick, 1000)
            return
        }
    }

    /** 열지 못한 앱: 이유를 기록하고 끝날 때 알려 준다 */
    private val skipped = ArrayList<String>()

    private fun skip(pkg: String, code: String) {
        store.setResult(pkg, code)
        skipped.add(pkg)
    }

    /** 실행기 화면을 열면 잠시 멈춤 (다음 앱이 갑자기 덮지 않도록) */
    private fun pause() {
        if (!running || paused) return
        paused = true
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        updateText()
    }

    /** 계속: 다음 앱부터 이어서 */
    private fun resume() {
        if (!running) return
        paused = false
        next()
    }

    /** 실행 도중 '● 녹화': 카운트다운을 멈추고 지금 열린 앱을 녹화, 저장·취소하면 다음 앱으로 */
    private fun recordCurrent() {
        if (!running || recording) return
        val pkg = queue.getOrNull(index) ?: return
        val svc = TapService.instance
        if (svc == null) {
            Toast.makeText(this, tr("자동 탭(접근성)을 먼저 켜 주세요", "Turn on auto-tap (accessibility) first"), Toast.LENGTH_LONG).show()
            return
        }
        recording = true
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        overlay?.visibility = View.GONE
        svc.startRecording(pkg, appName(pkg), launchedAt) { saved ->
            recording = false
            overlay?.visibility = View.VISIBLE
            if (saved) {
                Toast.makeText(this, tr("녹화를 저장했어요. 다음 앱으로 넘어가요", "Recording saved. Moving to the next app"), Toast.LENGTH_SHORT).show()
            }
            if (running) handler.postDelayed({ if (running) next() }, 300)
        }
    }

    private fun appName(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun updateText() {
        val pkg = queue.getOrNull(index) ?: return
        val day = store.dayNumber(pkg)?.let { tr("  ·  ${it}일째", "  ·  day $it") } ?: ""
        val warn = if (tapWarning) tr("  ·  자동 탭 꺼짐", "  ·  auto-tap off") else ""
        val time = if (paused) tr("일시정지", "Paused") else tr("${remaining}초", "${remaining}s")
        titleText?.text = "${index + 1}/${queue.size}  ·  $time$day$warn"
        nameText?.text = appName(pkg)
    }

    // ---------- 정지 ----------

    /** 즉시 정지: 예약된 동작·카운트다운·녹화를 모두 취소 */
    private fun stopNow(bringBack: Boolean) {
        if (recording) {
            TapService.instance?.abortRecording()
            recording = false
        }
        finishRun(stopped = true, bringBack = bringBack)
    }

    private fun finishRun(stopped: Boolean, bringBack: Boolean) {
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        if (running) {
            if (!stopped && !preview) store.lastAllRun = Store.today()
            // 정지해서 차례가 안 온 앱도 '오늘 안 됨'으로 표시
            if (stopped && !preview) {
                for (i in (index + 1) until queue.size) store.setResult(queue[i], "stopped")
            }
            if (bringBack) {
                // 카운트다운 창이 떠 있는 동안 이 앱 화면으로 돌아온다
                try {
                    val back = Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (preview) back.putExtra(MainActivity.EXTRA_PREVIEW_PKG, queue.firstOrNull())
                    else back.putExtra(MainActivity.EXTRA_DONE, opened)
                        .putExtra(MainActivity.EXTRA_STOPPED, stopped)
                        .putStringArrayListExtra(MainActivity.EXTRA_SKIPPED, ArrayList(skipped))
                    startActivity(back)
                } catch (_: Exception) {
                }
            }
        }
        running = false
        paused = false
        active = false
        if (bringBack) {
            handler.postDelayed({ removeOverlay() }, 1200)
            handler.postDelayed({ shutdown() }, 1300)
        } else {
            removeOverlay()
            shutdown()
        }
    }

    private fun shutdown() {
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    // ---------- 위쪽 막대 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, color: String, bg: String? = null, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor(color))
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(14), dp(8), dp(14), dp(8))
        if (bg != null) {
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bg))
                cornerRadius = dp(16).toFloat()
            }
        }
        setOnClickListener { onClick() }
    }

    private fun showOverlay() {
        if (overlay != null) return
        val screenW = TapService.screenSize(this).first.toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE202124"))
                cornerRadius = dp(20).toFloat()
            }
        }
        // 1줄: 순서 · 남은 시간 · 며칠째 (끌어서 막대 이동)
        val title = TextView(this).apply {
            setTextColor(Color.parseColor("#BDC1C6"))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        // 2줄: 앱 이름 (길면 … 으로 줄임)
        val name = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        box.addView(title)
        box.addView(name)

        // 3줄: 버튼 (항상 보이도록 이름과 다른 줄)
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        if (BuildConfig.HAS_TAP && !preview) {
            btns.addView(button(tr("● 녹화", "● Rec"), "#F28B82") { recordCurrent() })
        }
        btns.addView(button(tr("건너뛰기", "Skip"), "#8AB4F8") { if (running && !recording) next() })
        btns.addView(button(tr("■ 정지", "■ Stop"), "#FFFFFF", "#D93025") { stopNow(bringBack = true) })
        box.addView(btns)

        val lp = WindowManager.LayoutParams(
            screenW - dp(24),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(40)
        }

        // 위 두 줄을 끌면 막대를 위아래로 옮길 수 있음 (앱 화면을 가릴 때)
        var sy = 0f
        var oy = 0
        val drag = View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sy = e.rawY; oy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.y = (oy + (e.rawY - sy).toInt()).coerceAtLeast(0)
                    try { wm.updateViewLayout(box, lp) } catch (_: Exception) {}
                }
            }
            true
        }
        title.setOnTouchListener(drag)
        name.setOnTouchListener(drag)

        try {
            wm.addView(box, lp)
            overlay = box
            titleText = title
            nameText = name
        } catch (_: Exception) {
        }
    }

    private fun removeOverlay() {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        titleText = null
        nameText = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeOverlay()
        running = false
        active = false
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PACKAGES = "packages"
        const val EXTRA_PREVIEW = "preview"
        const val EXTRA_BRING_BACK = "bring_back"
        const val ACTION_STOP = "com.jace.testerlauncher.STOP"
        const val ACTION_SKIP = "com.jace.testerlauncher.SKIP"
        const val ACTION_PAUSE = "com.jace.testerlauncher.PAUSE"
        const val ACTION_RESUME = "com.jace.testerlauncher.RESUME"
        private val TAP_TOKEN = Any()

        /** 지금 자동 실행 중인지 (실행기 화면에서 확인용) */
        @Volatile
        var active = false
            private set
    }
}
