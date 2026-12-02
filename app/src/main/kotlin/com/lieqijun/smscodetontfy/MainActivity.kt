package com.lieqijun.smscodetontfy

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.Toast
import com.lieqijun.smscodetontfy.data.AppSettings
import com.lieqijun.smscodetontfy.data.ConfigStore
import com.lieqijun.smscodetontfy.data.NtfyConfig
import com.lieqijun.smscodetontfy.databinding.ActivityMainBinding
import com.lieqijun.smscodetontfy.service.KeepAliveService
import com.lieqijun.smscodetontfy.util.ClientCertCrypto
import com.lieqijun.smscodetontfy.util.ClientCertUtils
import com.lieqijun.smscodetontfy.util.NtfySender
import java.io.ByteArrayOutputStream

class MainActivity : Activity() {
    private lateinit var binding: ActivityMainBinding
    private var clientCertEnc: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 加载配置
        ConfigStore.load(this)?.let { cfg ->
            binding.etServer.setText(cfg.server)
            binding.etTopic.setText(cfg.topic)
            binding.etToken.setText(cfg.token)
            clientCertEnc = cfg.clientCert
            binding.swMtls.isChecked = cfg.clientCert.isNotEmpty()
            updateCertStatus()
        }

        // 加载设置
        binding.swAutoCopy.isChecked = AppSettings.autoCopySmsCode
        binding.swKeepAlive.isChecked = AppSettings.foregroundKeepAlive
        binding.swBoot.isChecked = AppSettings.bootStart

        // 设置开关
        binding.swAutoCopy.setOnCheckedChangeListener { _, isChecked ->
            AppSettings.autoCopySmsCode = isChecked
        }
        binding.swKeepAlive.setOnCheckedChangeListener { _, isChecked ->
            AppSettings.foregroundKeepAlive = isChecked
            syncKeepAlive()
            // 通知权限只在打开前台保活时才要：没它通知不显示，但服务照样能跑，
            // 所以没必要在首次启动就拦着用户
            if (isChecked) requestNotificationPermission()
        }
        binding.swBoot.setOnCheckedChangeListener { _, isChecked ->
            AppSettings.bootStart = isChecked
        }

        // mTLS 证书
        binding.swMtls.setOnCheckedChangeListener { _, isChecked ->
            binding.btnImportCert.isEnabled = isChecked
            if (!isChecked) {
                clientCertEnc = ""
                updateCertStatus()
            }
        }
        binding.btnImportCert.isEnabled = binding.swMtls.isChecked
        binding.btnImportCert.setOnClickListener { launchCertPicker() }

        // 保存 / 测试
        binding.btnSave.setOnClickListener { save() }
        binding.btnTest.setOnClickListener { testSend() }

        // 电池优化白名单：已通过就隐藏，和通知权限同一套交互
        binding.btnBattery.setOnClickListener { requestIgnoreBattery() }

