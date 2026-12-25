package com.jace.testerlauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL

/**
 * 출시 확인.
 * 폰 안에서는 알 수 없으므로, 로그인 없이(쿠키 없이) 플레이 스토어 앱 페이지를 열어 본다.
 *  - 200: 누구나 볼 수 있음 = 정식 출시(또는 공개 테스트)
 *  - 404: 아직 비공개 테스트 중 (테스터 계정으로만 보임)
 *  - 그 외/네트워크 오류: 판단 보류, 다음에 다시 확인
 * 구글이 페이지 구조를 바꾸면 결과가 달라질 수 있으니, 사용자는 목록에서 눌러 스토어에서 직접 확인한다.
 */
object ReleaseChecker {
    private const val JOB_ID = 7001
    private const val CH_RELEASE = "release"
    private const val ID_RELEASE = 3

    enum class State { PUBLIC, PRIVATE, UNKNOWN }

    fun storeUrl(pkg: String) = "https://play.google.com/store/apps/details?id=$pkg"

    /** 플레이 스토어 페이지 하나 확인 (백그라운드 스레드에서 호출) */
    fun check(pkg: String): State {
        var c: HttpURLConnection? = null
        return try {
            c = (URL(storeUrl(pkg) + "&hl=ko&gl=KR").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
                setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9")
            }
            when (c.responseCode) {
                200 -> State.PUBLIC
                404 -> State.PRIVATE
                else -> State.UNKNOWN
            }
        } catch (_: Exception) {
            State.UNKNOWN
        } finally {
            try { c?.disconnect() } catch (_: Exception) {}
        }
    }

    /**
     * 체크한 앱 중 아직 출시 기록이 없는 앱을 모두 확인한다 (백그라운드 스레드에서 호출).
     * 새로 공개된 앱 목록을 돌려주고, 있으면 알림을 띄운다.
     */
    fun checkAll(ctx: Context, notify: Boolean = true): List<String> {
        val store = Store(ctx)
        val targets = store.selected.filter { store.releasedDate(it) == null && Launch.isInstalled(ctx, it) }
        val found = ArrayList<String>()
        for (pkg in targets) {
            if (check(pkg) == State.PUBLIC) {
                store.setReleased(pkg, Store.today())
                found.add(pkg)
            }
            try { Thread.sleep(800) } catch (_: Exception) {}
        }
        store.lastReleaseCheck = Store.today()
        if (notify && found.isNotEmpty()) showNotification(ctx, found)
        return found
    }

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun showNotification(ctx: Context, pkgs: List<String>) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RELEASE, tr("출시 알림", "Release alerts"), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val names = pkgs.joinToString(", ") { label(ctx, it) }
        val pi = PendingIntent.getActivity(
            ctx, 40,
            Intent(ctx, MainActivity::class.java)
                .setAction(MainActivity.ACTION_SHOW_RELEASED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, CH_RELEASE)
            .setSmallIcon(android.R.drawable.star_on)
            .setContentTitle(tr("🚀 출시된 앱이 있어요 (${pkgs.size}개)", "🚀 ${pkgs.size} app(s) released"))
            .setContentText(names)
            .setStyle(Notification.BigTextStyle().bigText(
                names + tr("\n눌러서 출시 목록을 보고 플레이 스토어에서 확인하세요.", "\nTap to see the list and check on the Play Store.")))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(ID_RELEASE, n) } catch (_: SecurityException) {}
    }

    /** 플레이 스토어 앱에서 그 앱 페이지 열기 (없으면 브라우저) */
    fun openStore(ctx: Context, pkg: String) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
                    .setPackage("com.android.vending")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(storeUrl(pkg))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }
    }

    /** 하루 한 번, 인터넷이 될 때 확인하도록 예약 (재부팅 후에도 유지) */
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, ReleaseJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(24L * 60 * 60 * 1000)
            .setPersisted(true)
            .build()
        try { js.schedule(job) } catch (_: Exception) {}
    }
}
