package com.jace.testerlauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {

    data class AppItem(val pkg: String, val label: String, val info: ResolveInfo, val installed: Long)

    private lateinit var store: Store
    private val sel = HashSet<String>()
    private var all: List<AppItem> = emptyList()
    private var shown: List<AppItem> = emptyList()
    private val icons = HashMap<String, Drawable>()

    private lateinit var adapter: AppAdapter
    private lateinit var statusText: TextView
    private lateinit var permNotif: Button
    private lateinit var permOverlay: Button
    private lateinit var permTap: Button
    private lateinit var timeBtn: Button
    private lateinit var runBtn: Button
    private lateinit var search: EditText
    private lateinit var onlySelected: CheckBox
    private lateinit var sortBtn: Button
    private val dateFmt = java.text.SimpleDateFormat("M/d", Locale.KOREA)

    private var pendingRun = false
    private var pendingSettingsPkg: String? = null
    private var openDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        sel.addAll(store.selected)
        Notifs.ensureChannels(this)
        buildUi()
        loadApps()
        Scheduler.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && !notifGranted()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val i = intent
        val special = i?.action == ACTION_RUN_NOW || i?.hasExtra(EXTRA_DONE) == true || i?.hasExtra(EXTRA_RECORDED_PKG) == true
        handleIntent(intent)
        if (savedInstanceState == null && !special && !store.tipsHidden) showTips()
    }

    /** 실행 시 뜨는 사용 팁 (더 이상 보지 않기 가능) */
    private fun showTips() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }
        body.addView(TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#202124"))
            setLineSpacing(0f, 1.25f)
            text = "• 누를 곳을 기록하기 전에, 최근 앱 목록에서 그 앱을 밀어서 닫아 두세요. 그래야 첫 화면부터 기록돼요.\n\n" +
                "• 앱이 이미 켜진 채로 남아 있으면 시작 화면 대신 하던 화면이 떠서, 기록한 위치가 엉뚱한 곳을 누를 수 있어요.\n\n" +
                "• 그럴 땐 그 앱의 첫 번째 누르기 간격을 조금 늘리고, 구매 버튼 근처처럼 위험한 위치는 기록하지 마세요."
        })
        val never = CheckBox(this).apply {
            text = "더 이상 보지 않기"
            textSize = 14f
            isChecked = store.tipsHidden
            setPadding(0, dp(8), 0, dp(4))
        }
        body.addView(never)
        AlertDialog.Builder(this)
            .setTitle("사용 팁")
            .setView(body)
            .setPositiveButton("확인") { _, _ -> store.tipsHidden = never.isChecked }
            .setOnCancelListener { store.tipsHidden = never.isChecked }
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshHeader()
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
        if (pendingRun && Settings.canDrawOverlays(this)) {
            pendingRun = false
            startRun()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshHeader()
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == ACTION_RUN_NOW) {
            i.action = null
            startRun()
        }
        if (i.hasExtra(EXTRA_DONE)) {
            val n = i.getIntExtra(EXTRA_DONE, 0)
            val stopped = i.getBooleanExtra(EXTRA_STOPPED, false)
            i.removeExtra(EXTRA_DONE)
            toast(if (stopped) "중지했어요 (${n}개 실행됨)" else "완료! 앱 ${n}개를 실행했어요")
        }
        val recPkg = i.getStringExtra(EXTRA_RECORDED_PKG)
        if (recPkg != null) {
            val n = i.getIntExtra(EXTRA_RECORDED_COUNT, 0)
            i.removeExtra(EXTRA_RECORDED_PKG)
            toast(if (n > 0) "누를 곳 ${n}번을 저장했어요" else "누를 곳 없이 저장했어요")
            val item = all.firstOrNull { it.pkg == recPkg }
            if (item != null) showAppSettings(item) else pendingSettingsPkg = recPkg
        }
    }

    // ---------- 실행 ----------

    private fun labelOf(pkg: String): String = all.firstOrNull { it.pkg == pkg }?.label ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun startRun() {
        val list = sel.filter { packageManager.getLaunchIntentForPackage(it) != null }
        if (list.isEmpty()) {
            toast("먼저 실행할 앱을 체크해 주세요")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("권한이 하나 필요해요")
                .setMessage("다른 앱을 차례로 열려면 '다른 앱 위에 표시' 권한이 필요합니다.\n\n설정에서 '테스트앱 실행기'를 허용하고 돌아오면 바로 시작해요.")
                .setPositiveButton("설정 열기") { _, _ -> pendingRun = true; openOverlaySettings() }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        val needTap = list.any { store.tapsOn(it) && store.taps(it).isNotEmpty() }
        if (needTap && TapService.instance == null) {
            AlertDialog.Builder(this)
                .setTitle("자동 탭이 꺼져 있어요")
                .setMessage("시작 전 누를 곳을 기록한 앱이 있지만 접근성 권한이 꺼져 있어서 누르지 못해요.\n\n그대로 실행할까요?")
                .setPositiveButton("그냥 실행") { _, _ -> launchService(list) }
                .setNeutralButton("권한 켜기") { _, _ -> showTapHelp() }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        launchService(list)
    }

    private fun launchService(list: List<String>) {
        val ordered = ArrayList(list.sortedBy { labelOf(it).lowercase() })
        getSystemService(NotificationManager::class.java).cancel(Notifs.ID_DAILY)
        startForegroundService(
            Intent(this, LauncherService::class.java)
                .putStringArrayListExtra(LauncherService.EXTRA_PACKAGES, ordered)
        )
    }

    // ---------- 권한 ----------

    private fun notifGranted(): Boolean {
        val perm = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return perm && getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    private fun requestNotif() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else if (!notifGranted()) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    private fun showTapHelp() {
        AlertDialog.Builder(this)
            .setTitle("자동 탭 켜기 (접근성)")
            .setMessage(
                "시작 버튼 등을 대신 누르려면 접근성 권한이 필요해요. 화면 내용은 읽지 않고, 기록한 위치만 눌러요.\n\n" +
                    "1. '접근성 설정 열기' → 설치된 앱(또는 설치된 서비스) → '테스트앱 실행기 자동 탭' 켜기\n\n" +
                    "2. 회색으로 막혀서 안 켜지면: '앱 정보 열기' → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 1번을 다시 하세요."
            )
            .setPositiveButton("접근성 설정 열기") { _, _ ->
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            }
            .setNeutralButton("앱 정보 열기") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    // ---------- 화면 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun updateSortText() {
        sortBtn.text = if (store.sortRecent) "최신 설치순 ▾" else "이름순 ▾"
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "테스트앱 실행기"
            textSize = 22f
            setTextColor(Color.parseColor("#202124"))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(TextView(this).apply {
            text = "사용 팁"
            textSize = 13f
            setTextColor(Color.parseColor("#1A73E8"))
            setPadding(dp(10), dp(6), 0, dp(6))
            setOnClickListener { showTips() }
        })
        root.addView(titleRow)
        statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(statusText)

        val permRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        permNotif = Button(this).apply { textSize = 12f; setOnClickListener { requestNotif() } }
        permOverlay = Button(this).apply { textSize = 12f; setOnClickListener { openOverlaySettings() } }
        permTap = Button(this).apply { textSize = 12f; setOnClickListener { showTapHelp() } }
        for (b in listOf(permNotif, permOverlay, permTap)) {
            permRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(permRow)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val alarmSwitch = Switch(this).apply {
            text = "매일 알림"
            textSize = 15f
            isChecked = store.alarmEnabled
            setOnCheckedChangeListener { _, c ->
                store.alarmEnabled = c
                Scheduler.schedule(this@MainActivity)
                refreshHeader()
            }
        }
        timeBtn = Button(this).apply { setOnClickListener { pickTime() } }
        timeRow.addView(alarmSwitch, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(timeBtn)
        root.addView(timeRow)

        runBtn = Button(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A73E8"))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { startRun() }
        }
        root.addView(runBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
            topMargin = dp(8); bottomMargin = dp(8)
        })

        search = EditText(this).apply {
            hint = "앱 이름 검색"
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { applyFilter() }
            })
        }
        root.addView(search)

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        onlySelected = CheckBox(this).apply {
            text = "체크한 앱만 보기"
            textSize = 13f
            setOnCheckedChangeListener { _, _ -> applyFilter() }
        }
        sortBtn = Button(this).apply {
            textSize = 13f
            setOnClickListener {
                store.sortRecent = !store.sortRecent
                updateSortText()
                applyFilter()
            }
        }
        updateSortText()
        filterRow.addView(onlySelected, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        filterRow.addView(sortBtn)
        root.addView(filterRow)
        root.addView(TextView(this).apply {
            text = "줄을 누르면 체크 · 오른쪽 '설정'에서 시간·누를 곳·일수 관리"
            textSize = 11f
            setPadding(0, 0, 0, dp(4))
        })

        val list = ListView(this)
        adapter = AppAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> toggle(shown[pos]) }
        list.setOnItemLongClickListener { _, _, pos, _ -> showAppSettings(shown[pos]); true }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        refreshHeader()
    }

    private fun refreshHeader() {
        if (!::statusText.isInitialized) return
        permNotif.text = if (notifGranted()) "알림 ✓" else "알림 켜기"
        permOverlay.text = if (Settings.canDrawOverlays(this)) "화면 위 ✓" else "화면 위 켜기"
        permTap.text = if (TapService.instance != null) "자동 탭 ✓" else "자동 탭 켜기"

        val h = store.alarmHour
        val m = store.alarmMinute
        val ampm = if (h < 12) "오전" else "오후"
        val h12 = if (h % 12 == 0) 12 else h % 12
        timeBtn.text = String.format(Locale.KOREA, "%s %d:%02d", ampm, h12, m)
        timeBtn.isEnabled = store.alarmEnabled

        runBtn.text = "지금 순서대로 실행 (${sel.size}개)"

        val today = if (store.lastAllRun == Store.today()) "오늘 실행 완료 ✓" else "오늘 아직 실행 안 함"
        val next = if (store.alarmEnabled)
            "다음 알림 " + Scheduler.nextTime(store).format(DateTimeFormatter.ofPattern("M/d a h:mm", Locale.KOREA))
        else "매일 알림 꺼짐"
        statusText.text = "$today  ·  $next"
    }

    private fun pickTime() {
        TimePickerDialog(this, { _, h, m ->
            store.alarmHour = h
            store.alarmMinute = m
            Scheduler.schedule(this)
            refreshHeader()
        }, store.alarmHour, store.alarmMinute, false).show()
    }

    /** 숫자 고르기 공통 창 */
    private fun pickValue(title: String, labels: List<String>, current: Int, onPick: (Int) -> Unit) {
        val picker = NumberPicker(this).apply {
            minValue = 0
            maxValue = labels.size - 1
            displayedValues = labels.toTypedArray()
            value = current.coerceIn(0, labels.size - 1)
            wrapSelectorWheel = false
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(picker)
            .setPositiveButton("저장") { _, _ -> onPick(picker.value) }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---------- 앱별 설정 ----------

    private fun fmtSec(ms: Long): String = String.format(Locale.KOREA, "%.1f초", ms / 1000.0)

    private fun showAppSettings(item: AppItem) {
        openDialog?.dismiss()
        val pkg = item.pkg
        val reopen = { showAppSettings(item) }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        fun section(t: String) = body.addView(TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(Color.parseColor("#1A73E8"))
            setPadding(0, dp(14), 0, dp(4))
        })
        fun line(t: String, size: Float = 15f) = TextView(this).apply {
            text = t
            textSize = size
            setTextColor(Color.parseColor("#202124"))
            setPadding(0, dp(4), 0, dp(4))
        }
        fun smallBtn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            textSize = 13f
            setOnClickListener { onClick() }
        }

        // 1) 며칠째
        section("테스트 일수")
        val day = store.dayNumber(pkg)
        val runDays = store.runDays(pkg)
        val dayText = if (day == null) "아직 실행 기록 없음" else {
            val missed = (day - runDays).coerceAtLeast(0)
            "오늘 ${day}일째 · 실행한 날 ${runDays}일" +
                (if (missed > 0) " · 빠진 날 ${missed}일" else "") +
                "\n시작일 ${store.firstRun(pkg)?.substring(5)?.replace('-', '/')}"
        }
        body.addView(line(dayText))
        body.addView(smallBtn("일수 초기화") {
            AlertDialog.Builder(this)
                .setMessage("${item.label}의 일수를 처음부터 다시 셀까요?\n(다음 실행하는 날이 1일째가 돼요)")
                .setPositiveButton("초기화") { _, _ ->
                    store.resetDays(pkg)
                    adapter.notifyDataSetChanged()
                    reopen()
                }
                .setNegativeButton("취소", null)
                .show()
        })

        // 2) 실행 시간
        section("실행 시간")
        val secValues = (1..36).map { it * 5 }
        val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        secRow.addView(line("다음 앱으로 넘어가기까지 ${store.seconds(pkg)}초"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        secRow.addView(smallBtn("변경") {
            pickValue("${item.label} 실행 시간", secValues.map { "${it}초" },
                secValues.indexOfFirst { it >= store.seconds(pkg) }.coerceAtLeast(0)) { idx ->
                store.setSeconds(pkg, secValues[idx])
                adapter.notifyDataSetChanged()
                reopen()
            }
        })
        body.addView(secRow)

        // 3) 시작 전 누르기
        section("시작 전 눌러야 할 곳")
        val taps = store.taps(pkg)
        val sw = Switch(this).apply {
            text = "누를 곳 있음"
            textSize = 15f
            isChecked = store.tapsOn(pkg)
            setOnCheckedChangeListener { _, c ->
                store.setTapsOn(pkg, c)
                adapter.notifyDataSetChanged()
                if (c && store.taps(pkg).isEmpty()) {
                    toast("'기록하기'로 누를 곳을 정해 주세요")
                }
            }
        }
        body.addView(sw)

        if (taps.isEmpty()) {
            body.addView(line("기록된 위치 없음", 13f))
        } else {
            val total = taps.sumOf { it.delay }
            body.addView(line("총 ${taps.size}번 · 실행 후 약 ${fmtSec(total)}에 끝남", 13f))
            val delayValues = (1..60).map { it * 500L }  // 0.5초 ~ 30초
            taps.forEachIndexed { i, t ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val what = if (i == 0) "앱 실행 후" else "${i}번째 누른 뒤"
                val pos = "위치 ${(t.x * 100).toInt()}%, ${(t.y * 100).toInt()}%"
                r.addView(line("${i + 1}번째 · $what ${fmtSec(t.delay)}\n$pos", 13f),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(smallBtn("간격") {
                    pickValue("${i + 1}번째 누르기 전 기다릴 시간", delayValues.map { fmtSec(it) },
                        delayValues.indexOfFirst { it >= t.delay }.let { if (it < 0) delayValues.size - 1 else it }) { idx ->
                        val list = store.taps(pkg).toMutableList()
                        if (i < list.size) {
                            list[i] = list[i].copy(delay = delayValues[idx])
                            store.setTaps(pkg, list)
                        }
                        reopen()
                    }
                })
                r.addView(smallBtn("삭제") {
                    val list = store.taps(pkg).toMutableList()
                    if (i < list.size) list.removeAt(i)
                    store.setTaps(pkg, list)
                    if (list.isEmpty()) store.setTapsOn(pkg, false)
                    adapter.notifyDataSetChanged()
                    reopen()
                })
                body.addView(r)
            }
        }

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(smallBtn(if (taps.isEmpty()) "기록하기" else "다시 기록") { startRecording(item) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (taps.isNotEmpty()) {
            actRow.addView(smallBtn("전부 지우기") {
                store.setTaps(pkg, emptyList())
                store.setTapsOn(pkg, false)
                adapter.notifyDataSetChanged()
                reopen()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        body.addView(actRow)
        body.addView(line("기록 전에 최근 앱 목록에서 이 앱을 밀어서 닫아 두면 처음 화면부터 기록돼요.", 12f))

        val scroll = ScrollView(this).apply { addView(body) }
        openDialog = AlertDialog.Builder(this)
            .setTitle(item.label)
            .setView(scroll)
            .setPositiveButton("닫기", null)
            .show()
    }

    private fun startRecording(item: AppItem) {
        val svc = TapService.instance
        if (svc == null) {
            showTapHelp()
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(item.pkg)
        if (launch == null) {
            toast("이 앱을 열 수 없어요")
            return
        }
        openDialog?.dismiss()
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        startActivity(launch)
        svc.startRecording(item.pkg, item.label)
    }

    private fun toggle(item: AppItem) {
        if (!sel.remove(item.pkg)) sel.add(item.pkg)
        store.selected = sel
        adapter.notifyDataSetChanged()
        refreshHeader()
    }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val ris = pm.queryIntentActivities(intent, 0)
            val items = ris
                .filter { it.activityInfo.packageName != packageName }
                .distinctBy { it.activityInfo.packageName }
                .map {
                    val pkg = it.activityInfo.packageName
                    val installed = try { pm.getPackageInfo(pkg, 0).firstInstallTime } catch (_: Exception) { 0L }
                    AppItem(pkg, it.loadLabel(pm).toString(), it, installed)
                }
            runOnUiThread {
                all = items
                applyFilter()
                pendingSettingsPkg?.let { p ->
                    pendingSettingsPkg = null
                    all.firstOrNull { it.pkg == p }?.let { showAppSettings(it) }
                }
            }
        }.start()
    }

    private fun applyFilter() {
        val q = search.text.toString().trim().lowercase()
        val filtered = all
            .filter { (!onlySelected.isChecked || it.pkg in sel) && (q.isEmpty() || it.label.lowercase().contains(q)) }
        shown = if (store.sortRecent) {
            filtered.sortedByDescending { it.installed }
        } else {
            filtered.sortedWith(compareByDescending<AppItem> { it.pkg in sel }.thenBy { it.label.lowercase() })
        }
        adapter.notifyDataSetChanged()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------- 목록 ----------

    inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        private fun makeRow(): LinearLayout {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(ImageView(this@MainActivity), LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
            val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this@MainActivity).apply { textSize = 15f; setTextColor(Color.parseColor("#202124")) })
            texts.addView(TextView(this@MainActivity).apply { textSize = 12f })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this@MainActivity).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#1A73E8"))
                setPadding(dp(8), dp(8), dp(8), dp(8))
            })
            row.addView(CheckBox(this@MainActivity).apply {
                isFocusable = false
                isClickable = false
            })
            return row
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = (convertView as? LinearLayout) ?: makeRow()
            val item = shown[position]
            val icon = row.getChildAt(0) as ImageView
            val texts = row.getChildAt(1) as LinearLayout
            val name = texts.getChildAt(0) as TextView
            val sub = texts.getChildAt(1) as TextView
            val set = row.getChildAt(2) as TextView
            val cb = row.getChildAt(3) as CheckBox

            icon.setImageDrawable(icons.getOrPut(item.pkg) { item.info.loadIcon(packageManager) })

            val day = store.dayNumber(item.pkg)
            name.text = if (day != null) "${item.label}  ·  ${day}일째" else item.label

            val last = store.lastRun(item.pkg)
            val parts = ArrayList<String>()
            if (item.installed > 0) parts.add("설치 " + dateFmt.format(java.util.Date(item.installed)))
            when {
                last == null -> parts.add("실행 기록 없음")
                last == Store.today() -> parts.add("실행 ${store.runDays(item.pkg)}일 · 오늘 ✓")
                else -> parts.add("실행 ${store.runDays(item.pkg)}일 · 마지막 " + last.substring(5).replace('-', '/'))
            }
            sub.text = parts.joinToString(" · ")
            sub.setTextColor(Color.parseColor(if (last == Store.today()) "#188038" else "#5F6368"))

            val checked = item.pkg in sel
            val tapCount = if (store.tapsOn(item.pkg)) store.taps(item.pkg).size else 0
            set.text = "${store.seconds(item.pkg)}초" + (if (tapCount > 0) "\n탭 ${tapCount}번" else "") + "\n설정"
            set.visibility = if (checked) View.VISIBLE else View.INVISIBLE
            set.setOnClickListener { showAppSettings(item) }
            cb.isChecked = checked
            return row
        }
    }

    companion object {
        const val ACTION_RUN_NOW = "com.jace.testerlauncher.RUN_NOW"
        const val EXTRA_DONE = "done"
        const val EXTRA_STOPPED = "stopped"
        const val EXTRA_RECORDED_PKG = "recorded_pkg"
        const val EXTRA_RECORDED_COUNT = "recorded_count"
    }
}
