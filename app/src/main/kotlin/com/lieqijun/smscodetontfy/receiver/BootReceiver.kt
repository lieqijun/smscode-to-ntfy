package com.lieqijun.smscodetontfy.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lieqijun.smscodetontfy.data.AppSettings
import com.lieqijun.smscodetontfy.service.KeepAliveService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // 两个开关都开着才拉起前台服务：
        // 关掉「前台保活」时服务一起来就会 startForeground，等于把通知又加回去了，没意义
        if (AppSettings.bootStart && AppSettings.foregroundKeepAlive) {
            KeepAliveService.start(context)
        }
    }
}
