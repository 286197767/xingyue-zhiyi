package com.xingyue.zhiyi

import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.xingyue.zhiyi.databinding.ActivityMainBinding
import com.xingyue.zhiyi.service.CaptureService
import com.xingyue.zhiyi.service.ServiceState
import com.xingyue.zhiyi.translate.TranslationEngines
import com.xingyue.zhiyi.util.Permissions
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    /** 系统投屏授权回调：拿到 resultCode 与 data 后交给服务 */
    private val requestProjection = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, result.resultCode, data)
            binding.tvStatus.text = getString(R.string.status_running)
        } else {
            Toast.makeText(this, "已取消屏幕录制授权", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnGrantOverlay.setOnClickListener {
            Permissions.openOverlaySettings(this)
        }

        binding.btnStart.setOnClickListener {
            // 悬浮窗权限必须先有，否则服务里 addView 会直接崩
            if (!Permissions.canDrawOverlays(this)) {
                Toast.makeText(this, "请先开启悬浮窗权限", Toast.LENGTH_SHORT).show()
                Permissions.openOverlaySettings(this)
                return@setOnClickListener
            }
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            // Android 14+ 默认会让用户选择「单个应用」共享，而单应用模式下系统会把
            // 其他应用的悬浮窗强制隐藏（mIsForceHiddenNonSystemOverlayWindow），
            // 悬浮球会直接看不见。这里显式要求整个屏幕，绕开那个限制。
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
            requestProjection.launch(intent)
        }

        binding.btnStop.setOnClickListener {
            CaptureService.stop(this)
            binding.tvStatus.text = getString(R.string.status_idle)
        }

        binding.btnTest.setOnClickListener { runTestTranslate() }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        binding.btnVocabulary.setOnClickListener {
            startActivity(Intent(this, VocabularyActivity::class.java))
        }

        observeServiceState()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionUi()
    }

    private fun refreshPermissionUi() {
        val granted = Permissions.canDrawOverlays(this)
        binding.tvOverlayPermission.text = getString(
            if (granted) R.string.permission_granted else R.string.permission_not_granted
        )
        binding.btnGrantOverlay.isEnabled = !granted
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CaptureService.state.collect(::renderState)
            }
        }
    }

    private fun renderState(state: ServiceState) {
        binding.tvStatus.text = when (state) {
            ServiceState.Idle -> getString(R.string.status_idle)
            ServiceState.Capturing -> getString(R.string.status_capturing)
            ServiceState.Recognizing -> getString(R.string.status_recognizing)
            ServiceState.Translating -> getString(R.string.status_translating)
            ServiceState.NoText -> getString(R.string.status_no_text)
            is ServiceState.LookingUp -> "正在查「${state.word}」"
            is ServiceState.Done -> getString(R.string.status_running)
            is ServiceState.Error -> getString(R.string.status_error, state.message)
        }
        if (state is ServiceState.Done) {
            binding.tvResult.text = state.text
        }
    }

    /** 在没有接自己的接口前，这里能直接验证网络链路是否通 */
    private fun runTestTranslate() {
        binding.tvStatus.text = getString(R.string.status_translating)
        lifecycleScope.launch {
            runCatching {
                TranslationEngines.create(configProvider = { (application as App).settings.load() })
                    .translate(listOf("Hello, world", "星月知义"))
            }
                .onSuccess { result ->
                    binding.tvResult.text = result.joinToString("\n")
                    binding.tvStatus.text = "翻译接口已连通"
                }
                .onFailure { e ->
                    binding.tvStatus.text = getString(
                        R.string.status_error,
                        e.message ?: e.javaClass.simpleName
                    )
                }
        }
    }
}
