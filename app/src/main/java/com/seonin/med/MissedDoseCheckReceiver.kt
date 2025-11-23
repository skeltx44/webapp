package com.seonin.med

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

class MissedDoseCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("med_prefs", Context.MODE_PRIVATE)
        val requestCode = intent?.getIntExtra("requestCode", 0) ?: return

        val doneKey = when (requestCode) {
            100 -> "morning_done_today"
            101 -> "lunch_done_today"
            102 -> "dinner_done_today"
            else -> return
        }

        val isDone = prefs.getBoolean(doneKey, false)
        if (isDone) return  // ✅ 30초 안에 완료했으면 종료

        val userPhone = prefs.getString("user_phone", null) ?: return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        }

        val msg = when (requestCode) {
            100 -> "아침 약 복용이 아직 완료되지 않았습니다."
            101 -> "점심 약 복용이 아직 완료되지 않았습니다."
            102 -> "저녁 약 복용이 아직 완료되지 않았습니다."
            else -> "복약이 아직 완료되지 않았습니다."
        }

        smsManager.sendTextMessage(userPhone, null, msg, null, null)
    }
}
