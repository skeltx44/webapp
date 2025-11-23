package com.seonin.med

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

class MorningCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {

        val prefs = context.getSharedPreferences("med_prefs", Context.MODE_PRIVATE)

        val done = prefs.getBoolean("morning_done_today", false)
        val guardianPhone = prefs.getString("guardian_phone", null)?.trim()

        // 번호 없거나 이미 done이면 그냥 종료
        if (done || guardianPhone.isNullOrEmpty()) {
            prefs.edit().putBoolean("morning_done_today", false).apply()
            return
        }

        // SEND_SMS 권한 확인 (혹시 권한 거부된 상태로 알람이 울릴 수 있음)
        val hasSmsPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
                    PackageManager.PERMISSION_GRANTED

        if (!hasSmsPermission) {
            // 권한 없으면 조용히 종료 (크래시 방지)
            prefs.edit().putBoolean("morning_done_today", false).apply()
            return
        }

        try {
            // 최신 방식: 시스템 서비스로 SmsManager 가져오기
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }

            smsManager.sendTextMessage(
                guardianPhone,
                null,
                "아침 복약이 아직 완료되지 않았습니다. 확인 부탁드립니다.",
                null,
                null
            )

        } catch (e: SecurityException) {
            // 기기 정책/권한 문제로 막힌 경우 대비
            // (크래시 방지용)
        } catch (e: Exception) {
            // 기타 예외 방지
        }

        // 다음 테스트/내일을 위해 초기화
        prefs.edit().putBoolean("morning_done_today", false).apply()
    }
}
