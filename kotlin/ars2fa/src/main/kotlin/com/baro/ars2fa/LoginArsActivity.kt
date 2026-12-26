package com.baro.ars2fa

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback

/**
 * 인증 화면 Activity. 직접 띄우지 말고 [Ars2fa.Contract] 또는 [Ars2fa.intent]를 쓰세요.
 * 성공하면 바로 결과를 돌려주며 닫히고, 실패하면 [다시 시도]/[닫기]를 보여 줍니다.
 * 대기 중 뒤로 가기는 서버 세션을 취소하고 닫습니다.
 */
class LoginArsActivity : ComponentActivity() {
    private val permission = CallPermissionRequester(this)
    private var configKey: String? = null
    private var controller: ArsAuthController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configKey = intent.getStringExtra(Ars2fa.EXTRA_CONFIG_KEY)
        val config = Ars2fa.config(configKey)
        if (config == null) { // 프로세스가 다시 시작되어 설정을 잃음 (API Key는 Intent에 넣지 않는다)
            finishWith(ArsResult.failed(errorCode = "CONFIG_LOST"))
            return
        }
        title = intent.getStringExtra(Ars2fa.EXTRA_TITLE) ?: Ars2fa.DEFAULT_TITLE
        val c = ArsAuthController(config, DefaultArsDialer(this, config.useDirectCall, permission))
        controller = c
        val view = LoginArsView(this).apply {
            closeEnabled = true
            bind(c)
            listener = object : LoginArsView.Listener {
                override fun onAuthComplete(result: ArsResult) = finishWith(result)
                override fun onClose(result: ArsResult?) = finishWith(result)
            }
        }
        // Android 15+는 edge-to-edge가 강제되어 내용이 상태 표시줄·제목 줄 아래로 들어간다. 시스템 인셋만큼 띄운다.
        setContentView(android.widget.FrameLayout(this).apply { fitsSystemWindows = true; addView(view) })
        onBackPressedDispatcher.addCallback(this) {
            if (c.phase == ArsAuthPhase.WAITING_CALL || c.phase == ArsAuthPhase.STARTING) {
                c.cancelAsync().invokeOnCompletion { runOnUiThread { finishWith(c.state.value.result) } }
            } else {
                finishWith(c.state.value.result)
            }
        }
        if (savedInstanceState == null && intent.getBooleanExtra(Ars2fa.EXTRA_AUTO_START, true)) view.start()
    }

    override fun onResume() {
        super.onResume()
        // 전화 앱에서 돌아오면 바로 확인
        controller?.checkNowAsync()
    }

    private fun finishWith(r: ArsResult?) {
        if (isFinishing) return
        if (r == null) setResult(Activity.RESULT_CANCELED) else setResult(Activity.RESULT_OK, Ars2fa.toIntent(r))
        finish()
    }

    override fun onDestroy() {
        if (isFinishing) {
            controller?.dispose()
            Ars2fa.release(configKey)
        }
        super.onDestroy()
    }
}
