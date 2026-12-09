package com.jace.testerlauncher

import android.content.Context
import java.time.LocalDate

/** 설정과 실행 기록 저장 (SharedPreferences) */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)

    var selected: Set<String>
        get() = HashSet(p.getStringSet("selected", emptySet()) ?: emptySet())
        set(v) { p.edit().putStringSet("selected", HashSet(v)).apply() }

    fun seconds(pkg: String): Int = p.getInt("sec_$pkg", DEFAULT_SECONDS)
    fun setSeconds(pkg: String, s: Int) { p.edit().putInt("sec_$pkg", s).apply() }

    fun lastRun(pkg: String): String? = p.getString("last_$pkg", null)
    fun markRun(pkg: String) { p.edit().putString("last_$pkg", today()).apply() }

    var lastAllRun: String?
        get() = p.getString("last_all", null)
        set(v) { p.edit().putString("last_all", v).apply() }

    /** true = 최신 설치순, false = 이름순 */
    var sortRecent: Boolean
        get() = p.getBoolean("sort_recent", true)
        set(v) { p.edit().putBoolean("sort_recent", v).apply() }

    var alarmEnabled: Boolean
        get() = p.getBoolean("alarm_on", true)
        set(v) { p.edit().putBoolean("alarm_on", v).apply() }

    var alarmHour: Int
        get() = p.getInt("alarm_h", 9)
        set(v) { p.edit().putInt("alarm_h", v).apply() }

    var alarmMinute: Int
        get() = p.getInt("alarm_m", 0)
        set(v) { p.edit().putInt("alarm_m", v).apply() }

    companion object {
        const val DEFAULT_SECONDS = 30
        fun today(): String = LocalDate.now().toString()
    }
}
