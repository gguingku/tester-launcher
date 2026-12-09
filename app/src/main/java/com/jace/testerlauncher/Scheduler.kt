package com.jace.testerlauncher

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.ZonedDateTime

/** 매일 정한 시간에 알림을 띄우도록 예약 */
object Scheduler {
    fun nextTime(store: Store): ZonedDateTime {
        val now = ZonedDateTime.now()
        var t = now.withHour(store.alarmHour).withMinute(store.alarmMinute).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusDays(1)
        return t
    }

    fun schedule(ctx: Context) {
        val store = Store(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 20,
            Intent(ctx, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_ALARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.cancel(pi)
        if (!store.alarmEnabled) return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTime(store).toInstant().toEpochMilli(), pi)
    }
}
