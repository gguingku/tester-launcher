package com.jace.testerlauncher

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 체크한 앱을 하나씩 열고, 정해진 초가 지나면 다음 앱으로 넘어간다.
 * 안드로이드는 뒤에 있는 앱이 다른 앱을 여는 것을 막기 때문에
 * '다른 앱 위에 표시' 권한으로 작은 카운트다운 창을 띄운 상태에서 실행한다.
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

    private var overlay: View? = null
    private var label: TextView? = null

    private val tick = object : Runnable {
        override fun run() {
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
            ACTION_STOP -> { finishRun(stopped = true); return START_NOT_STICKY }
            ACTION_SKIP -> { if (running) next(); return START_NOT_STICKY }
        }
        startFg()
        if (running) return START_NOT_STICKY
        val pkgs = intent?.getStringArrayListExtra(EXTRA_PACKAGES) ?: arrayListOf()
        if (pkgs.isEmpty() || !Settings.canDrawOverlays(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        queue = pkgs
        preview = intent?.getBooleanExtra(EXTRA_PREVIEW, false) ?: false
        index = -1
        opened = 0
        running = true
        showOverlay()
        next()
        return START_NOT_STICKY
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
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, tr("중지", "Stop"), stopPi).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifs.ID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifs.ID_RUN, n)
        }
    }

    private var tapWarning = false
    /** 미리 재생: 실행 기록을 남기지 않음 */
    private var preview = false
    /** 지금 앱을 연 시각 (실행 중 녹화할 때 기준) */
    private var launchedAt = 0L
    private var recording = false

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

    private fun next() {
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        while (true) {
            index++
            if (index >= queue.size) { finishRun(stopped = false); return }
            val pkg = queue[index]
            val launch = packageManager.getLaunchIntentForPackage(pkg) ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            try {
                startActivity(launch)
                launchedAt = SystemClock.uptimeMillis()
                if (!preview) store.markRun(pkg)
                opened++
            } catch (_: Exception) {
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
                    handler.postAtTime({ TapService.instance?.play(g) }, TAP_TOKEN, start + acc)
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

    private fun appName(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun updateText() {
        val pkg = queue.getOrNull(index) ?: return
        val day = store.dayNumber(pkg)?.let { tr(" ${it}일째", " day ${it}") } ?: ""
        val warn = if (tapWarning) tr("  (자동 탭 꺼짐)", "  (auto-tap off)") else ""
        label?.text = tr("${index + 1}/${queue.size}  ${appName(pkg)}$day  ·  ${remaining}초$warn", "${index + 1}/${queue.size}  ${appName(pkg)}$day  ·  ${remaining}s$warn")
    }

    private fun finishRun(stopped: Boolean) {
        handler.removeCallbacks(tick)
        handler.removeCallbacksAndMessages(TAP_TOKEN)
        if (running) {
            if (!stopped && !preview) store.lastAllRun = Store.today()
            // 카운트다운 창이 떠 있는 동안 이 앱 화면으로 돌아온다
            try {
                val back = Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (preview) back.putExtra(MainActivity.EXTRA_PREVIEW_PKG, queue.firstOrNull())
                else back.putExtra(MainActivity.EXTRA_DONE, opened).putExtra(MainActivity.EXTRA_STOPPED, stopped)
                startActivity(back)
            } catch (_: Exception) {
            }
        }
        running = false
        handler.postDelayed({ removeOverlay() }, 1500)
        stopForeground(STOP_FOREGROUND_REMOVE)
        handler.postDelayed({ stopSelf() }, 1600)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#8AB4F8"))
        textSize = 14f
        setPadding(dp(12), dp(6), dp(8), dp(6))
        setOnClickListener { onClick() }
    }

    private fun showOverlay() {
        if (overlay != null) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6202124"))
                cornerRadius = dp(24).toFloat()
            }
        }
        val t = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        box.addView(t)
        if (BuildConfig.HAS_TAP && !preview) {
            box.addView(button(tr("● 녹화", "● Rec")) { recordCurrent() }.apply {
                setTextColor(Color.parseColor("#F28B82"))
            })
        }
        box.addView(button(tr("건너뛰기", "Skip")) { if (running && !recording) next() })
        box.addView(button(tr("중지", "Stop")) { finishRun(stopped = true) })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }
        try {
            wm.addView(box, lp)
            overlay = box
            label = t
        } catch (_: Exception) {
        }
    }

    private fun removeOverlay() {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        label = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PACKAGES = "packages"
        const val EXTRA_PREVIEW = "preview"
        const val ACTION_STOP = "com.jace.testerlauncher.STOP"
        const val ACTION_SKIP = "com.jace.testerlauncher.SKIP"
        private val TAP_TOKEN = Any()
    }
}