        requestNeededPermissions()
        syncKeepAlive()
        refreshBatteryButton()
    }

    override fun onResume() {
        super.onResume()
        // 用户可能刚从电池优化弹窗/设置页返回
        refreshBatteryButton()
    }

    private fun syncKeepAlive() {
        if (AppSettings.foregroundKeepAlive) KeepAliveService.start(this)
        else KeepAliveService.stop(this)
    }

    // ---------- 电池优化 ----------

    /** 低版本没有电池优化白名单，直接当作已通过 */
    private fun ignoringBattery(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun refreshBatteryButton() {
        binding.btnBattery.visibility = if (ignoringBattery()) View.GONE else View.VISIBLE
    }

    private fun requestIgnoreBattery() {
        if (ignoringBattery()) {
            refreshBatteryButton()
            return
        }
        // 优先用系统的「直接申请」弹窗；ROM 拦掉时退回电池优化列表
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                Toast.makeText(this, "在列表里找到「SMS → ntfy」，设为不限制", Toast.LENGTH_LONG).show()
            } catch (e2: Exception) {
                Toast.makeText(this, "系统没有电池优化设置页，去手机管家里手动加白名单", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- 证书导入 ----------

    private fun launchCertPicker() {
        startActivityForResult(
            Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            REQ_PICK_CERT
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_CERT && resultCode == RESULT_OK) {
            data?.data?.let { promptCertPassword(it) }
        }
    }

    private fun updateCertStatus() {
        binding.tvCertStatus.text =
            if (clientCertEnc.isNotEmpty()) "已导入客户端证书" else "未导入证书"
    }

    private fun promptCertPassword(uri: Uri) {
        val input = EditText(this)
        input.hint = "输入 P12 密码"
        AlertDialog.Builder(this)
            .setTitle("导入 mTLS 证书")
            .setView(input)
            .setPositiveButton("确定") { _, _ -> importCert(uri, input.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun importCert(uri: Uri, pwd: String) {
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { readBytes(it) }
                    ?: throw Exception("无法读取文件")
                ClientCertUtils.verifyP12(bytes, pwd)
                val newPwd = ClientCertCrypto.deriveBksPassword()
                val pkcs12 = ClientCertUtils.p12BytesToPkcs12Bytes(bytes, pwd, newPwd)
                val enc = ClientCertCrypto.encrypt(pkcs12)
                clientCertEnc = Base64.encodeToString(enc, Base64.NO_WRAP)
                runOnUiThread {
                    updateCertStatus()
                    Toast.makeText(this, "证书导入成功", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "证书导入失败: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun readBytes(input: java.io.InputStream): ByteArray {
        val buf = ByteArrayOutputStream()
        val tmp = ByteArray(4096)
        var n: Int
        while (input.read(tmp).also { n = it } > 0) buf.write(tmp, 0, n)
        return buf.toByteArray()
    }

    // ---------- 保存 / 测试 ----------

    private fun buildConfig(): NtfyConfig? {
        val server = binding.etServer.text.toString().trim()
        val topic = binding.etTopic.text.toString().trim()
        val token = binding.etToken.text.toString().trim()
        if (server.isEmpty() || topic.isEmpty()) {
            Toast.makeText(this, "地址和主题不能为空", Toast.LENGTH_SHORT).show()
            return null
        }
        if (binding.swMtls.isChecked && clientCertEnc.isEmpty()) {
            Toast.makeText(this, "请先导入 mTLS 证书", Toast.LENGTH_SHORT).show()
            return null
        }
        return NtfyConfig(
            server = server,
            topic = topic,
            token = token,
            clientCert = if (binding.swMtls.isChecked) clientCertEnc else "",
            enabled = true
        )
    }

    private fun save() {
        val cfg = buildConfig() ?: return
        ConfigStore.save(this, cfg)
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    private fun testSend() {
        val cfg = buildConfig() ?: return
        Thread {
            val ok = NtfySender.send(cfg, "这是一条来自 SMS→ntfy 的测试消息")
            runOnUiThread {
                Toast.makeText(
                    this, if (ok) "测试发送成功" else "测试发送失败", Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // ---------- 权限 ----------

    private fun requestNeededPermissions() {
        // 短信权限是硬前提，先要；电池优化排在它后面，避免两个系统弹窗打架
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), REQ_PERM)
        } else {
            // 延迟一点，等界面画完再弹系统弹窗
            binding.root.postDelayed({ autoRequestBattery() }, 300)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) {
            // 不管用户给没给短信权限，电池优化都照样要（转发本身也得有网不被杀）
            autoRequestBattery()
        }
    }

    /**
     * 首次启动自动弹「忽略电池优化」，不用用户手动点按钮。
     * 只自动弹一次：拒绝之后就别每次启动都骚扰，界面上那个按钮留着可以手动补。
     */
    private fun autoRequestBattery() {
        if (ignoringBattery()) {
            refreshBatteryButton()
            return
        }
        if (AppSettings.askedBattery) return
        AppSettings.askedBattery = true
        requestIgnoreBattery()
    }

    /** 通知权限只在打开前台保活时才需要；Android 13 以下没有这个权限 */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
    }

    companion object {
        private const val REQ_PERM = 100
        private const val REQ_PICK_CERT = 200
        private const val REQ_NOTIFY = 300
    }
}
