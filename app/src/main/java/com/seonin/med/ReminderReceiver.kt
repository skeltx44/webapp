package com.seonin.med

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "복약 알림"
        val message = intent.getStringExtra("message") ?: "약 드실 시간입니다."

        // ✅ MainActivity에서 넘긴 값(없으면 기본값)
        val hour = intent.getIntExtra("hour", 0)
        val minute = intent.getIntExtra("minute", 0)
        val requestCode = intent.getIntExtra("requestCode", 0)

        // ─────────────────────────────────────────────
        // ✅ 1) 알림이 뜬 순간 “해당 복약 완료 플래그”를 false로 초기화
        //    (30초 안에 완료 버튼이 눌리면 true로 바뀜)
        val prefs = context.getSharedPreferences("med_prefs", Context.MODE_PRIVATE)
        val doneKey = when (requestCode) {
            100 -> "morning_done_today"
            101 -> "lunch_done_today"
            102 -> "dinner_done_today"
            else -> "done_unknown"
        }
        prefs.edit().putBoolean(doneKey, false).apply()

        // ✅ 2) 알림이 뜬 순간 “30초 뒤 미완료 체크” 알람 예약
        scheduleMissedCheckAfterSeconds(context, requestCode, 1800)
        // ─────────────────────────────────────────────

        // 알림 눌렀을 때 앱 다시 열기
        val clickIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val clickPendingIntent = PendingIntent.getActivity(
            context,
            requestCode, // ✅ 알림별로 구분되게 requestCode 사용
            clickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(clickPendingIntent)
            .setAutoCancel(true)

        with(NotificationManagerCompat.from(context)) {
            val notificationId = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
            notify(notificationId, builder.build())
        }

        // ✅ 여기서 "내일 같은 시간" exact 알람을 다시 잡아줌
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val nextIntent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra("title", title)
            putExtra("message", message)
            putExtra("hour", hour)
            putExtra("minute", minute)
            putExtra("requestCode", requestCode)
        }

        val nextPendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode, // ✅ 같은 requestCode로 덮어쓰기
            nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nextCal = Calendar.getInstance().apply {
            timeInMillis = System.currentTimeMillis()
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, 1) // 무조건 다음날
        }

        alarmManager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            nextCal.timeInMillis,
            nextPendingIntent
        )
    }

    // ✅ 30초 뒤 “미완료면 문자 보내는 Receiver” 예약
    private fun scheduleMissedCheckAfterSeconds(
        context: Context,
        requestCode: Int,
        delaySeconds: Int
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val checkIntent = Intent(context, MissedDoseCheckReceiver::class.java).apply {
            putExtra("requestCode", requestCode)
        }

        // ✅ 원래 알림 requestCode(100/101/102)와 충돌 안 나게 5000을 더해 사용
        val checkPendingIntent = PendingIntent.getBroadcast(
            context,
            5000 + requestCode,
            checkIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAt = System.currentTimeMillis() + delaySeconds * 1000L

        alarmManager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAt,
            checkPendingIntent
        )
    }
}

