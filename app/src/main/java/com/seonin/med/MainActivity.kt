package com.seonin.med

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    private val REQ_NOTI = 1001
    private val REQ_SMS = 3001
    private val REQ_CAMERA = 2001
    private val FILE_CHOOSER_REQUEST = 2002
    private val REQ_STORAGE = 2003

    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val PREFS = "med_prefs"
    private val KEY_DAILY_SCHEDULED = "daily_alarm_scheduled"

    // ───────── 웹 ↔ 앱 브릿지 ─────────
    inner class WebBridge {

        @JavascriptInterface
        fun saveGuardianPhone(phone: String) {
            getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit()
                .putString("guardian_phone", phone)
                .apply()
        }

        @JavascriptInterface
        fun saveUserPhone(phone: String) {
            getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit()
                .putString("user_phone", phone)
                .apply()
        }

        // ✅ 아침 완료 (requestCode=100)
        @JavascriptInterface
        fun markMorningDone() {
            markDone(100, "morning_done_today")
        }

        // ✅ 점심 완료 (requestCode=101)
        @JavascriptInterface
        fun markLunchDone() {
            markDone(101, "lunch_done_today")
        }

        // ✅ 저녁 완료 (requestCode=102)
        @JavascriptInterface
        fun markDinnerDone() {
            markDone(102, "dinner_done_today")
        }

        private fun markDone(requestCode: Int, doneKey: String) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            prefs.edit().putBoolean(doneKey, true).apply()

            // ✅ 알림이 뜬 후 예약된 “30초 미완료 체크 알람” 취소
            cancelMissedCheck(requestCode)
        }

        // ✅ 로그인 성공 문자 발송(원하면 유지)
        @JavascriptInterface
        fun onLoginSuccess(phoneFromWeb: String?) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

            val userPhone = phoneFromWeb ?: prefs.getString("user_phone", null)

            if (userPhone.isNullOrBlank()) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "사용자 전화번호가 없습니다.", Toast.LENGTH_SHORT).show()
                }
                return
            }

            // ✅ 이미 로그인 SMS를 보냈으면 더 이상 보내지 않음
            val alreadySent = prefs.getBoolean("login_sms_sent_once", false)
            if (alreadySent) return

            sendLoginSms(userPhone)
            prefs.edit().putBoolean("login_sms_sent_once", true).apply()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 1) 알림 채널
        NotificationHelper.createChannel(this)

        // 2) 알림 권한(Android 13+)
        requestNotificationPermissionIfNeeded()

        // 3) SMS 권한
        requestSmsPermissionIfNeeded()

        // 4) 카메라 권한
        requestCameraPermissionIfNeeded()

        // 5) 저장소 권한 (파일 선택용)
        requestStoragePermissionIfNeeded()

        // 6) WebView 세팅(+브릿지 포함)
        setupWebView()

        // ✅ 7) 매일 복약 알림(Exact) 등록
        ensureExactAlarmPermissionThenScheduleDaily()
    }

    // ───────── 로그인 성공 SMS ─────────
    private fun sendLoginSms(toPhone: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            runOnUiThread {
                Toast.makeText(this, "SMS 권한이 필요합니다.", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val message = "로그인이 완료되었습니다. 복약 알림이 시작됩니다."

        val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(android.telephony.SmsManager::class.java)
        } else {
            android.telephony.SmsManager.getDefault()
        }

        smsManager.sendTextMessage(toPhone, null, message, null, null)
    }

    // ───────── exact 권한 체크 후 “매일 알림(Exact)” 등록 ─────────
    private fun ensureExactAlarmPermissionThenScheduleDaily() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val alreadyScheduled = prefs.getBoolean(KEY_DAILY_SCHEDULED, false)
        if (alreadyScheduled) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
            if (alarmManager.canScheduleExactAlarms()) {
                scheduleExactDailyReminders()
                prefs.edit().putBoolean(KEY_DAILY_SCHEDULED, true).apply()
            } else {
                requestExactAlarmPermission()
            }
        } else {
            scheduleExactDailyReminders()
            prefs.edit().putBoolean(KEY_DAILY_SCHEDULED, true).apply()
        }
    }

    private fun requestExactAlarmPermission() {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        startActivity(intent)

        Toast.makeText(
            this,
            "정확한 알람(리마인더) 허용이 필요합니다.\n설정에서 허용 후 앱으로 돌아오면 자동으로 등록됩니다.",
            Toast.LENGTH_LONG
        ).show()
    }

    // 설정 화면에서 돌아온 뒤 재시도
    override fun onResume() {
        super.onResume()
        ensureExactAlarmPermissionThenScheduleDaily()
    }

    // ───────── 알림 권한 요청 ─────────
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTI)
            }
        }
    }

    // ───────── SMS 권한 요청 ─────────
    private fun requestSmsPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.SEND_SMS), REQ_SMS)
        }
    }

    // ───────── 카메라 권한 요청 ─────────
    private fun requestCameraPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    // ───────── 저장소 권한 요청 (파일 선택용) ─────────
    private fun requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ (API 33+)
            val permissions = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.READ_MEDIA_VIDEO)
            }
            if (permissions.isNotEmpty()) {
                ActivityCompat.requestPermissions(this, permissions.toTypedArray(), REQ_STORAGE)
            }
        } else {
            // Android 12 이하
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                    REQ_STORAGE
                )
            }
        }
    }

    // ───────── WebView 설정 ─────────
    private fun setupWebView() {
        webView = findViewById(R.id.webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
        }

        webView.webViewClient = WebViewClient()

        // 웹에서 카메라/마이크 요청이 오면 허용
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                // 이전 콜백이 있으면 취소
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback

                val intent = fileChooserParams?.createIntent()
                if (intent != null) {
                    try {
                        startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                        return true
                    } catch (e: Exception) {
                        fileCallback = null
                        Toast.makeText(this@MainActivity, "파일 선택기를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
                        return false
                    }
                } else {
                    fileCallback = null
                    return false
                }
            }
        }

        webView.addJavascriptInterface(WebBridge(), "AndroidBridge")
        webView.loadUrl("https://skeltx44.github.io/final/")
    }

    // ───────── 매일 복약 알림 (Exact 1회 × 3개) ─────────
    // ✅ 현재는 테스트용으로 “지금 시간 근처”로 맞춰둔 상태 유지
    private fun scheduleExactDailyReminders() {
        scheduleExactDailyReminder(8, 30, 100, "아침 약 드실 시간입니다.")
        scheduleExactDailyReminder(12, 30, 101, "점심 약 드실 시간입니다.")
        scheduleExactDailyReminder(18, 30, 102, "저녁 약 드실 시간입니다.")
    }

    private fun scheduleExactDailyReminder(
        hour: Int,
        minute: Int,
        requestCode: Int,
        message: String
    ) {
        val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager

        val intent = Intent(this, ReminderReceiver::class.java).apply {
            putExtra("title", "복약 알림")
            putExtra("message", message)
            putExtra("hour", hour)
            putExtra("minute", minute)
            putExtra("requestCode", requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val calendar = Calendar.getInstance().apply {
            timeInMillis = System.currentTimeMillis()
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (before(Calendar.getInstance())) add(Calendar.DAY_OF_MONTH, 1)
        }

        alarmManager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            calendar.timeInMillis,
            pendingIntent
        )
    }

    // ───────── “알림 후 30초 미완료 체크 알람” 취소 ─────────
    private fun cancelMissedCheck(requestCode: Int) {
        val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, MissedDoseCheckReceiver::class.java)

        val pendingIntent = PendingIntent.getBroadcast(
            this,
            5000 + requestCode, // ReminderReceiver에서 잡은 체크 알람과 동일
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        alarmManager.cancel(pendingIntent)
    }

    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    // ───────── 파일 선택 결과 처리 ─────────
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (fileCallback == null) return
            
            val result = if (resultCode == RESULT_OK && data != null) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else {
                null
            }
            
            fileCallback?.onReceiveValue(result)
            fileCallback = null
        }
    }
}


