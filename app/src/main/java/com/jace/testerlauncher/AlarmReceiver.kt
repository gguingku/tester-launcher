package com.jace.testerlauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 매일 알림 시간 도착 / 재부팅 / 앱 업데이트 시 호출 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_ALARM) {
            val s = Store(ctx)
            if (s.selected.isNotEmpty() && s.lastAllRun != Store.today()) {
                Notifs.showDaily(ctx, s.selected.size)
            }
        }
        // 다음 날 알림 다시 예약 (재부팅 후에도 유지)
        Scheduler.schedule(ctx)
        ReleaseChecker.schedule(ctx)
    }

    companion object {
        const val ACTION_ALARM = "com.jace.testerlauncher.DAILY_ALARM"
    }
}
