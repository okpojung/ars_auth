package com.baro.ars2fa.sample

import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.baro.ars2fa.Ars2fa
import com.baro.ars2fa.Ars2faConfig

/** 예제: [휴대폰 인증]을 누르면 SDK 인증 화면이 열리고 결과를 받습니다. */
class MainActivity : ComponentActivity() {
    private lateinit var status: TextView

    private val auth = registerForActivityResult(Ars2fa.Contract()) { r ->
        status.text = when {
            r == null -> "닫았습니다."
            r.success -> "인증 성공: ${r.phoneMasked}"
            else -> "인증 실패: ${r.message}"
        }
        // r.phone (성공 시 전체 번호)은 서버로 보내 회원 확인에 쓰고 로그에는 남기지 마세요.
    }

    private val config by lazy {
        Ars2faConfig(
            apiKey = BuildConfig.ARS2FA_API_KEY,
            mobileAppName = BuildConfig.ARS2FA_APP_NAME,
            packageName = packageName,
            purpose = "로그인",
            // -PARS2FA_TYPE=0 (1번 누르기 없음) / 1 (1번 누르기). 지정하지 않으면 콘솔 앱 설정.
            type = BuildConfig.ARS2FA_TYPE.toIntOrNull(),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "ars2fa SDK 예제"
        status = TextView(this).apply {
            text = if (BuildConfig.ARS2FA_API_KEY.isEmpty()) "ARS2FA_API_KEY 없이 빌드했습니다." else "아직 인증하지 않았습니다."
            gravity = Gravity.CENTER
        }
        val button = Button(this).apply {
            text = "휴대폰 인증"
            setOnClickListener { auth.launch(config) }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(status)
            addView(button)
        })
    }
}