@file:JvmName("Ars2faModels")

package com.baro.ars2fa

import org.json.JSONObject
import java.util.GregorianCalendar
import java.util.TimeZone

/** 세션 상태 (서버 `status`). */
enum class ArsSessionStatus(val wire: String) {
    PENDING("PENDING"),
    CALL_CONFIRMED("CALL_CONFIRMED"),
    VERIFIED("VERIFIED"),
    FAILED("FAILED"),
    EXPIRED("EXPIRED"),
    CANCELED("CANCELED"),
    UNKNOWN("");

    /** 더 이상 바뀌지 않는 최종 상태인지. */
    val isFinal: Boolean get() = this == VERIFIED || this == FAILED || this == EXPIRED || this == CANCELED

    companion object {
        @JvmStatic
        fun parse(v: String?): ArsSessionStatus = entries.firstOrNull { it != UNKNOWN && it.wire == v } ?: UNKNOWN
    }
}

/** 서버 실패 사유 코드와 사용자에게 보여줄 한국어 문구. */
object ArsFailReason {
    @JvmField
    val labels: Map<String, String> = mapOf(
        "hidden_caller" to "발신번호가 숨겨져 있습니다. 발신번호 표시를 켜고 다시 시도해 주세요.",
        "not_mobile" to "휴대폰으로만 인증할 수 있습니다.",
        "not_confirmed" to "안내에 따라 번호를 누르지 않았습니다.",
        "no_authlog" to "통신사 확인이 되지 않았습니다. 다시 시도해 주세요.",
        "no_session" to "진행 중인 인증이 없습니다.",
        "multiple_calls" to "같은 번호로 여러 통의 전화가 걸려 인증을 중단했습니다.",
        "second_call" to "이미 처리된 인증입니다.",
        "phone_mismatch" to "요청한 휴대폰 번호와 다른 번호로 전화했습니다.",
        "timeout" to "인증 시간이 지났습니다.",
        "canceled_by_client" to "인증을 취소했습니다.",
        "pool_mismatch" to "인증 회선이 일치하지 않습니다.",
        "pc_code_wrong" to "인증번호가 틀렸습니다.",
        "code_timeout" to "인증번호 입력 시간이 지났습니다.",
        "invalid_access" to "인증 요청이 아닌 전화입니다.",
        // SDK 자체 사유
        "dial_failed" to "전화를 걸 수 없습니다.",
        "network_error" to "네트워크 오류가 발생했습니다.",
    )

    @JvmStatic
    fun label(code: String?): String = labels[code] ?: "인증에 실패했습니다${if (code == null) "" else " ($code)"}."
}

/** API 오류 코드 문구. */
object Ars2faErrorText {
    @JvmStatic
    fun of(code: String): String = when (code) {
        "NO_NUMBER_AVAILABLE" -> "지금은 인증 요청이 많습니다. 잠시 후 다시 시도해 주세요."
        "CARRIER_UNAVAILABLE" -> "인증 번호를 준비하지 못했습니다. 잠시 후 다시 시도해 주세요."
        "APP_INTEGRITY_FAILED" -> "앱 무결성 확인에 실패했습니다. 스토어에서 받은 정식 앱인지 확인해 주세요."
        "NETWORK_ERROR" -> "네트워크 연결을 확인해 주세요."
        else -> "인증을 시작할 수 없습니다 ($code)."
    }
}

internal fun JSONObject.str(key: String): String? = opt(key) as? String

/** POST /v1/ars/sessions 응답 (APP 모드). */
class ArsSession(
    val sessionId: String,
    val status: ArsSessionStatus,
    /** 앱이 직접 거는 번호. **화면에 표시하거나 로그에 남기지 마세요.** */
    val dialNumber: String?,
    /** `tel:0507-....` 형식. */
    val dialUri: String,
    /** 만료 시각 (epoch ms, 서버 시계). */
    val expiresAtMillis: Long,
    val expiresIn: Int,
    val displayName: String,
    val notice: String,
    val integrity: String,
    /** true: 안내 후 1번을 눌러야 함 / false: 누를 필요 없이 바로 판정 (앱별 서버 설정). */
    val confirmKey: Boolean = true,
    /** 서버 시계 - 기기 시계 (ms). 남은 시간 계산에 사용. */
    val clockOffsetMillis: Long = 0,
) {
    /** 서버 시계 기준 남은 시간 (ms). */
    @JvmOverloads
    fun remainingMillis(nowMillis: Long = System.currentTimeMillis()): Long =
        (expiresAtMillis - (nowMillis + clockOffsetMillis)).coerceAtLeast(0)

    override fun toString() = "ArsSession($sessionId, $status)" // 번호는 출력하지 않음

    companion object {
        @JvmStatic
        @JvmOverloads
        fun fromJson(j: JSONObject, receivedAtMillis: Long = System.currentTimeMillis()): ArsSession {
            val dialNumber = j.str("dial_number")
            val dialUri = j.str("dial_uri") ?: dialNumber?.let { "tel:$it" } ?: ""
            require(dialUri.isNotEmpty()) { "dial_uri missing (PC mode session?)" }
            return ArsSession(
                sessionId = requireNotNull(j.str("session_id")) { "session_id missing" },
                status = ArsSessionStatus.parse(j.str("status")),
                dialNumber = dialNumber,
                dialUri = dialUri,
                expiresAtMillis = requireNotNull(Iso8601.parseMillis(j.str("expires_at"))) { "expires_at missing" },
                expiresIn = (j.opt("expires_in") as? Number)?.toInt() ?: 30,
                displayName = j.str("display_name") ?: "",
                notice = j.str("notice") ?: "",
                integrity = j.str("integrity") ?: "NOT_PROVIDED",
                confirmKey = j.opt("confirm_key") as? Boolean ?: true,
                clockOffsetMillis = serverOffsetMillis(j.str("server_time"), receivedAtMillis),
            )
        }
    }
}

