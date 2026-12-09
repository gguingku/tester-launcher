package com.jace.testerlauncher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * 접근성 서비스: 녹화한 손가락 동작(탭·밀기·길게 누르기)을 기록하고 재생한다.
 * 화면 내용은 읽지 않는다 (canRetrieveWindowContent = false).
 */
class TapService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    // 녹화 상태
    private var recPkg: String? = null
    private var recLabel = ""
    private val recGest = ArrayList<Store.Gesture>()
    private var recStart = 0L
    private var lastEnd = 0L
    private var downTime = 0L
    private var lastMoveT = 0L
    private val curPts = ArrayList<Pair<Float, Float>>()

    private var capture: View? = null
    private var captureLp: WindowManager.LayoutParams? = null
    private var bar: View? = null
    private var barText: TextView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WindowManager::class.java)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cancelRecording()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeViews()
        instance = null
        super.onDestroy()
    }

    // ---------- 재생 ----------

    /** 녹화한 동작 하나를 그대로 재생 */
    fun play(g: Store.Gesture, done: (() -> Unit)? = null) {
        try {
            val (sw, sh) = screenSize(this)
            fun px(v: Float, max: Float) = (v * max).coerceIn(0f, max - 1f)
            val path = Path()
            g.pts.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(px(x, sw), px(y, sh)) else path.lineTo(px(x, sw), px(y, sh))
            }
            if (g.pts.size == 1) path.lineTo(px(g.pts[0].first, sw), px(g.pts[0].second, sh))
            val dur = g.duration.coerceIn(1L, GestureDescription.getMaxGestureDuration())
            val gd = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, dur))
                .build()
            val ok = dispatchGesture(gd, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { done?.invoke() }
                override fun onCancelled(gestureDescription: GestureDescription?) { done?.invoke() }
            }, null)
            if (!ok) done?.invoke()
        } catch (_: Exception) {
            done?.invoke()
        }
    }

    // ---------- 녹화 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** 녹화가 끝났을 때 알려 줄 곳 (순서대로 실행 중 녹화한 경우). null 이면 실행기 화면으로 돌아감 */
    private var onFinish: ((Boolean) -> Unit)? = null

    /**
     * startAt: 녹화 기준 시각(앱을 연 시각). 실행 도중 녹화하면 앱을 연 때부터 간격을 잰다.
     * onFinish: true = 저장, false = 취소
     */
    fun startRecording(
        pkg: String,
        label: String,
        startAt: Long = SystemClock.uptimeMillis(),
        onFinish: ((Boolean) -> Unit)? = null
    ) {
        removeViews()
        this.onFinish = onFinish
        recPkg = pkg
        recLabel = label
        recGest.clear()
        recStart = startAt
        lastEnd = recStart

        val cap = View(this).apply {
            setBackgroundColor(Color.argb(22, 220, 50, 50))
            setOnTouchListener { _, e -> onCaptureTouch(e); true }
        }
        val clp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            clp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F0202124"))
                cornerRadius = dp(16).toFloat()
            }
        }
        val t = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        box.addView(t)
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btns.addView(barButton(tr("되돌리기", "Undo"), "#8AB4F8") { undoLast() })
        btns.addView(barButton(tr("취소", "Cancel"), "#8AB4F8") {
            val cb = onFinish
            cancelRecording()
            if (cb != null) cb(false) else backToApp(null, 0)
        })
        btns.addView(barButton(tr("■ 종료·저장", "■ Stop & save"), "#F28B82") { finishRecording() })
        box.addView(btns)
        val blp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(36)
        }
        // 글자 부분을 끌면 막대를 옮길 수 있게
        var sx = 0f
        var sy = 0f
        var ox = 0
        var oy = 0
        t.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = blp.x; oy = blp.y }
                MotionEvent.ACTION_MOVE -> {
                    blp.x = ox + (e.rawX - sx).toInt()
                    blp.y = oy + (e.rawY - sy).toInt()
                    try { wm.updateViewLayout(box, blp) } catch (_: Exception) {}
                }
            }
            true
        }

        try {
            wm.addView(cap, clp)
            capture = cap
            captureLp = clp
            wm.addView(box, blp)
            bar = box
            barText = t
        } catch (_: Exception) {
            removeViews()
            return
        }
        updateBar()
    }

    private fun barButton(text: String, color: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor(color))
        textSize = 14f
        setPadding(dp(12), dp(8), dp(6), dp(4))
        setOnClickListener { onClick() }
    }

    private fun mmss(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.KOREA, "%d:%02d", s / 60, s % 60)
    }

    private fun updateBar() {
        val elapsed = SystemClock.uptimeMillis() - recStart
        barText?.text = tr("● 녹화 ${mmss(elapsed)} · 동작 ${recGest.size}개 · $recLabel\n", "● REC ${mmss(elapsed)} · ${recGest.size} actions · $recLabel\n") +
            tr("평소처럼 눌러 보고 끝나면 종료 (이 글자를 끌면 막대 이동)", "Use the app as usual, then stop (drag this text to move the bar)")
        if (capture != null) {
            handler.removeCallbacks(barTick)
            handler.postDelayed(barTick, 1000)
        }
    }

    private val barTick = Runnable { updateBar() }

    private fun addPt(x: Float, y: Float) {
        val (sw, sh) = screenSize(this)
        curPts.add(Pair((x / sw).coerceIn(0f, 1f), (y / sh).coerceIn(0f, 1f)))
    }

    private fun onCaptureTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTime = SystemClock.uptimeMillis()
                lastMoveT = downTime
                curPts.clear()
                addPt(e.rawX, e.rawY)
            }
            MotionEvent.ACTION_MOVE -> {
                val now = SystemClock.uptimeMillis()
                if (now - lastMoveT >= 16 && curPts.size < 200) {
                    addPt(e.rawX, e.rawY)
                    lastMoveT = now
                }
            }
            MotionEvent.ACTION_UP -> {
                addPt(e.rawX, e.rawY)
                onGestureDone()
            }
            MotionEvent.ACTION_CANCEL -> curPts.clear()
        }
    }

    private fun onGestureDone() {
        if (curPts.isEmpty()) return
        val up = SystemClock.uptimeMillis()
        val (x0, y0) = curPts.first()
        val moved = curPts.any { (x, y) -> Math.abs(x - x0) > 0.015f || Math.abs(y - y0) > 0.015f }
        val pts: List<Pair<Float, Float>> = if (!moved) listOf(Pair(x0, y0)) else {
            // 점이 너무 많으면 줄인다 (최대 약 40개)
            val step = maxOf(1, curPts.size / 40)
            val s = curPts.filterIndexed { i, _ -> i % step == 0 }.toMutableList()
            if (s.last() != curPts.last()) s.add(curPts.last())
            s
        }
        val g = Store.Gesture(
            delay = (downTime - lastEnd).coerceAtLeast(0L),
            duration = (up - downTime).coerceAtLeast(50L),
            pts = pts
        )
        recGest.add(g)
        lastEnd = up
        curPts.clear()
        updateBar()

        // 녹화한 동작을 실제 앱에도 전달: 녹화 창을 잠깐 통과시키고 대신 재생
        val c = capture ?: return
        val lp = captureLp ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(c, lp) } catch (_: Exception) {}
        play(g) {
            handler.postDelayed({
                val c2 = capture ?: return@postDelayed
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                try { wm.updateViewLayout(c2, lp) } catch (_: Exception) {}
            }, 120)
        }
    }

    private fun undoLast() {
        if (recGest.isNotEmpty()) recGest.removeAt(recGest.size - 1)
        updateBar()
    }

    private fun finishRecording() {
        val pkg = recPkg ?: return
        val store = Store(this)
        store.setGestures(pkg, ArrayList(recGest))
        store.setRecLength(pkg, SystemClock.uptimeMillis() - recStart)
        store.setTapsOn(pkg, recGest.isNotEmpty())
        val n = recGest.size
        removeViews()
        recPkg = null
        val cb = onFinish
        onFinish = null
        if (cb != null) cb(true) else backToApp(pkg, n)
    }

    /** 자동 실행을 정지할 때 진행 중인 녹화도 바로 닫는다 (저장 안 함) */
    fun abortRecording() {
        cancelRecording()
    }

    private fun cancelRecording() {
        removeViews()
        recPkg = null
        onFinish = null
    }

    private fun backToApp(pkg: String?, count: Int) {
        try {
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (pkg != null) {
                i.putExtra(MainActivity.EXTRA_RECORDED_PKG, pkg)
                i.putExtra(MainActivity.EXTRA_RECORDED_COUNT, count)
            }
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun removeViews() {
        handler.removeCallbacks(barTick)
        capture?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bar?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        capture = null
        captureLp = null
        bar = null
        barText = null
    }

    companion object {
        @Volatile
        var instance: TapService? = null

        /** 실제 화면 크기(px) */
        fun screenSize(ctx: Context): Pair<Float, Float> {
            val wm = ctx.getSystemService(WindowManager::class.java)
            return if (Build.VERSION.SDK_INT >= 30) {
                val b = wm.maximumWindowMetrics.bounds
                Pair(b.width().toFloat(), b.height().toFloat())
            } else {
                val m = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(m)
                Pair(m.widthPixels.toFloat(), m.heightPixels.toFloat())
            }
        }
    }
}
