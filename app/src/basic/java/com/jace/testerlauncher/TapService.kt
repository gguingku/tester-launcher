package com.jace.testerlauncher

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * 기본판: 자동 탭(접근성) 기능 없음.
 * 전체판과 같은 이름만 맞춰 둔 빈 클래스라 instance 는 항상 null 이다.
 */
class TapService private constructor() {
    fun play(g: Store.Gesture, done: (() -> Unit)? = null) { done?.invoke() }
    fun startRecording(
        pkg: String,
        label: String,
        startAt: Long = 0L,
        onFinish: ((Boolean) -> Unit)? = null
    ) { onFinish?.invoke(false) }

    fun abortRecording() {}

    companion object {
        val instance: TapService? = null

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
