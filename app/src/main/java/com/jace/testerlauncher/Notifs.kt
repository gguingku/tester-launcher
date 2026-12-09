package com.jace.testerlauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

object Notifs {
    const val CH_DAILY = "daily"
    const val CH_RUN = "running"
    const val ID_DAILY = 1
    const val ID_RUN = 2

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_DAILY, "매일 실행 알림", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_RUN, "자동 실행 중 표시", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun runNowIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .setAction(MainActivity.ACTION_RUN_NOW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            ctx, 10, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun showDaily(ctx: Context, count: Int) {
        ensureChannels(ctx)
        val pi = runNowIntent(ctx)
        val n = Notification.Builder(ctx, CH_DAILY)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("테스트 앱 실행할 시간이에요")
            .setContentText("체크한 앱 ${count}개를 순서대로 열어요. 눌러서 시작하세요.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null as Icon?, "지금 실행", pi).build())
            .build()
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(ID_DAILY, n)
        } catch (_: SecurityException) {
        }
    }
}