/** POST /v1/ars/sessions/status 응답. */
class ArsSessionState(
    val sessionId: String,
    val status: ArsSessionStatus,
    val failReason: String? = null,
    /** 통신사가 확인한 휴대폰 번호 (VERIFIED일 때만). */
    val phone: String? = null,
    val phoneMasked: String? = null,
    val expiresAtMillis: Long? = null,
) {
    override fun toString() = "ArsSessionState($sessionId, $status, ${failReason ?: "-"}, ${phoneMasked ?: "-"})"

    companion object {
        @JvmStatic
        fun fromJson(j: JSONObject) = ArsSessionState(
            sessionId = requireNotNull(j.str("session_id")) { "session_id missing" },
            status = ArsSessionStatus.parse(j.str("status")),
            failReason = j.str("fail_reason"),
            phone = j.str("phone"),
            phoneMasked = j.str("phone_masked"),
            expiresAtMillis = Iso8601.parseMillis(j.str("expires_at")),
        )
    }
}

/** 인증 결과 (콜백 / Activity 결과). */
class ArsResult internal constructor(
    val success: Boolean,
    val sessionId: String? = null,
    /** 인증된 휴대폰 번호 (숫자만, 예: 01012345678). 성공 시에만. 로그에 남기지 마세요. */
    val phone: String? = null,
    val phoneMasked: String? = null,
    /** 실패 사유 코드 (`fail_reason` 또는 SDK 사유). */
    val reason: String? = null,
    /** API 오류 코드 (예: NO_NUMBER_AVAILABLE, CARRIER_UNAVAILABLE, HTTP_401). */
    val errorCode: String? = null,
) {
    /** 사용자에게 보여줄 문구. */
    val message: String
        get() = when {
            success -> "인증되었습니다."
            errorCode != null -> Ars2faErrorText.of(errorCode)
            else -> ArsFailReason.label(reason)
        }

    override fun toString() =
        if (success) "ArsResult(success, ${phoneMasked ?: "-"})"
        else "ArsResult(fail, reason=${reason ?: "-"}, error=${errorCode ?: "-"})"

    companion object {
        @JvmStatic
        fun verified(s: ArsSessionState) =
            ArsResult(success = true, sessionId = s.sessionId, phone = s.phone, phoneMasked = s.phoneMasked)

        @JvmStatic
        @JvmOverloads
        fun failed(sessionId: String? = null, reason: String? = null, errorCode: String? = null) =
            ArsResult(success = false, sessionId = sessionId, reason = reason, errorCode = errorCode)
    }
}

/** `server_time`(ISO)과 수신 시각으로 서버-기기 시계 차(ms)를 구한다. */
fun serverOffsetMillis(serverTime: String?, receivedAtMillis: Long): Long =
    Iso8601.parseMillis(serverTime)?.let { it - receivedAtMillis } ?: 0

/** minSdk 21에서도 쓰도록 java.time 없이 ISO-8601 UTC/오프셋 시각을 읽는다. 시간대가 없으면 UTC로 본다. */
internal object Iso8601 {
    private val re = Regex(
        """^(\d{4})-(\d{2})-(\d{2})[Tt ](\d{2}):(\d{2}):(\d{2})(?:[.,](\d{1,9}))?(Z|z|[+-]\d{2}:?\d{2})?$""",
    )

    fun parseMillis(s: String?): Long? {
        val g = re.matchEntire(s?.trim() ?: return null)?.groupValues ?: return null
        return try {
            val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
                isLenient = false
                clear()
                set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            }
            var ms = cal.timeInMillis + g[7].padEnd(3, '0').take(3).toLong()
            val z = g[8]
            if (z.isNotEmpty() && z != "Z" && z != "z") {
                val d = z.substring(1).replace(":", "")
                val offset = (d.substring(0, 2).toLong() * 60 + d.substring(2, 4).toLong()) * 60_000
                ms -= if (z[0] == '-') -offset else offset
            }
            ms
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
