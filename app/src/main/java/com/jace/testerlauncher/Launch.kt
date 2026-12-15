package com.jace.testerlauncher

import android.content.Context
import android.content.Intent

/** 앱을 여는 방법 찾기 */
object Launch {
    /**
     * 1) 안드로이드 기본 방식(getLaunchIntentForPackage)
     * 2) 안 되면 그 앱의 홈 화면 아이콘(LAUNCHER) 화면을 직접 찾아서 연다
     * 둘 다 없으면 null (설치는 되어 있지만 실행 화면이 없는 앱)
     */
    fun intentFor(ctx: Context, pkg: String): Intent? {
        val pm = ctx.packageManager
        try {
            pm.getLaunchIntentForPackage(pkg)?.let { return it }
        } catch (_: Exception) {
        }
        return try {
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            @Suppress("DEPRECATION")
            val ri = pm.queryIntentActivities(q, 0).firstOrNull() ?: return null
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
        } catch (_: Exception) {
            null
        }
    }

    fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Exception) {
        false
    }
}
