package com.xingyue.zhiyi

import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.xingyue.zhiyi.core.ApiConfig
import com.xingyue.zhiyi.core.AppearanceConfig
import com.xingyue.zhiyi.core.DisplayMode
import com.xingyue.zhiyi.core.TranslationProvider
import com.xingyue.zhiyi.databinding.ActivitySettingsBinding
import com.xingyue.zhiyi.translate.TranslationEngines
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val settings get() = (application as App).settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        loadCurrent()

        binding.rgProvider.setOnCheckedChangeListener { _, _ -> updateGroups() }
        binding.btnSave.setOnClickListener { save() }
        binding.btnTestConnection.setOnClickListener { testConnection() }
        binding.btnBaiduHelp.setOnClickListener { showBaiduGuide() }

        val alphaListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateAlphaLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
        binding.sbBallAlpha.setOnSeekBarChangeListener(alphaListener)
        binding.sbPanelAlpha.setOnSeekBarChangeListener(alphaListener)
    }

    /** 申请教程：把踩过的坑直接写在弹窗里，省得用户自己摸 */
    private fun showBaiduGuide() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.baidu_help_title)
            .setMessage(R.string.baidu_help_body)
            .setPositiveButton(R.string.baidu_help_open) { _, _ ->
                val intent = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://fanyi-api.baidu.com/")
                )
                runCatching { startActivity(intent) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateAlphaLabels() {
        binding.tvBallAlphaLabel.text =
            getString(R.string.settings_ball_alpha_fmt, binding.sbBallAlpha.progress * 100 / 255)
        binding.tvPanelAlphaLabel.text =
            getString(R.string.settings_panel_alpha_fmt, binding.sbPanelAlpha.progress * 100 / 255)
    }

    private fun currentProvider(): TranslationProvider =
        if (binding.rbCustom.isChecked) TranslationProvider.CUSTOM else TranslationProvider.BAIDU

    private fun loadCurrent() {
        val config = settings.load()

        if (config.provider == TranslationProvider.CUSTOM) {
            binding.rbCustom.isChecked = true
        } else {
            binding.rbBaidu.isChecked = true
        }

        binding.etAppId.setText(config.appId)
        binding.etSecretKey.setText(config.secretKey)
        binding.etEndpoint.setText(config.endpoint)
        binding.etApiKey.setText(config.apiKey)
        binding.etSourceLang.setText(config.sourceLang)
        binding.etTargetLang.setText(config.targetLang)

        val appearance = settings.loadAppearance()
        if (appearance.displayMode == DisplayMode.PANEL) {
            binding.rbPanel.isChecked = true
        } else {
            binding.rbOverlay.isChecked = true
        }
        binding.sbBallAlpha.progress = appearance.ballAlpha
        binding.sbPanelAlpha.progress = appearance.panelAlpha
        updateAlphaLabels()

        updateGroups()
    }

    private fun updateGroups() {
        val baidu = currentProvider() == TranslationProvider.BAIDU
        binding.groupBaidu.visibility = if (baidu) View.VISIBLE else View.GONE
        binding.groupCustom.visibility = if (baidu) View.GONE else View.VISIBLE
        // 自定义接口才需要展示协议约定
        binding.tvProtocolHint.visibility = if (baidu) View.GONE else View.VISIBLE
    }

    private fun currentInput(): ApiConfig = ApiConfig(
        provider = currentProvider(),
        appId = binding.etAppId.text?.toString().orEmpty().trim(),
        secretKey = binding.etSecretKey.text?.toString().orEmpty().trim(),
        endpoint = binding.etEndpoint.text?.toString().orEmpty().trim(),
        apiKey = binding.etApiKey.text?.toString().orEmpty().trim(),
        sourceLang = binding.etSourceLang.text?.toString().orEmpty().trim().ifBlank { "auto" },
        targetLang = binding.etTargetLang.text?.toString().orEmpty().trim().ifBlank { "zh" }
    )

    private fun validate(config: ApiConfig): Boolean {
        binding.tilAppId.error = null
        binding.tilEndpoint.error = null

        return when (config.provider) {
            TranslationProvider.BAIDU -> {
                if (config.appId.isBlank() || config.secretKey.isBlank()) {
                    binding.tilAppId.error = getString(R.string.settings_baidu_missing)
                    false
                } else {
                    true
                }
            }

            TranslationProvider.CUSTOM -> {
                val url = config.endpoint
                if (url.isNotBlank() && !url.startsWith("http://") && !url.startsWith("https://")) {
                    binding.tilEndpoint.error = getString(R.string.settings_invalid_url)
                    false
                } else {
                    true
                }
            }
        }
    }

    private fun save() {
        val config = currentInput()
        if (!validate(config)) return
        settings.save(config)

        val previousSize = settings.loadAppearance().ballSizeDp
        settings.saveAppearance(
            AppearanceConfig(
                displayMode = if (binding.rbPanel.isChecked) DisplayMode.PANEL else DisplayMode.OVERLAY,
                ballAlpha = binding.sbBallAlpha.progress,
                panelAlpha = binding.sbPanelAlpha.progress,
                ballSizeDp = previousSize
            )
        )

        Toast.makeText(this, R.string.settings_restart_hint, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun testConnection() {
        val config = currentInput()

        if (!config.isConfigured) {
            binding.tvTestResult.text = getString(R.string.settings_not_configured)
            return
        }
        if (!validate(config)) return

        binding.tvTestResult.text = getString(R.string.settings_testing)

        lifecycleScope.launch {
            runCatching {
                TranslationEngines.create({ config }).translate(listOf("Hello, world"))
            }
                .onSuccess { result ->
                    binding.tvTestResult.text = buildString {
                        append("连接成功\n")
                        append("Hello, world → ")
                        append(result.firstOrNull().orEmpty())
                    }
                }
                .onFailure { e ->
                    binding.tvTestResult.text = "失败：${e.message ?: e.javaClass.simpleName}"
                }
        }
    }
}
