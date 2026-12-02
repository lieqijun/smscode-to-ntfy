# 极简 ntfy 转发 App（纯框架实现）
# 保留本应用全部类与成员，避免误删
-keepattributes *Annotation*
-keep class com.lieqijun.smscodetontfy.** { *; }

# 清单组件（Activity/Receiver/Service）R8 会自动保留，这里兜底
-keep public class * extends android.app.Activity
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.app.Service
