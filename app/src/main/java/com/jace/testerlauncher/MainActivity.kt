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
    private lateinit var timeBtn: Button
    private lateinit var runBtn: Button
    private lateinit var search: EditText
    private lateinit var onlySelected: CheckBox
    private lateinit var sortBtn: Button
    private val dateFmt = java.text.SimpleDateFormat("M/d", Locale.KOREA)

    private fun updateSortText() {
        sortBtn.text = if (store.sortRecent) "최신 설치순 ▾" else "이름순 ▾"
    }

    private var pendingRun = false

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
        handleIntent(intent)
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

    // ---------- 화면 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
        }

        root.addView(TextView(this).apply {
            text = "테스트앱 실행기"
            textSize = 22f
            setTextColor(Color.parseColor("#202124"))
        })
        statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(statusText)

        val permRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        permNotif = Button(this).apply { textSize = 13f; setOnClickListener { requestNotif() } }
        permOverlay = Button(this).apply { textSize = 13f; setOnClickListener { openOverlaySettings() } }
        permRow.addView(permNotif, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        permRow.addView(permOverlay, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
            text = "줄을 누르면 체크 · 오른쪽 초를 누르면 시간 변경"
            textSize = 11f
            setPadding(0, 0, 0, dp(4))
        })

        val list = ListView(this)
        adapter = AppAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> toggle(shown[pos]) }
        list.setOnItemLongClickListener { _, _, pos, _ -> pickSeconds(shown[pos]); true }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        refreshHeader()
    }

    private fun refreshHeader() {
        if (!::statusText.isInitialized) return
        permNotif.text = if (notifGranted()) "알림 권한 ✓" else "알림 권한 켜기"
        permOverlay.text = if (Settings.canDrawOverlays(this)) "화면 위 표시 ✓" else "화면 위 표시 켜기"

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

    private fun pickSeconds(item: AppItem) {
        val values = (1..36).map { it * 5 }  // 5초 ~ 180초
        val picker = NumberPicker(this).apply {
            minValue = 0
            maxValue = values.size - 1
            displayedValues = values.map { "${it}초" }.toTypedArray()
            value = (values.indexOfFirst { it >= store.seconds(item.pkg) }).coerceAtLeast(0)
            wrapSelectorWheel = false
        }
        AlertDialog.Builder(this)
            .setTitle("${item.label} 실행 시간")
            .setMessage("이 앱을 열어 두고 다음 앱으로 넘어가기까지 시간")
            .setView(picker)
            .setPositiveButton("저장") { _, _ ->
                store.setSeconds(item.pkg, values[picker.value])
                adapter.notifyDataSetChanged()
            }
            .setNeutralButton("체크한 앱 전부 적용") { _, _ ->
                sel.forEach { store.setSeconds(it, values[picker.value]) }
                store.setSeconds(item.pkg, values[picker.value])
                adapter.notifyDataSetChanged()
            }
            .setNegativeButton("취소", null)
            .show()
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
                minimumHeight = dp(60)
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(ImageView(this@MainActivity), LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
            val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this@MainActivity).apply { textSize = 15f; setTextColor(Color.parseColor("#202124")) })
            texts.addView(TextView(this@MainActivity).apply { textSize = 12f })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(Color.parseColor("#1A73E8"))
                setPadding(dp(10), dp(8), dp(10), dp(8))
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
            val sec = row.getChildAt(2) as TextView
            val cb = row.getChildAt(3) as CheckBox

            icon.setImageDrawable(icons.getOrPut(item.pkg) { item.info.loadIcon(packageManager) })
            name.text = item.label
            val last = store.lastRun(item.pkg)
            val runText = when {
                last == null -> "실행 기록 없음"
                last == Store.today() -> "오늘 실행함 ✓"
                else -> "마지막 실행 " + last.substring(5).replace('-', '/').trimStart('0')
            }
            val inst = if (item.installed > 0) "설치 " + dateFmt.format(java.util.Date(item.installed)) + " · " else ""
            sub.text = inst + runText
            sub.setTextColor(Color.parseColor(if (last == Store.today()) "#188038" else "#5F6368"))
            val checked = item.pkg in sel
            sec.text = "${store.seconds(item.pkg)}초"
            sec.visibility = if (checked) View.VISIBLE else View.INVISIBLE
            sec.setOnClickListener { pickSeconds(item) }
            cb.isChecked = checked
            return row
        }
    }

    companion object {
        const val ACTION_RUN_NOW = "com.jace.testerlauncher.RUN_NOW"
        const val EXTRA_DONE = "done"
        const val EXTRA_STOPPED = "stopped"
    }
}
