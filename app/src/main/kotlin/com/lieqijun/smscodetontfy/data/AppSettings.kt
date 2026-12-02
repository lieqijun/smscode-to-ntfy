package com.lieqijun.smscodetontfy.data

import android.content.Context
import android.content.SharedPreferences

object AppSettings {
    lateinit var appContext: Context
    private const val PREF = "smscode_ntfy_settings"

    private fun prefs(): SharedPreferences =
        appContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    var autoCopySmsCode: Boolean
        get() = prefs().getBoolean("auto_copy_sms_code", true)
        set(v) = prefs().edit().putBoolean("auto_copy_sms_code", v).apply()

    /** 前台保活默认关闭：只有用户主动打开时才拉前台服务，也才去要通知权限 */
    var foregroundKeepAlive: Boolean
        get() = prefs().getBoolean("foreground_keep_alive", false)
        set(v) = prefs().edit().putBoolean("foreground_keep_alive", v).apply()

    var bootStart: Boolean
        get() = prefs().getBoolean("boot_start", true)
        set(v) = prefs().edit().putBoolean("boot_start", v).apply()

    /**
     * 是否已经自动弹过一次「忽略电池优化」系统弹窗。
     * 只自动弹一次：用户点了拒绝还每次启动都弹就太烦了，界面上那个按钮留着可以手动补。
     */
    var askedBattery: Boolean
        get() = prefs().getBoolean("asked_battery", false)
        set(v) = prefs().edit().putBoolean("asked_battery", v).apply()
}
