package com.jace.testerlauncher

import android.content.Context
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 설정과 실행 기록 저장 (SharedPreferences) */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)

    /** 시작 전 누를 위치. x, y = 화면 비율(0~1), delay = 앞 동작(실행 또는 이전 탭) 후 기다릴 ms */
    data class Tap(val x: Float, val y: Float, val delay: Long)

    var selected: Set<String>
        get() = HashSet(p.getStringSet("selected", emptySet()) ?: emptySet())
        set(v) { p.edit().putStringSet("selected", HashSet(v)).apply() }

    fun seconds(pkg: String): Int = p.getInt("sec_$pkg", DEFAULT_SECONDS)
    fun setSeconds(pkg: String, s: Int) { p.edit().putInt("sec_$pkg", s).apply() }

    // ---------- 실행 기록 / 며칠째 ----------

    fun lastRun(pkg: String): String? = p.getString("last_$pkg", null)
    fun firstRun(pkg: String): String? = p.getString("first_$pkg", null)
    fun runDays(pkg: String): Int = p.getInt("days_$pkg", 0)

    /** 처음 실행한 날을 1일째로 센 오늘 날짜 번호. 기록 없으면 null */
    fun dayNumber(pkg: String): Int? = firstRun(pkg)?.let {
        try {
            ChronoUnit.DAYS.between(LocalDate.parse(it), LocalDate.now()).toInt() + 1
        } catch (_: Exception) { null }
    }

    fun markRun(pkg: String) {
        val t = today()
        val e = p.edit()
        if (lastRun(pkg) != t) e.putInt("days_$pkg", runDays(pkg) + 1)
        if (firstRun(pkg) == null) e.putString("first_$pkg", t)
        e.putString("last_$pkg", t).apply()
    }

    fun resetDays(pkg: String) {
        p.edit().remove("first_$pkg").remove("days_$pkg").remove("last_$pkg").apply()
    }

    // ---------- 시작 전 누르기 ----------

    fun tapsOn(pkg: String): Boolean = p.getBoolean("tapson_$pkg", false)
    fun setTapsOn(pkg: String, on: Boolean) { p.edit().putBoolean("tapson_$pkg", on).apply() }

    fun taps(pkg: String): List<Tap> {
        val s = p.getString("taps_$pkg", "") ?: ""
        if (s.isBlank()) return emptyList()
        return s.split(";").mapNotNull { part ->
            val a = part.split(",")
            if (a.size != 3) null else try {
                Tap(a[0].toFloat(), a[1].toFloat(), a[2].toLong())
            } catch (_: Exception) { null }
        }
    }

    fun setTaps(pkg: String, list: List<Tap>) {
        p.edit().putString("taps_$pkg", list.joinToString(";") { "${it.x},${it.y},${it.delay}" }).apply()
    }

    // ---------- 전체 ----------

    var lastAllRun: String?
        get() = p.getString("last_all", null)
        set(v) { p.edit().putString("last_all", v).apply() }

    /** true = 최신 설치순, false = 이름순 */
    var sortRecent: Boolean
        get() = p.getBoolean("sort_recent", true)
        set(v) { p.edit().putBoolean("sort_recent", v).apply() }

    /** 시작 팁 창 '더 이상 보지 않기' */
    var tipsHidden: Boolean
        get() = p.getBoolean("tips_hidden", false)
        set(v) { p.edit().putBoolean("tips_hidden", v).apply() }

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
