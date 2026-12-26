package com.baro.ars2fa

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 간단 사용: 인증 화면을 띄우고 결과를 돌려받는다 (Flutter `Ars2fa.authenticate`).
 *
 * ```kotlin
 * private val auth = registerForActivityResult(Ars2fa.Contract()) { r -> ... } // r == null 이면 사용자가 닫음
 * auth.launch(config)
 * ```
 */
object Ars2fa {
    const val DEFAULT_TITLE = "휴대폰 인증"
    internal const val EXTRA_CONFIG_KEY = "com.baro.ars2fa.CONFIG_KEY"
    internal const val EXTRA_AUTO_START = "com.baro.ars2fa.AUTO_START"
    internal const val EXTRA_TITLE = "com.baro.ars2fa.TITLE"
    private const val EXTRA_SUCCESS = "com.baro.ars2fa.SUCCESS"
    private const val EXTRA_SESSION = "com.baro.ars2fa.SESSION_ID"
    private const val EXTRA_PHONE = "com.baro.ars2fa.PHONE"
    private const val EXTRA_MASKED = "com.baro.ars2fa.PHONE_MASKED"
    private const val EXTRA_REASON = "com.baro.ars2fa.REASON"
    private const val EXTRA_ERROR = "com.baro.ars2fa.ERROR_CODE"

    // 설정(API Key, 콜백)은 Intent에 넣지 않고 프로세스 안에만 둔다.
    private val pending = ConcurrentHashMap<String, Ars2faConfig>()

    /**
     * 인증 화면 Intent (Java의 `startActivityForResult`용). 결과는 [resultFrom]으로 읽는다.
     * @param autoStart true면 화면이 열리자마자 발신
     */
    @JvmStatic
    @JvmOverloads
    fun intent(context: Context, config: Ars2faConfig, autoStart: Boolean = true, title: String = DEFAULT_TITLE): Intent {
        val key = UUID.randomUUID().toString()
        pending[key] = config
        return Intent(context, LoginArsActivity::class.java)
            .putExtra(EXTRA_CONFIG_KEY, key)
            .putExtra(EXTRA_AUTO_START, autoStart)
            .putExtra(EXTRA_TITLE, title)
    }

    /** 결과를 읽는다. 사용자가 결과 없이 닫았으면 null. */
    @JvmStatic
    fun resultFrom(resultCode: Int, data: Intent?): ArsResult? {
        if (resultCode != Activity.RESULT_OK || data == null || !data.hasExtra(EXTRA_SUCCESS)) return null
        return ArsResult(
            success = data.getBooleanExtra(EXTRA_SUCCESS, false),
            sessionId = data.getStringExtra(EXTRA_SESSION),
            phone = data.getStringExtra(EXTRA_PHONE),
            phoneMasked = data.getStringExtra(EXTRA_MASKED),
            reason = data.getStringExtra(EXTRA_REASON),
            errorCode = data.getStringExtra(EXTRA_ERROR),
        )
    }

    internal fun toIntent(r: ArsResult): Intent = Intent()
        .putExtra(EXTRA_SUCCESS, r.success)
        .putExtra(EXTRA_SESSION, r.sessionId)
        .putExtra(EXTRA_PHONE, r.phone)
        .putExtra(EXTRA_MASKED, r.phoneMasked)
        .putExtra(EXTRA_REASON, r.reason)
        .putExtra(EXTRA_ERROR, r.errorCode)

    internal fun config(key: String?): Ars2faConfig? = key?.let { pending[it] }

    internal fun release(key: String?) {
        if (key != null) pending.remove(key)
    }

    /** Activity Result API용 계약. 입력은 설정, 출력은 결과(닫았으면 null). */
    class Contract @JvmOverloads constructor(
        private val autoStart: Boolean = true,
        private val title: String = DEFAULT_TITLE,
    ) : ActivityResultContract<Ars2faConfig, ArsResult?>() {
        override fun createIntent(context: Context, input: Ars2faConfig): Intent = intent(context, input, autoStart, title)
        override fun parseResult(resultCode: Int, intent: Intent?): ArsResult? = resultFrom(resultCode, intent)
    }
}
