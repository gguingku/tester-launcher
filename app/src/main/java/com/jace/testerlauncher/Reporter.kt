package com.jace.testerlauncher

import android.content.Context
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 출석 보고: 테스트 앱을 열 때마다 그룹 서버(구글 Apps Script 웹 앱)에
 * "누가 · 언제 · 어떤 앱을 열었는지"를 보낸다.
 *
 * - 사용자가 '출석 보고'에서 서버 주소와 이름을 넣고 켰을 때만 보낸다.
 * - 보내는 것: 이 기기의 무작위 ID, 이름(닉네임), 기기 모델, 안드로이드 버전,
 *   실행기 버전, 연 앱의 패키지 이름과 앱 이름. 그 밖의 정보는 보내지 않는다.
 * - 실패해도 실행 흐름에는 영향 없음 (조용히 무시).
 */
object Reporter {

    fun enabled(store: Store): Boolean =
        store.reportOn && store.reportUrl.startsWith("https://") && store.reportName.isNotBlank()

    fun report(ctx: Context, store: Store, pkg: String, appName: String) {
        if (!enabled(store)) return
        val params = linkedMapOf(
            "id" to store.deviceId,
            "name" to store.reportName.trim(),
            "model" to (Build.MANUFACTURER + " " + Build.MODEL),
            "os" to Build.VERSION.RELEASE,
            "ver" to launcherVersion(ctx),
            "app" to pkg,
            "app_name" to appName,
            "src" to "launcher"
        )
        send(store.reportUrl.trim(), params)
    }

    /** '출석 보고' 화면의 연결 확인 버튼. 결과를 콜백으로 (백그라운드 스레드에서 호출됨) */
    fun test(ctx: Context, url: String, name: String, store: Store, done: (Boolean) -> Unit) {
        val params = linkedMapOf(
            "id" to store.deviceId,
            "name" to name.trim(),
            "model" to (Build.MANUFACTURER + " " + Build.MODEL),
            "os" to Build.VERSION.RELEASE,
            "ver" to launcherVersion(ctx),
            "src" to "launcher-test"
        )
        send(url.trim(), params, done)
    }

    private fun launcherVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }

    private fun send(base: String, params: Map<String, String>, done: ((Boolean) -> Unit)? = null) {
        Thread {
            var ok = false
            try {
                val q = params.entries.joinToString("&") {
                    URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
                }
                val sep = if (base.contains("?")) "&" else "?"
                val conn = URL(base + sep + q).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.instanceFollowRedirects = true
                val code = conn.responseCode
                val body = try { conn.inputStream.bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
                conn.disconnect()
                ok = code in 200..299 && body.contains("\"ok\":true")
            } catch (_: Exception) {
            }
            done?.invoke(ok)
        }.start()
    }
}
