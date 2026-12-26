package com.baro.ars2fa

/** 무결성 증명 (Play Integrity 토큰). */
class IntegrityProof private constructor(private val fields: Map<String, String>) {
    fun toMap(): Map<String, String> = fields.toMap()

    companion object {
        /** [nonce]로 요청한 Play Integrity 토큰. */
        @JvmStatic
        fun android(nonce: String, token: String) =
            IntegrityProof(mapOf("integrity_nonce" to nonce, "integrity_token" to token))
    }
}

/** 증명 결과를 돌려주는 콜백. null이면 증명 없이 진행합니다(서버 정책이 ENFORCE면 거절). */
fun interface IntegrityCallback {
    fun onResult(proof: IntegrityProof?)
}

/**
 * 서버가 준 1회용 nonce로 무결성 증명을 만들어 돌려주는 호스트 앱 훅.
 * Java에서도 구현할 수 있도록 콜백 방식입니다. 콜백은 아무 스레드에서 한 번 부르세요.
 */
fun interface IntegrityProvider {
    fun provide(nonce: String, callback: IntegrityCallback)
}

/**
 * SDK 설정 (Flutter `Ars2faConfig`와 같은 항목).
 *
 * @property apiKey 발급받은 API Key. 소스에 그대로 넣지 말고 빌드 설정/원격 설정으로 주입하세요.
 * @property mobileAppName 신청 시 등록한 앱 이름 (`mobile_app_name`).
 * @property packageName Android 패키지명 (등록값과 같아야 함).
 * @property purpose 인증 목적 (40자 이내, 관리 화면에 표시).
 * @property expectedPhone 이미 아는 회원 번호를 확인할 때만. 다른 번호로 걸면 `phone_mismatch`.
 * @property type 통화 방식. 0 = 1번 누르기 없이 연결되면 바로 완료, 1 = 안내 후 1번 누르기, null = 콘솔 앱 설정.
 * @property useDirectCall 전화 권한(CALL_PHONE)이 있거나 허용되면 다이얼러를 거치지 않고 바로 발신. false면 항상 다이얼러.
 */
class Ars2faConfig @JvmOverloads constructor(
    val apiKey: String,
    val mobileAppName: String,
    val packageName: String? = null,
    val baseUrl: String = DEFAULT_BASE_URL,
    val purpose: String? = null,
    val expectedPhone: String? = null,
    val appsid: String? = null,
    val type: Int? = null,
    val integrityProvider: IntegrityProvider? = null,
    val pollIntervalMillis: Long = 1_500,
    val requestTimeoutMillis: Long = 15_000,
    val useDirectCall: Boolean = true,
) {
    init {
        require(type == null || type == 0 || type == 1) { "type은 0, 1 또는 null입니다." }
        require(pollIntervalMillis > 0 && requestTimeoutMillis > 0)
    }

    /** 이 SDK는 Android 전용입니다. */
    val clientPlatform: String get() = "ANDROID"

    /** 모든 요청에 붙는 앱 식별 정보 (api_key 는 Authorization 헤더로 보냄). */
    fun identity(): Map<String, Any> = buildMap {
        put("mobile_app_name", mobileAppName)
        put("client_platform", clientPlatform)
        packageName?.let { put("package_name", it) }
    }

    /** API Key는 출력하지 않습니다. */
    override fun toString() = "Ars2faConfig($mobileAppName, ${packageName ?: "-"}, $baseUrl, type=${type ?: "-"})"

    /** Java용 빌더. */
    class Builder(private val apiKey: String, private val mobileAppName: String) {
        private var packageName: String? = null
        private var baseUrl = DEFAULT_BASE_URL
        private var purpose: String? = null
        private var expectedPhone: String? = null
        private var appsid: String? = null
        private var type: Int? = null
        private var integrityProvider: IntegrityProvider? = null
        private var pollIntervalMillis = 1_500L
        private var requestTimeoutMillis = 15_000L
        private var useDirectCall = true

        fun packageName(v: String?) = apply { packageName = v }
        fun baseUrl(v: String) = apply { baseUrl = v }
        fun purpose(v: String?) = apply { purpose = v }
        fun expectedPhone(v: String?) = apply { expectedPhone = v }
        fun appsid(v: String?) = apply { appsid = v }
        fun type(v: Int?) = apply { type = v }
        fun integrityProvider(v: IntegrityProvider?) = apply { integrityProvider = v }
        fun pollIntervalMillis(v: Long) = apply { pollIntervalMillis = v }
        fun requestTimeoutMillis(v: Long) = apply { requestTimeoutMillis = v }
        fun useDirectCall(v: Boolean) = apply { useDirectCall = v }
        fun build() = Ars2faConfig(
            apiKey, mobileAppName, packageName, baseUrl, purpose, expectedPhone, appsid, type,
            integrityProvider, pollIntervalMillis, requestTimeoutMillis, useDirectCall,
        )
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://ars2fa.baro.me"
    }
}
