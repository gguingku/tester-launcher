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
    private lateinit var retryBtn: Button
    private lateinit var releaseBtn: Button

    // 삭제 모드
    private var deleteMode = false
    private val delSel = HashSet<String>()
    private lateinit var deleteBar: LinearLayout
    private lateinit var delCountText: TextView
    private lateinit var delGoBtn: Button
    private val uninstallQueue = ArrayList<String>()
    private var pendingUninstall: String? = null
    private var uninstalledCount = 0
    /** 앱 목록을 읽기 전에 공유받은 그림 (목록을 다 읽은 뒤 처리) */
    private var pendingImages: List<Uri>? = null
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
        ReleaseChecker.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && !notifGranted()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val i = intent
        val special = i?.action == Intent.ACTION_SEND || i?.action == Intent.ACTION_SEND_MULTIPLE || i?.action == ACTION_RUN_NOW || i?.action == ACTION_SHOW_RELEASED || i?.hasExtra(EXTRA_DONE) == true || i?.hasExtra(EXTRA_RECORDED_PKG) == true || i?.hasExtra(EXTRA_PREVIEW_PKG) == true
        handleIntent(intent)
        if (savedInstanceState == null && !special && !store.tipsHidden) showTips()
    }

    /** 실행 시 뜨는 사용 팁 (더 이상 보지 않기 가능) */
    private fun basicTips(): String =
        tr("• 테스트 중인 앱마다 '설정'에서 옵트인 날짜를 넣어 두면, 며칠째인지와 14일째 되는 날을 알려 줘요.\n\n",
            "• Set each test app's opt-in date in 'Settings' to see which day you're on and when you reach day 14.\n\n") +
            tr("• 테스트가 끝날 때까지 앱을 지우거나 테스트에서 나가지 마세요. 중간에 나가면 개발자의 14일이 처음부터 다시 시작돼요.\n\n",
                "• Don't uninstall or leave a test until it ends. If you leave, the developer's 14 days start over.\n\n") +
            tr("• 열어 둔 김에 한두 번 눌러 보고, 플레이 스토어 앱 페이지에 짧은 피드백을 남겨 주면 개발자에게 가장 큰 도움이 돼요.",
                "• While the app is open, try a feature or two, and leave short feedback on its Play Store page. That helps the developer most.")

    private fun showTips() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }
        body.addView(TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#202124"))
            setLineSpacing(0f, 1.25f)
            text = if (!BuildConfig.HAS_TAP) basicTips() else tr("• 동작을 녹화하기 전에, 최근 앱 목록에서 그 앱을 밀어서 닫아 두세요. 그래야 첫 화면부터 녹화돼요.\n\n", "• Before recording, swipe the app away from Recent apps so the recording starts from its first screen.\n\n") +
                tr("• 앱이 이미 켜진 채로 남아 있으면 시작 화면 대신 하던 화면이 떠서, 녹화한 동작이 엉뚱한 곳을 누를 수 있어요.\n\n", "• If the app is still open in the background, it may resume where you left off instead of the start screen, and the recorded actions could tap the wrong place.\n\n") +
                tr("• 그럴 땐 첫 동작의 간격을 조금 늘리고, 구매 버튼 근처처럼 위험한 곳은 녹화하지 마세요. 저장 뒤엔 '▶ 재생'으로 꼭 확인해 보세요.", "• If that happens, make the first delay a little longer, and don't record taps near risky spots such as purchase buttons. After saving, check it with '▶ Play'.")
        })
        val never = CheckBox(this).apply {
            text = tr("더 이상 보지 않기", "Don't show again")
            textSize = 14f
            isChecked = store.tipsHidden
            setPadding(0, dp(8), 0, dp(4))
        }
        body.addView(never)
        AlertDialog.Builder(this)
            .setTitle(tr("사용 팁", "Tips"))
            .setView(body)
            .setPositiveButton(tr("확인", "OK")) { _, _ -> store.tipsHidden = never.isChecked }
            .setOnCancelListener { store.tipsHidden = never.isChecked }
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    // ---------- 설치된 앱 목록 새로고침 ----------
    // 이 화면은 자동 실행이 끝날 때 새로 만들어지지 않고 그대로 다시 쓰이므로,
    // 돌아올 때마다 목록을 다시 읽고, 열려 있는 동안 설치·삭제되면 바로 반영한다.

    private var resumedOnce = false

    private val pkgReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            loadApps()
        }
    }

    override fun onStart() {
        super.onStart()
        val f = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(pkgReceiver, f, RECEIVER_NOT_EXPORTED)
            else registerReceiver(pkgReceiver, f)
        } catch (_: Exception) {
        }
    }

    override fun onStop() {
        try { unregisterReceiver(pkgReceiver) } catch (_: Exception) {}
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce) loadApps() else resumedOnce = true
        refreshHeader()
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
        if (pendingRun && Settings.canDrawOverlays(this)) {
            pendingRun = false
            startRun()
        }
        // 자동 실행 중에 이 화면을 열면: 바로 일시정지하고 정지/계속을 묻는다
        if (LauncherService.active) {
            sendToRunner(LauncherService.ACTION_PAUSE)
            showRunningDialog()
        }
    }

    private var runningDialog: AlertDialog? = null

    private fun sendToRunner(action: String, bringBack: Boolean = true) {
        try {
            startService(
                Intent(this, LauncherService::class.java)
                    .setAction(action)
                    .putExtra(LauncherService.EXTRA_BRING_BACK, bringBack)
            )
        } catch (_: Exception) {
        }
    }

    private fun stopRunner() {
        runningDialog?.dismiss()
        sendToRunner(LauncherService.ACTION_STOP, bringBack = false)
        toast(tr("자동 실행을 정지했어요", "Stopped"))
        runBtn.postDelayed({ refreshHeader() }, 300)
    }

    private fun showRunningDialog() {
        if (runningDialog?.isShowing == true) return
        runningDialog = AlertDialog.Builder(this)
            .setTitle(tr("자동 실행 일시정지", "Auto-run paused"))
            .setMessage(tr("실행기 화면을 열어서 잠시 멈췄어요.\n정지할까요, 다음 앱부터 계속할까요?",
                "Paused because you opened the launcher.\nStop, or continue from the next app?"))
            .setCancelable(false)
            .setPositiveButton(tr("■ 정지", "■ Stop")) { _, _ -> stopRunner() }
            .setNegativeButton(tr("계속 실행", "Continue")) { _, _ -> sendToRunner(LauncherService.ACTION_RESUME) }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshHeader()
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = ArrayList<Uri>()
            uris.addAll(sharedImages(i))
            i.action = null
            if (uris.isNotEmpty()) {
                if (all.isEmpty()) pendingImages = uris else processImages(uris)
            }
        }
        if (i.action == ACTION_SHOW_RELEASED) {
            i.action = null
            showReleasedDialog()
        }
        if (i.action == ACTION_RUN_NOW) {
            i.action = null
            startRun()
        }
        if (i.hasExtra(EXTRA_DONE)) {
            val n = i.getIntExtra(EXTRA_DONE, 0)
            val stopped = i.getBooleanExtra(EXTRA_STOPPED, false)
            val skippedPkgs = i.getStringArrayListExtra(EXTRA_SKIPPED) ?: arrayListOf()
            i.removeExtra(EXTRA_DONE)
            i.removeExtra(EXTRA_SKIPPED)
            if (skippedPkgs.isEmpty()) {
                toast(if (stopped) tr("중지했어요 (${n}개 실행됨)", "Stopped (${n} opened)") else tr("완료! 앱 ${n}개를 실행했어요", "Done! Opened ${n} apps"))
            } else {
                showSkippedDialog(n, stopped, skippedPkgs)
            }
        }
        val recPkg = i.getStringExtra(EXTRA_RECORDED_PKG)
        if (recPkg != null) {
            val n = i.getIntExtra(EXTRA_RECORDED_COUNT, 0)
            i.removeExtra(EXTRA_RECORDED_PKG)
            toast(if (n > 0) tr("동작 ${n}개를 녹화했어요. '▶ 재생'으로 확인해 보세요", "Recorded ${n} actions. Check them with '▶ Play'") else tr("동작 없이 저장했어요", "Saved with no actions"))
            val item = all.firstOrNull { it.pkg == recPkg }
            if (item != null) showAppSettings(item) else pendingSettingsPkg = recPkg
        }
        val prevPkg = i.getStringExtra(EXTRA_PREVIEW_PKG)
        if (prevPkg != null) {
            i.removeExtra(EXTRA_PREVIEW_PKG)
            toast(tr("끝났어요. 오늘 실행으로 기록했어요 ✓", "Done. Counted as opened today ✓"))
            val item = all.firstOrNull { it.pkg == prevPkg }
            if (item != null) showAppSettings(item) else pendingSettingsPkg = prevPkg
        }
    }

    /** 오늘 결과 코드를 사람이 읽는 말로 (ok 이면 null) */
    private fun resultText(code: String?): String? = when (code) {
        null, "ok" -> null
        "nointent" -> tr("열 수 없는 앱 (실행 화면 없음)", "Can't open (no launch screen)")
        "removed" -> tr("삭제된 앱", "Uninstalled")
        "error" -> tr("열기 실패", "Failed to open")
        "stopped" -> tr("정지해서 차례가 안 옴", "Not reached (stopped)")
        else -> tr("실행 안 됨", "Not opened")
    }

    // ---------- 출시 확인 목록 ----------

    private var releaseDialog: AlertDialog? = null
    @Volatile private var releaseChecking = false

    /** 출시 확인 목록: 누르면 플레이 스토어에서 그 앱 페이지가 열린다 */
    private fun showReleasedDialog() {
        releaseDialog?.dismiss()
        val list = store.releasedList()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(6), dp(22), dp(6))
        }
        body.addView(TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#5F6368"))
            val last = store.lastReleaseCheck?.substring(5)?.replace('-', '/') ?: tr("아직 없음", "never")
            text = tr("체크한 앱의 플레이 스토어 페이지를 로그인 없이 하루 한 번 열어 봐요. 누구나 볼 수 있게 열리면 출시된 것으로 봐요.\n마지막 확인: $last",
                "Once a day, checked apps' Play Store pages are opened without signing in. If anyone can see the page, it counts as released.\nLast check: $last")
            setPadding(0, 0, 0, dp(8))
        })
        if (list.isEmpty()) {
            body.addView(TextView(this).apply {
                textSize = 15f
                text = tr("아직 출시된 앱이 없어요.", "No released apps yet.")
                setPadding(0, dp(8), 0, dp(8))
            })
        } else {
            for ((pkg, day) in list) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                row.addView(TextView(this).apply {
                    textSize = 15f
                    setTextColor(Color.parseColor("#1A73E8"))
                    text = "🚀 " + ReleaseChecker.label(this@MainActivity, pkg) +
                        tr("\n${day.substring(5).replace('-', '/')} 확인 · 눌러서 플레이 스토어 열기",
                            "\nFound ${day.substring(5).replace('-', '/')} · tap to open Play Store")
                    setOnClickListener { ReleaseChecker.openStore(this@MainActivity, pkg) }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                // 오른쪽 버튼 두 개: 빼기 / 지우고 빼기
                val btns = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                btns.addView(Button(this).apply {
                    text = tr("빼기", "Remove")
                    textSize = 12f
                    setOnClickListener {
                        store.hideRelease(pkg)
                        adapter.notifyDataSetChanged()
                        refreshHeader()
                        showReleasedDialog()
                    }
                })
                btns.addView(Button(this).apply {
                    text = tr("지우고 빼기", "Delete app")
                    textSize = 12f
                    setTextColor(Color.parseColor("#C5221F"))
                    setOnClickListener { uninstallReleased(pkg) }
                })
                row.addView(btns)
                body.addView(row)
            }
        }
        body.addView(TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#5F6368"))
            text = tr("공개 테스트로 바뀐 앱도 페이지가 열려서 출시로 보일 수 있어요. 스토어에서 '앞서 해 보기'나 '테스트 프로그램' 표시가 있는지 직접 확인해 주세요. '빼기'는 목록에서만 빼고 앱은 그대로 둬요. '지우고 빼기'는 앱을 삭제하고 목록에서도 빼요.",
                "Apps moved to open testing also show a public page. Check the store for 'Early access' or a testing program. 'Remove' hides it from this list and keeps the app. 'Delete app' uninstalls it and removes it from the list.")
            setPadding(0, dp(10), 0, 0)
        })
        releaseDialog = AlertDialog.Builder(this)
            .setTitle(tr("🚀 출시 확인 목록", "🚀 Released apps"))
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton(tr("닫기", "Close"), null)
            .setNeutralButton(tr("지금 확인", "Check now")) { _, _ -> checkReleasesNow() }
            .show()
    }

    /** 출시 목록에서 '지우고 빼기': 앱 삭제(안드로이드 확인창) 후 목록에서 뺀다 */
    private var pendingReleaseUninstall: String? = null

    private fun uninstallReleased(pkg: String) {
        if (!Launch.isInstalled(this, pkg)) {
            // 이미 지워진 앱이면 목록에서만 뺀다
            store.hideRelease(pkg)
            refreshHeader()
            showReleasedDialog()
            return
        }
        releaseDialog?.dismiss()
        pendingReleaseUninstall = pkg
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")), REQ_UNINSTALL_RELEASE)
        } catch (_: Exception) {
            pendingReleaseUninstall = null
            toast(tr("삭제 화면을 열 수 없어요", "Can't open the uninstall screen"))
        }
    }

    /** 지금 바로 출시 확인 */
    private fun checkReleasesNow() {
        if (releaseChecking) {
            toast(tr("확인 중이에요. 잠시만 기다려 주세요", "Already checking. Please wait"))
            return
        }
        val n = store.selected.count { store.releasedDate(it) == null }
        if (n == 0) {
            toast(tr("확인할 앱이 없어요 (체크한 앱이 모두 출시 확인됨)", "Nothing to check"))
            return
        }
        releaseChecking = true
        toast(tr("체크한 앱 ${n}개를 확인하고 있어요… (약 ${n}초)", "Checking ${n} apps… (about ${n}s)"))
        Thread {
            val found = try { ReleaseChecker.checkAll(applicationContext, notify = false) } catch (_: Exception) { emptyList() }
            runOnUiThread {
                releaseChecking = false
                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
                refreshHeader()
                if (found.isEmpty()) toast(tr("새로 출시된 앱은 없어요", "No new releases"))
                else {
                    toast(tr("🚀 새로 출시된 앱 ${found.size}개를 찾았어요", "🚀 Found ${found.size} new release(s)"))
                    showReleasedDialog()
                }
            }
        }.start()
    }

    /** 실행이 끝났을 때 건너뛴 앱이 있으면 목록과 이유를 보여 준다 */
    private fun showSkippedDialog(opened: Int, stopped: Boolean, pkgs: List<String>) {
        val lines = pkgs.joinToString("\n") { p ->
            "• ${labelOf(p)}: ${resultText(store.todayResult(p)) ?: tr("실행 안 됨", "Not opened")}"
        }
        val head = if (stopped) tr("중지했어요 (${opened}개 실행됨)", "Stopped (${opened} opened)")
        else tr("앱 ${opened}개를 실행했어요", "Opened ${opened} apps")
        AlertDialog.Builder(this)
            .setTitle(tr("${pkgs.size}개는 열지 못했어요", "Couldn't open ${pkgs.size}"))
            .setMessage(head + "\n\n" + lines + "\n\n" +
                tr("삭제된 앱은 체크를 풀어 주세요. 열 수 없는 앱은 폰 홈 화면에서 직접 한 번 열어 보세요.",
                    "Uncheck uninstalled apps. For apps that can't be opened, try opening them once from your home screen."))
            .setPositiveButton(tr("확인", "OK"), null)
            .setNeutralButton(tr("↻ 빠진 앱만 다시 실행", "↻ Retry missed")) { _, _ -> retryMissed() }
            .show()
    }

    // ---------- 실행 ----------

    private fun labelOf(pkg: String): String = all.firstOrNull { it.pkg == pkg }?.label ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    /** 체크한 앱 중 오늘 아직 안 열린 앱 (삭제된 앱 제외) */
    private fun missedToday(): List<String> =
        sel.filter { store.lastRun(it) != Store.today() && Launch.isInstalled(this, it) }

    /** 오늘 안 된 앱만 다시 실행 */
    private fun retryMissed() {
        val m = missedToday()
        if (m.isEmpty()) {
            toast(tr("오늘 체크한 앱은 모두 실행됐어요 ✓", "All checked apps were opened today ✓"))
            return
        }
        startRun(m)
    }

    private fun startRun(only: List<String>? = null) {
        // 예전에는 바로 열 방법을 못 찾은 앱을 여기서 조용히 뺐다 → '오늘 ✓'가 안 찍힌 원인.
        // 이제는 체크한 앱을 모두 넘기고, 못 연 앱은 실행 쪽에서 이유를 기록한다.
        val list = only ?: sel.toList()
        if (list.isEmpty()) {
            toast(tr("먼저 실행할 앱을 체크해 주세요", "Check the apps to open first"))
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle(tr("권한이 하나 필요해요", "One permission needed"))
                .setMessage(tr("다른 앱을 차례로 열려면 '다른 앱 위에 표시' 권한이 필요합니다.\n\n설정에서 '${getString(R.string.app_name)}'를 허용하고 돌아오면 바로 시작해요.", "To open other apps one after another, this app needs 'Display over other apps'.\n\nAllow it for ${getString(R.string.app_name)} in Settings, then come back and it will start."))
                .setPositiveButton(tr("설정 열기", "Open settings")) { _, _ -> pendingRun = true; openOverlaySettings() }
                .setNegativeButton(tr("취소", "Cancel"), null)
                .show()
            return
        }
        val needTap = list.any { store.tapsOn(it) && store.gestures(it).isNotEmpty() }
        if (BuildConfig.HAS_TAP && needTap && TapService.instance == null) {
            AlertDialog.Builder(this)
                .setTitle(tr("자동 탭이 꺼져 있어요", "Auto-tap is off"))
                .setMessage(tr("시작 전 누를 곳을 기록한 앱이 있지만 접근성 권한이 꺼져 있어서 누르지 못해요.\n\n그대로 실행할까요?", "Some apps have recorded actions, but the accessibility service is off, so they can't be replayed.\n\nOpen the apps anyway?"))
                .setPositiveButton(tr("그냥 실행", "Open anyway")) { _, _ -> launchService(list) }
                .setNeutralButton(tr("권한 켜기", "Turn on")) { _, _ -> showTapHelp() }
                .setNegativeButton(tr("취소", "Cancel"), null)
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
            .setTitle(tr("자동 탭 켜기 (접근성)", "Turn on auto-tap (accessibility)"))
            .setMessage(
                tr("시작 버튼 등을 대신 누르려면 접근성 권한이 필요해요. 화면 내용은 읽지 않고, 기록한 위치만 눌러요.\n\n", "To tap buttons for you, this app needs an accessibility service. It doesn't read screen content; it only replays the actions you recorded.\n\n") +
                    tr("1. '접근성 설정 열기' → 설치된 앱(또는 설치된 서비스) → '${getString(R.string.app_name)} 자동 탭' 켜기\n\n", "1. 'Open accessibility settings' → Installed apps (or Downloaded services) → turn on '${getString(R.string.app_name)} auto-tap'\n\n") +
                    tr("2. 회색으로 막혀서 안 켜지면: '앱 정보 열기' → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 1번을 다시 하세요.", "2. If it's greyed out: 'Open app info' → ⋮ at top right → 'Allow restricted settings', then repeat step 1.")
            )
            .setPositiveButton(tr("접근성 설정 열기", "Open accessibility settings")) { _, _ ->
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            }
            .setNeutralButton(tr("앱 정보 열기", "Open app info")) { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }
            .setNegativeButton(tr("닫기", "Close"), null)
            .show()
    }

    // ---------- 화면 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun updateSortText() {
        sortBtn.text = if (store.sortRecent) tr("최신 설치순 ▾", "Newest ▾") else tr("이름순 ▾", "A–Z ▾")
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
            // 안드로이드 15: 화면이 상태 표시줄·내비게이션 바 밑까지 그려지므로 그만큼 띄운다
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int
                val bottom: Int
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION")
                    top = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    bottom = insets.systemWindowInsetBottom
                }
                v.setPadding(dp(16), top + dp(12), dp(16), bottom)
                insets
            }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 22f
            setTextColor(Color.parseColor("#202124"))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(TextView(this).apply {
            text = tr("사용 팁", "Tips")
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
        if (!BuildConfig.HAS_TAP) permTap.visibility = View.GONE
        for (b in listOf(permNotif, permOverlay, permTap)) {
            permRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(permRow)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val alarmSwitch = Switch(this).apply {
            text = tr("매일 알림", "Daily reminder")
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
            setOnClickListener { if (LauncherService.active) stopRunner() else startRun() }
        }
        root.addView(runBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
            topMargin = dp(8); bottomMargin = dp(8)
        })
        retryBtn = Button(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#C5221F"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FCE8E6"))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { retryMissed() }
        }
        root.addView(retryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply {
            bottomMargin = dp(8)
        })
        releaseBtn = Button(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#3C4043"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F1F3F4"))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { showReleasedDialog() }
        }
        root.addView(releaseBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
            bottomMargin = dp(6)
        })

        search = EditText(this).apply {
            hint = tr("앱 이름 검색", "Search apps")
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
            text = tr("체크한 앱만 보기", "Checked only")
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
        filterRow.addView(Button(this).apply {
            text = tr("🗑 삭제", "🗑 Delete")
            textSize = 13f
            setOnClickListener { setDeleteMode(!deleteMode) }
        })
        filterRow.addView(sortBtn)
        root.addView(filterRow)
        root.addView(TextView(this).apply {
            text = if (BuildConfig.HAS_TAP)
                tr("줄을 누르면 체크 · ● 녹화: 그 앱 동작 녹화 · ▶ 재생: 녹화한 동작 확인 · 설정: 시간·옵트인 날짜·다시 녹화",
                    "Tap a row to check it · ● Rec: record actions · ▶ Play: replay them · Set: time, opt-in date, re-record")
            else tr("줄을 누르면 체크 · 오른쪽 '설정'에서 시간·옵트인 날짜 관리", "Tap a row to check it · Use 'Set' on the right for time and opt-in date")
            textSize = 11f
            setPadding(0, 0, 0, dp(4))
        })

        deleteBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FCE8E6"))
                cornerRadius = dp(10).toFloat()
            }
            visibility = View.GONE
        }
        val dTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        delCountText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#A50E0E"))
        }
        dTop.addView(delCountText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dTop.addView(Button(this).apply {
            text = tr("끝내기", "Done")
            textSize = 12f
            setOnClickListener { setDeleteMode(false) }
        })
        deleteBar.addView(dTop)
        fun smallRow(vararg b: Pair<String, () -> Unit>) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            for ((t, f) in b) addView(Button(this@MainActivity).apply {
                text = t
                textSize = 12f
                setOnClickListener { f() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        deleteBar.addView(smallRow(
            tr("🖼 그림으로 선택", "🖼 Pick from image") to { pickImages() },
            tr("선택 해제", "Clear") to { delSel.clear(); updateDeleteBar(); adapter.notifyDataSetChanged() }
        ))
        deleteBar.addView(smallRow(
            tr("14일 채운 앱", "14-day done") to { selectDone14() },
            tr("출시된 앱", "Released") to { selectReleased() }
        ))
        delGoBtn = Button(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D93025"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { confirmUninstall() }
        }
        deleteBar.addView(delGoBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(6) })
        root.addView(deleteBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        val list = ListView(this)
        adapter = AppAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            if (deleteMode) {
                val p = shown[pos].pkg
                if (!delSel.remove(p)) delSel.add(p)
                updateDeleteBar()
                adapter.notifyDataSetChanged()
            } else toggle(shown[pos])
        }
        list.setOnItemLongClickListener { _, _, pos, _ -> showAppSettings(shown[pos]); true }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        // 밝은 배경이므로 상태 표시줄 아이콘을 어둡게
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        refreshHeader()
    }

    private fun refreshHeader() {
        if (!::statusText.isInitialized) return
        permNotif.text = if (notifGranted()) tr("알림 ✓", "Alerts ✓") else tr("알림 켜기", "Alerts off")
        permOverlay.text = if (Settings.canDrawOverlays(this)) tr("화면 위 ✓", "Overlay ✓") else tr("화면 위 켜기", "Overlay off")
        permTap.text = if (TapService.instance != null) tr("자동 탭 ✓", "Auto-tap ✓") else tr("자동 탭 켜기", "Auto-tap off")

        val h = store.alarmHour
        val m = store.alarmMinute
        val ampm = if (h < 12) tr("오전", "AM") else tr("오후", "PM")
        val h12 = if (h % 12 == 0) 12 else h % 12
        timeBtn.text = if (L.ko) String.format(Locale.KOREA, "%s %d:%02d", ampm, h12, m) else String.format(Locale.ENGLISH, "%d:%02d %s", h12, m, ampm)
        timeBtn.isEnabled = store.alarmEnabled

        if (LauncherService.active) {
            runBtn.text = tr("■ 자동 실행 정지", "■ Stop auto-run")
            (runBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#D93025"))
        } else {
            runBtn.text = tr("지금 순서대로 실행 (${sel.size}개)", "Open all now (${sel.size})")
            (runBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#1A73E8"))
        }
        val missed = if (LauncherService.active) 0 else missedToday().size
        val ranSome = sel.any { store.lastRun(it) == Store.today() }
        if (missed > 0 && ranSome) {
            retryBtn.text = tr("↻ 오늘 안 된 앱만 다시 실행 (${missed}개)", "↻ Retry apps not opened today (${missed})")
            retryBtn.visibility = View.VISIBLE
        } else {
            retryBtn.visibility = View.GONE
        }
        if (deleteMode) {
            runBtn.visibility = View.GONE
            retryBtn.visibility = View.GONE
            releaseBtn.visibility = View.GONE
        } else {
            runBtn.visibility = View.VISIBLE
            releaseBtn.visibility = View.VISIBLE
        }
        val relCount = store.releasedList().size
        releaseBtn.text = if (relCount > 0) tr("🚀 출시 확인 목록 (${relCount}개)", "🚀 Released apps (${relCount})")
        else tr("🚀 출시 확인 (하루 한 번 자동 확인)", "🚀 Release check (auto, once a day)")

        val today = if (store.lastAllRun == Store.today()) tr("오늘 실행 완료 ✓", "Done today ✓") else tr("오늘 아직 실행 안 함", "Not run today")
        val next = if (store.alarmEnabled)
            tr("다음 알림 ", "Next reminder ") + Scheduler.nextTime(store).format(DateTimeFormatter.ofPattern(tr("M/d a h:mm", "M/d h:mm a"), L.loc))
        else tr("매일 알림 꺼짐", "Daily reminder off")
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
            .setPositiveButton(tr("저장", "Save")) { _, _ -> onPick(picker.value) }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    // ---------- 앱별 설정 ----------

    private fun fmtSec(ms: Long): String = String.format(Locale.KOREA, tr("%.1f초", "%.1fs"), ms / 1000.0)

    private fun mmss(ms: Long): String {
        val s = (ms + 999) / 1000
        return if (s < 60) tr("${s}초", "${s}s") else String.format(Locale.KOREA, tr("%d분 %02d초", "%dm %02ds"), s / 60, s % 60)
    }

    /** 녹화한 동작을 지금 한 번 재생해 보기 (실행 기록은 남기지 않음) */
    private fun previewPlay(item: AppItem) {
        if (!Settings.canDrawOverlays(this)) {
            toast(tr("먼저 '화면 위 표시' 권한을 켜 주세요", "Turn on 'Display over other apps' first"))
            openOverlaySettings()
            return
        }
        // 녹화한 동작이 있는 앱만 접근성이 필요하다. 녹화가 없으면 그냥 열기만 한다.
        val needsTap = BuildConfig.HAS_TAP && store.tapsOn(item.pkg) && store.gestures(item.pkg).isNotEmpty()
        if (needsTap && TapService.instance == null) {
            showTapHelp()
            return
        }
        openDialog?.dismiss()
        startForegroundService(
            Intent(this, LauncherService::class.java)
                .putStringArrayListExtra(LauncherService.EXTRA_PACKAGES, arrayListOf(item.pkg))
                .putExtra(LauncherService.EXTRA_PREVIEW, true)
        )
    }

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

        // 0) 이 앱만 따로 실행 (빠진 앱 채우기). 오늘 실행으로 기록된다.
        body.addView(Button(this).apply {
            text = tr("▶ 이 앱만 지금 실행", "▶ Open just this app now")
            textSize = 15f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#188038"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { previewPlay(item) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })

        // 1) 옵트인 날짜 / 며칠째
        section(tr("옵트인 날짜 (구글 14일 기준)", "Opt-in date (Google's 14 days)"))
        val optin = store.optinDate(pkg)
        val day = store.dayNumber(pkg)
        val runDays = store.runDays(pkg)
        val mdFmt = DateTimeFormatter.ofPattern(tr("M월 d일 (E)", "EEE, MMM d"), L.loc)
        val optRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val optText = if (optin == null) tr("아직 입력 안 함", "Not set") else
            try { java.time.LocalDate.parse(optin).format(mdFmt) } catch (_: Exception) { optin }
        optRow.addView(line(optText), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        optRow.addView(smallBtn(tr("달력에서 선택", "Pick date")) {
            val init = optin?.let { try { java.time.LocalDate.parse(it) } catch (_: Exception) { null } }
                ?: java.time.LocalDate.now()
            val dlg = android.app.DatePickerDialog(this, { _, y, m, d ->
                store.setOptinDate(pkg, java.time.LocalDate.of(y, m + 1, d).toString())
                adapter.notifyDataSetChanged()
                reopen()
            }, init.year, init.monthValue - 1, init.dayOfMonth)
            dlg.datePicker.maxDate = System.currentTimeMillis()
            dlg.setTitle(tr("${item.label} 옵트인한 날", "${item.label} opt-in date"))
            dlg.show()
        })
        body.addView(optRow)

        val status = when {
            optin == null && day == null -> tr("옵트인 날짜를 넣으면 14일째가 되는 날을 알려 드려요.", "Set the opt-in date to see when you reach 14 days.")
            optin == null -> tr("임시로 첫 실행일부터 세는 중: 오늘 ${day}일째\n정확하게 보려면 옵트인 날짜를 넣어 주세요.", "Counting from first run for now: day ${day}\nSet the opt-in date for an accurate count.")
            day != null && day >= 14 -> tr("오늘 ${day}일째 · 14일 채움 ✓", "Day ${day} · 14 days reached ✓")
            else -> tr("오늘 ${day}일째 · 14일째 되는 날 ${store.day14(pkg)?.format(mdFmt)}\n(남은 날 ${14 - (day ?: 0)}일)", "Day ${day} · Day 14 on ${store.day14(pkg)?.format(mdFmt)}\n(${14 - (day ?: 0)} days left)")
        }
        body.addView(line(status, 13f))
        body.addView(line(tr("이 실행기로 실행한 날: ${runDays}일", "Days opened by this launcher: ${runDays}"), 13f))

        val dayBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (optin != null) {
            dayBtns.addView(smallBtn(tr("날짜 지우기", "Clear date")) {
                store.setOptinDate(pkg, null)
                adapter.notifyDataSetChanged()
                reopen()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        dayBtns.addView(smallBtn(tr("실행 기록 초기화", "Reset run count")) {
            AlertDialog.Builder(this)
                .setMessage(tr("${item.label}의 실행한 날 수를 0으로 되돌릴까요?\n(옵트인 날짜는 그대로 남아요)", "Reset the run count for ${item.label} to 0?\n(The opt-in date stays.)"))
                .setPositiveButton(tr("초기화", "Reset")) { _, _ ->
                    store.resetDays(pkg)
                    adapter.notifyDataSetChanged()
                    reopen()
                }
                .setNegativeButton(tr("취소", "Cancel"), null)
                .show()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(dayBtns)

        // 2) 실행 시간
        section(tr("실행 시간", "Time in app"))
        val secValues = (1..36).map { it * 5 }
        val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        secRow.addView(line(tr("다음 앱으로 넘어가기까지 ${store.seconds(pkg)}초", "${store.seconds(pkg)}s before moving to the next app")),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        secRow.addView(smallBtn(tr("변경", "Change")) {
            pickValue(tr("${item.label} 실행 시간", "${item.label} time in app"), secValues.map { tr("${it}초", "${it}s") },
                secValues.indexOfFirst { it >= store.seconds(pkg) }.coerceAtLeast(0)) { idx ->
                store.setSeconds(pkg, secValues[idx])
                adapter.notifyDataSetChanged()
                reopen()
            }
        })
        body.addView(secRow)

        if (BuildConfig.HAS_TAP) {
            // 3) 녹화한 동작
            section(tr("녹화한 동작 (실행할 때마다 그대로 재생)", "Recorded actions (replayed on every run)"))
            val gs = store.gestures(pkg)
            val sw = Switch(this).apply {
                text = tr("녹화한 동작 재생", "Replay recorded actions")
                textSize = 15f
                isChecked = store.tapsOn(pkg)
                setOnCheckedChangeListener { _, c ->
                    store.setTapsOn(pkg, c)
                    adapter.notifyDataSetChanged()
                    if (c && store.gestures(pkg).isEmpty()) toast(tr("'녹화 시작'으로 동작을 녹화해 주세요", "Record actions with 'Start recording'"))
                }
            }
            body.addView(sw)

            val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actRow.addView(smallBtn(if (gs.isEmpty()) tr("● 녹화 시작", "● Start recording") else tr("● 다시 녹화", "● Record again")) { startRecording(item) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (gs.isNotEmpty()) {
                actRow.addView(smallBtn(tr("▶ 재생", "▶ Play")) { previewPlay(item) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            body.addView(actRow)

            if (gs.isEmpty()) {
                body.addView(line(tr("녹화된 동작 없음\n녹화 시작 → 그 앱에서 평소처럼 눌러 보기 → 종료·저장", "No recorded actions\nStart recording → use the app as usual → Stop & save"), 13f))
            } else {
                val recLen = store.recLength(pkg)
                val kinds = gs.groupingBy { it.kind }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" }
                body.addView(line(tr("동작 ${gs.size}개 ($kinds) · 녹화 길이 ${mmss(recLen)}\n→ 이 앱에서 약 ${mmss(recLen)} 머문 뒤 다음 앱으로", "${gs.size} actions ($kinds) · length ${mmss(recLen)}\n→ Stays about ${mmss(recLen)} in this app, then moves on"), 13f))
                val delayValues = (1..120).map { it * 500L }  // 0.5초 ~ 60초
                gs.forEachIndexed { i, g ->
                    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val what = if (i == 0) tr("실행 후", "after launch") else tr("앞 동작 후", "after previous")
                    val hold = if (g.kind == tr("탭", "Tap")) "" else tr(" (${fmtSec(g.duration)} 동안)", " (for ${fmtSec(g.duration)})")
                    r.addView(line("${i + 1}. ${g.kind}$hold · $what ${fmtSec(g.delay)}", 13f),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    r.addView(smallBtn(tr("간격", "Delay")) {
                        pickValue(tr("${i + 1}번 동작 전에 기다릴 시간", "Wait before action ${i + 1}"), delayValues.map { fmtSec(it) },
                            delayValues.indexOfFirst { it >= g.delay }.let { if (it < 0) delayValues.size - 1 else it }) { idx ->
                            val list = store.gestures(pkg).toMutableList()
                            if (i < list.size) {
                                val diff = delayValues[idx] - list[i].delay
                                list[i] = list[i].copy(delay = delayValues[idx])
                                store.setGestures(pkg, list)
                                store.setRecLength(pkg, (store.recLength(pkg) + diff).coerceAtLeast(0L))
                            }
                            reopen()
                        }
                    })
                    r.addView(smallBtn(tr("삭제", "Delete")) {
                        val list = store.gestures(pkg).toMutableList()
                        if (i < list.size) list.removeAt(i)
                        store.setGestures(pkg, list)
                        if (list.isEmpty()) store.setTapsOn(pkg, false)
                        adapter.notifyDataSetChanged()
                        reopen()
                    })
                    body.addView(r)
                }
                body.addView(smallBtn(tr("전부 지우기", "Clear all")) {
                    store.setGestures(pkg, emptyList())
                    store.setRecLength(pkg, 0L)
                    store.setTapsOn(pkg, false)
                    adapter.notifyDataSetChanged()
                    reopen()
                })
            }
            body.addView(line(tr("녹화 전에 최근 앱 목록에서 이 앱을 밀어서 닫아 두면 첫 화면부터 녹화돼요.", "Swipe this app away from Recent apps before recording so it starts from the first screen."), 12f))
        }

        val scroll = ScrollView(this).apply { addView(body) }
        openDialog = AlertDialog.Builder(this)
            .setTitle(item.label)
            .setView(scroll)
            .setPositiveButton(tr("닫기", "Close"), null)
            .show()
    }

    private fun startRecording(item: AppItem) {
        val svc = TapService.instance
        if (svc == null) {
            showTapHelp()
            return
        }
        val launch = Launch.intentFor(this, item.pkg)
        if (launch == null) {
            toast(tr("이 앱을 열 수 없어요", "Can't open this app"))
            return
        }
        openDialog?.dismiss()
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        startActivity(launch)
        svc.startRecording(item.pkg, item.label)
    }

    /** 공유로 받은 그림 주소들 */
    @Suppress("DEPRECATION")
    private fun sharedImages(i: Intent): List<Uri> {
        val out = ArrayList<Uri>()
        if (i.action == Intent.ACTION_SEND) {
            i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.add(it) }
        } else {
            i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.addAll(it) }
        }
        return out
    }

    // ---------- 삭제 모드 ----------

    private fun setDeleteMode(on: Boolean) {
        deleteMode = on
        if (!on) delSel.clear()
        deleteBar.visibility = if (on) View.VISIBLE else View.GONE
        updateDeleteBar()
        refreshHeader()
        adapter.notifyDataSetChanged()
        if (on) toast(tr("지울 앱을 눌러서 고르세요", "Tap apps to select them for deletion"))
    }

    private fun updateDeleteBar() {
        if (!::delCountText.isInitialized) return
        delCountText.text = tr("🗑 삭제할 앱 ${delSel.size}개 선택됨", "🗑 ${delSel.size} selected to delete")
        delGoBtn.text = tr("선택한 앱 삭제 (${delSel.size}개)", "Delete selected (${delSel.size})")
    }

    private fun selectDone14() {
        val ps = all.filter { store.optinDate(it.pkg) != null && (store.dayNumber(it.pkg) ?: 0) >= 14 }.map { it.pkg }
        if (ps.isEmpty()) { toast(tr("옵트인 14일을 채운 앱이 없어요", "No apps have reached 14 days")); return }
        delSel.addAll(ps)
        updateDeleteBar(); adapter.notifyDataSetChanged()
        toast(tr("14일 채운 앱 ${ps.size}개를 골랐어요", "Selected ${ps.size} apps"))
    }

    private fun selectReleased() {
        val ps = all.filter { store.releasedDate(it.pkg) != null }.map { it.pkg }
        if (ps.isEmpty()) { toast(tr("출시 확인된 앱이 없어요", "No released apps")); return }
        delSel.addAll(ps)
        updateDeleteBar(); adapter.notifyDataSetChanged()
        toast(tr("출시된 앱 ${ps.size}개를 골랐어요", "Selected ${ps.size} apps"))
    }

    private fun confirmUninstall() {
        if (delSel.isEmpty()) { toast(tr("지울 앱을 먼저 골라 주세요", "Select apps first")); return }
        val names = delSel.map { labelOf(it) }.sorted().joinToString(", ")
        // 옵트인 날짜를 넣었는데 아직 14일이 안 된 앱은 경고
        val young = delSel.filter { store.optinDate(it) != null && (store.dayNumber(it) ?: 0) < 14 }
        val warn = if (young.isEmpty()) "" else tr(
            "\n\n⚠ 아직 14일이 안 된 앱 ${young.size}개: " + young.joinToString(", ") { "${labelOf(it)}(${store.dayNumber(it)}일째)" } +
                "\n지우면 그 개발자의 테스트에 영향이 갈 수 있어요.",
            "\n\n⚠ ${young.size} app(s) haven't reached 14 days: " + young.joinToString(", ") { "${labelOf(it)} (day ${store.dayNumber(it)})" } +
                "\nRemoving them may affect those developers' tests.")
        AlertDialog.Builder(this)
            .setTitle(tr("${delSel.size}개 앱을 삭제할까요?", "Delete ${delSel.size} apps?"))
            .setMessage(names + warn + tr("\n\n앱마다 안드로이드 삭제 확인창이 차례로 뜨면 '확인'을 눌러 주세요.",
                "\n\nAndroid will ask once per app. Tap OK on each."))
            .setPositiveButton(tr("삭제 시작", "Start")) { _, _ ->
                uninstallQueue.clear()
                uninstallQueue.addAll(delSel.sortedBy { labelOf(it).lowercase() })
                uninstalledCount = 0
                nextUninstall()
            }
            .setNegativeButton(tr("취소", "Cancel"), null)
            .show()
    }

    private fun nextUninstall() {
        while (uninstallQueue.isNotEmpty()) {
            val p = uninstallQueue.removeAt(0)
            if (!Launch.isInstalled(this, p)) { delSel.remove(p); continue }
            pendingUninstall = p
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_DELETE, Uri.parse("package:$p")), REQ_UNINSTALL)
                return
            } catch (_: Exception) {
                pendingUninstall = null
            }
        }
        // 다 끝남
        loadApps()
        updateDeleteBar()
        toast(tr("앱 ${uninstalledCount}개를 삭제했어요", "Deleted ${uninstalledCount} apps"))
        if (delSel.isEmpty()) setDeleteMode(false)
    }

    // ---------- 그림으로 선택 ----------

    private fun pickImages() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_GET_CONTENT)
                    .setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                REQ_IMAGES
            )
        } catch (_: Exception) {
            toast(tr("그림을 고를 수 있는 앱이 없어요", "No app to pick images"))
        }
    }

    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_UNINSTALL -> {
                pendingUninstall?.let { p ->
                    if (!Launch.isInstalled(this, p)) {
                        uninstalledCount++
                        delSel.remove(p)
                    }
                }
                pendingUninstall = null
                nextUninstall()
            }
            REQ_UNINSTALL_RELEASE -> {
                val p = pendingReleaseUninstall
                pendingReleaseUninstall = null
                if (p != null && !Launch.isInstalled(this, p)) {
                    store.hideRelease(p)
                    sel.remove(p)
                    store.selected = sel
                    toast(tr("${labelOf(p)}을(를) 삭제하고 목록에서 뺐어요", "Deleted and removed ${labelOf(p)}"))
                    loadApps()
                } else if (p != null) {
                    toast(tr("삭제를 취소했어요", "Uninstall cancelled"))
                }
                refreshHeader()
                showReleasedDialog()
            }
            REQ_IMAGES -> {
                if (resultCode != RESULT_OK || data == null) return
                val uris = ArrayList<Uri>()
                val clip = data.clipData
                if (clip != null) for (k in 0 until clip.itemCount) uris.add(clip.getItemAt(k).uri)
                else data.data?.let { uris.add(it) }
                if (uris.isNotEmpty()) processImages(uris)
            }
        }
    }

    /** 그림 속 글자를 읽어 설치된 앱과 맞추고, 찾은 앱을 확인창으로 보여 준다 */
    private fun processImages(uris: List<Uri>) {
        toast(tr("그림 ${uris.size}장에서 앱 이름을 읽고 있어요…", "Reading app names from ${uris.size} image(s)…"))
        ImageMatch.readLines(this, uris) { lines ->
            val found = ImageMatch.match(lines, all.map { Pair(it.pkg, it.label) })
            if (found.isEmpty()) {
                AlertDialog.Builder(this)
                    .setTitle(tr("찾은 앱이 없어요", "No apps found"))
                    .setMessage(tr("그림에서 이 폰에 설치된 앱 이름을 찾지 못했어요.\n앱 이름 글자가 잘 보이게 캡처해서 다시 해 주세요.",
                        "Couldn't find names of installed apps in the image.\nTry a screenshot where app names are clearly visible."))
                    .setPositiveButton(tr("확인", "OK"), null)
                    .show()
                return@readLines
            }
            val names = found.map { labelOf(it) }.toTypedArray()
            val picked = BooleanArray(found.size) { true }
            AlertDialog.Builder(this)
                .setTitle(tr("그림에서 ${found.size}개 앱을 찾았어요", "Found ${found.size} apps"))
                .setMultiChoiceItems(names, picked) { _, w, c -> picked[w] = c }
                .setPositiveButton(tr("🗑 삭제할 앱으로 선택", "🗑 Select to delete")) { _, _ ->
                    val chosen = found.filterIndexed { k, _ -> picked[k] }
                    if (!deleteMode) setDeleteMode(true)
                    delSel.addAll(chosen)
                    updateDeleteBar()
                    adapter.notifyDataSetChanged()
                    toast(tr("${chosen.size}개를 골랐어요. 확인 후 '선택한 앱 삭제'를 누르세요", "Selected ${chosen.size}. Review, then tap 'Delete selected'"))
                }
                .setNeutralButton(tr("실행 체크에 추가", "Add to checked")) { _, _ ->
                    val chosen = found.filterIndexed { k, _ -> picked[k] }
                    sel.addAll(chosen)
                    store.selected = sel
                    refreshHeader()
                    adapter.notifyDataSetChanged()
                    toast(tr("${chosen.size}개를 실행 체크에 추가했어요", "Added ${chosen.size} to checked apps"))
                }
                .setNegativeButton(tr("취소", "Cancel"), null)
                .show()
        }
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
                // 이 실행기 자신(기본판·전체판 모두)은 목록에서 뺀다
                .filter { !it.activityInfo.packageName.startsWith("com.jace.testerlauncher") }
                .distinctBy { it.activityInfo.packageName }
                .map {
                    val pkg = it.activityInfo.packageName
                    val installed = try { pm.getPackageInfo(pkg, 0).firstInstallTime } catch (_: Exception) { 0L }
                    AppItem(pkg, it.loadLabel(pm).toString(), it, installed)
                }
            val gone = store.selected.filter { p -> items.none { it.pkg == p } && !Launch.isInstalled(this, p) }
            runOnUiThread {
                all = items
                if (gone.isNotEmpty()) {
                    sel.removeAll(gone.toSet())
                    store.selected = sel
                    toast(tr("폰에 없는 앱 ${gone.size}개를 체크 해제했어요", "Unchecked ${gone.size} app(s) no longer installed"))
                    refreshHeader()
                }
                applyFilter()
                delSel.retainAll(items.map { it.pkg }.toSet())
                if (deleteMode) updateDeleteBar()
                pendingImages?.let { u ->
                    pendingImages = null
                    processImages(u)
                }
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
            // 오른쪽 버튼 묶음: 위 = 설정, 아래 = ● 녹화 / ▶ 재생 (전체판)
            val side = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            side.addView(TextView(this@MainActivity).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#1A73E8"))
                setPadding(dp(8), dp(4), dp(8), dp(4))
            })
            side.addView(TextView(this@MainActivity).apply {
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = dp(12).toFloat()
                }
            })
            row.addView(side)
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
            val side = row.getChildAt(2) as LinearLayout
            val set = side.getChildAt(0) as TextView
            val rec = side.getChildAt(1) as TextView
            val cb = row.getChildAt(3) as CheckBox

            icon.setImageDrawable(icons.getOrPut(item.pkg) { item.info.loadIcon(packageManager) })

            val day = store.dayNumber(item.pkg)
            val hasOptin = store.optinDate(item.pkg) != null
            name.text = when {
                day == null -> item.label
                hasOptin && day >= 14 -> tr("${item.label}  ·  14일 ✓", "${item.label}  ·  14 days ✓")
                hasOptin -> tr("${item.label}  ·  ${day}/14일", "${item.label}  ·  ${day}/14 days")
                else -> tr("${item.label}  ·  ${day}일째", "${item.label}  ·  day ${day}")
            }

            val last = store.lastRun(item.pkg)
            val parts = ArrayList<String>()
            if (item.installed > 0) parts.add(tr("설치 ", "Installed ") + dateFmt.format(java.util.Date(item.installed)))
            if (item.pkg in sel && !hasOptin) parts.add(tr("옵트인 날짜 미입력", "No opt-in date"))
            when {
                last == null -> parts.add(tr("실행 기록 없음", "Never opened"))
                last == Store.today() -> parts.add(tr("실행 ${store.runDays(item.pkg)}일 · 오늘 ✓", "Opened ${store.runDays(item.pkg)} days · today ✓"))
                else -> parts.add(tr("실행 ${store.runDays(item.pkg)}일 · 마지막 ", "Opened ${store.runDays(item.pkg)} days · last ") + last.substring(5).replace('-', '/'))
            }
            // 오늘 열지 못한 앱은 이유를 빨간 글씨로 맨 앞에
            val fail = if (last != Store.today()) resultText(store.todayResult(item.pkg)) else null
            if (fail != null) parts.add(0, tr("오늘 안 됨: ", "Today: ") + fail)
            store.releasedDate(item.pkg)?.let { d ->
                parts.add(if (fail != null) 1 else 0, tr("🚀 출시됨 ", "🚀 Released ") + d.substring(5).replace('-', '/'))
            }
            sub.text = parts.joinToString(" · ")
            sub.setTextColor(Color.parseColor(when {
                fail != null -> "#C5221F"
                last == Store.today() -> "#188038"
                else -> "#5F6368"
            }))

            val checked = item.pkg in sel
            val recOn = BuildConfig.HAS_TAP && store.tapsOn(item.pkg) && store.gestures(item.pkg).isNotEmpty()
            set.text = (if (recOn) mmss(store.recLength(item.pkg)) else tr("${store.seconds(item.pkg)}초", "${store.seconds(item.pkg)}s")) + tr(" · 설정", " · Set")
            side.visibility = if (checked) View.VISIBLE else View.INVISIBLE
            set.setOnClickListener { showAppSettings(item) }

            if (BuildConfig.HAS_TAP) {
                rec.visibility = View.VISIBLE
                val hasRec = store.gestures(item.pkg).isNotEmpty()
                if (hasRec) {
                    rec.text = tr("▶ 재생", "▶ Play")
                    rec.setTextColor(Color.parseColor("#188038"))
                    (rec.background as? GradientDrawable)?.setColor(Color.parseColor("#E6F4EA"))
                    rec.setOnClickListener { previewPlay(item) }
                } else {
                    rec.text = tr("● 녹화", "● Rec")
                    rec.setTextColor(Color.parseColor("#C5221F"))
                    (rec.background as? GradientDrawable)?.setColor(Color.parseColor("#FCE8E6"))
                    rec.setOnClickListener { startRecording(item) }
                }
            } else {
                rec.visibility = View.GONE
            }
            if (deleteMode) {
                val d = item.pkg in delSel
                cb.isChecked = d
                side.visibility = View.INVISIBLE
                row.setBackgroundColor(if (d) Color.parseColor("#FCE8E6") else Color.TRANSPARENT)
            } else {
                cb.isChecked = checked
                row.setBackgroundColor(Color.TRANSPARENT)
            }
            return row
        }
    }

    companion object {
        const val ACTION_RUN_NOW = "com.jace.testerlauncher.RUN_NOW"
        const val REQ_UNINSTALL = 501
        const val REQ_IMAGES = 502
        const val REQ_UNINSTALL_RELEASE = 503
        const val ACTION_SHOW_RELEASED = "com.jace.testerlauncher.SHOW_RELEASED"
        const val EXTRA_DONE = "done"
        const val EXTRA_STOPPED = "stopped"
        const val EXTRA_SKIPPED = "skipped"
        const val EXTRA_RECORDED_PKG = "recorded_pkg"
        const val EXTRA_RECORDED_COUNT = "recorded_count"
        const val EXTRA_PREVIEW_PKG = "preview_pkg"
    }
}
