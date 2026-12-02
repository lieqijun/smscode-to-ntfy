package com.lieqijun.smscodetontfy.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsMessage
import com.lieqijun.smscodetontfy.data.AppSettings
import com.lieqijun.smscodetontfy.data.ConfigStore
import com.lieqijun.smscodetontfy.service.KeepAliveService
import com.lieqijun.smscodetontfy.util.NtfySender
import com.lieqijun.smscodetontfy.util.SmsCodeUtils

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.SMS_RECEIVED") return
        val pdus = intent.extras?.get("pdus") as? Array<*> ?: return
        val format = if (Build.VERSION.SDK_INT >= 23) intent.getStringExtra("format") else null
        val sb = StringBuilder()
        for (pdu in pdus) {
            if (pdu !is ByteArray) continue
            val sms = if (Build.VERSION.SDK_INT >= 23) {
                SmsMessage.createFromPdu(pdu, format)
            } else {
                @Suppress("DEPRECATION")
                SmsMessage.createFromPdu(pdu)
            }
            sb.append(sms.messageBody)
        }
        val text = sb.toString()
        if (text.isEmpty()) return

        val appCtx = context.applicationContext
        // 未命中验证码关键词（营销/通知类短信）或提取不到 4/6 位验证码时返回 null
        val code = SmsCodeUtils.extractSmsCode(text)

        // 只推送匹配到的 4 位 / 6 位验证码；提取不到（不匹配）则整条不推送
        if (code.isNullOrEmpty()) return

        // 1) 自动复制验证码：优先让前台服务写（后台受限 ROM 上更易放行），失败则直接写兜底
        if (AppSettings.autoCopySmsCode) {
            if (!KeepAliveService.copyToClipboard(appCtx, code)) {
                SmsCodeUtils.copySmsCodeToClipboard(appCtx, code)
            }
        }

        // 2) 推送到 ntfy：仅推送提取到的 4 位 / 6 位验证码
        //    onReceive 一返回，进程随时可能被系统回收，裸 Thread 发出的请求会丢；
        //    用 goAsync 把广播的存活期延长到网络请求结束（SMS_RECEIVED 是前台广播，窗口够用）
        val cfg = ConfigStore.load(appCtx)
        if (cfg != null && cfg.enabled) {
            val pending = goAsync()
            Thread {
                try {
                    NtfySender.send(cfg, code)
                } finally {
                    pending.finish()
                }
            }.start()
        }
    }
}
