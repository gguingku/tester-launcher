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

    /** 구글 비공개 테스트 옵트인 날짜 (yyyy-MM-dd) */
    fun optinDate(pkg: String): String? = p.getString("optin_$pkg", null)
    fun setOptinDate(pkg: String, d: String?) {
        if (d == null) p.edit().remove("optin_$pkg").apply() else p.edit().putString("optin_$pkg", d).apply()
    }

    /** 14일째가 되는 날 (옵트인 날짜 기준) */
    fun day14(pkg: String): LocalDate? = optinDate(pkg)?.let {
        try { LocalDate.parse(it).plusDays(13) } catch (_: Exception) { null }
    }

    /** 옵트인 날짜(없으면 첫 실행일)를 1일째로 센 오늘 날짜 번호. 둘 다 없으면 null */
    fun dayNumber(pkg: String): Int? = (optinDate(pkg) ?: firstRun(pkg))?.let {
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

    // ---------- 출시 확인 ----------

    /** 공개된 것을 처음 확인한 날 (yyyy-MM-dd). 아직이면 null */
    fun releasedDate(pkg: String): String? = p.getString("rel_$pkg", null)
    fun setReleased(pkg: String, d: String?) {
        if (d == null) p.edit().remove("rel_$pkg").apply() else p.edit().putString("rel_$pkg", d).apply()
    }

    /** 출시 확인된 앱 전부: (패키지, 확인한 날), 최근 순 */
    fun releasedList(): List<Pair<String, String>> =
        p.all.entries
            .filter { it.key.startsWith("rel_") && it.value is String && !isReleaseHidden(it.key.removePrefix("rel_")) }
            .map { Pair(it.key.removePrefix("rel_"), it.value as String) }
            .sortedByDescending { it.second }

    /** 출시 목록에서 '빼기'한 앱: 목록에서 숨기고 다시 검사하지 않음 (출시 기록은 유지) */
    fun isReleaseHidden(pkg: String): Boolean = p.getBoolean("relhide_$pkg", false)
    fun hideRelease(pkg: String) { p.edit().putBoolean("relhide_$pkg", true).apply() }

    var lastReleaseCheck: String?
        get() = p.getString("relcheck_day", null)
        set(v) { p.edit().putString("relcheck_day", v).apply() }

    // ---------- 오늘 실행 결과 ----------
    // ok = 열림, nointent = 열 수 없는 앱, removed = 삭제된 앱, error = 열기 실패, stopped = 정지로 차례가 안 옴

    fun setResult(pkg: String, code: String) {
        p.edit().putString("res_$pkg", today() + "|" + code).apply()
    }

    /** 오늘 기록된 결과. 오늘 기록이 없으면 null */
    fun todayResult(pkg: String): String? {
        val s = p.getString("res_$pkg", null) ?: return null
        val a = s.split("|", limit = 2)
        return if (a.size == 2 && a[0] == today()) a[1] else null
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

    /**
     * 녹화한 동작 하나. delay = 앞 동작이 끝난 뒤(첫 동작은 앱 실행 후) 기다린 ms,
     * duration = 손가락을 대고 있던 ms, pts = 지나간 위치들(화면 비율 0~1)
     */
    data class Gesture(val delay: Long, val duration: Long, val pts: List<Pair<Float, Float>>) {
        val kind: String
            get() {
                val (x0, y0) = pts.first()
                val far = pts.any { (x, y) -> Math.abs(x - x0) > 0.03f || Math.abs(y - y0) > 0.03f }
                return when {
                    far -> tr("밀기", "Swipe")
                    duration >= 500 -> tr("길게 누르기", "Long press")
                    else -> tr("탭", "Tap")
                }
            }
    }

    fun gestures(pkg: String): List<Gesture> {
        val s = p.getString("gest_$pkg", null)
            ?: return taps(pkg).map { Gesture(it.delay, 60, listOf(Pair(it.x, it.y))) }
        if (s.isBlank()) return emptyList()
        return s.split(";").mapNotNull { g ->
            val a = g.split("|")
            if (a.size != 3) null else try {
                val pts = a[2].split(",").map {
                    val xy = it.split(":")
                    Pair(xy[0].toFloat(), xy[1].toFloat())
                }
                if (pts.isEmpty()) null else Gesture(a[0].toLong(), a[1].toLong(), pts)
            } catch (_: Exception) { null }
        }
    }

    fun setGestures(pkg: String, list: List<Gesture>) {
        p.edit().putString("gest_$pkg", list.joinToString(";") { g ->
            "${g.delay}|${g.duration}|" + g.pts.joinToString(",") { "${it.first}:${it.second}" }
        }).apply()
    }

    /** 녹화 시작부터 종료까지 걸린 시간(ms) = 그 앱에 머무를 시간 */
    fun recLength(pkg: String): Long = p.getLong("reclen_$pkg", 0L)
    fun setRecLength(pkg: String, ms: Long) { p.edit().putLong("reclen_$pkg", ms).apply() }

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
