package com.baro.ars2fa

/**
 * 인증 화면에 보여 줄 내용 (Flutter `LoginARS`와 같은 문구). 화면 그리기와 분리해 단위 테스트한다.
 * 인증 번호(0507…)는 어떤 상태에서도 들어가지 않는다.
 */
internal class ArsScreen(
    val title: String,
    val lines: List<String> = emptyList(),
    val notice: String? = null,
    val countdown: String? = null,
    val showProgress: Boolean = false,
    /** 큰 버튼: 대기 전 "ARS 인증", 실패 후 "다시 시도". */
    val primary: String? = null,
    /** 보조 버튼: 대기 중 "인증 취소", 실패 후 "닫기". */
    val secondary: String? = null,
    /** 결과 표시: true 성공, false 실패, null 없음. */
    val success: Boolean? = null,
) {
    fun allText(): List<String> = listOfNotNull(title, notice, countdown, primary, secondary) + lines

    companion object {
        const val IDLE_TEXT = "아래 버튼을 누르면 인증 전화가 바로 걸립니다.\n" +
            "통화가 연결되면 음성 안내에 따라 진행해 주세요.\n" +
            "휴대폰 번호는 통신사 기록으로 자동 확인되므로 입력할 필요가 없습니다."
        const val PRESS_ONE = "안내가 나오면 1번을 누르세요"
        const val JUST_WAIT = "전화가 연결되면 잠시 기다려 주세요"

        fun of(state: ArsAuthState, remainingMillis: Long?, canClose: Boolean): ArsScreen = when (state.phase) {
            ArsAuthPhase.IDLE -> ArsScreen(title = "발신 ARS 휴대폰 인증", lines = listOf(IDLE_TEXT), primary = "ARS 인증")
            ArsAuthPhase.STARTING -> ArsScreen(title = "", showProgress = true)
            ArsAuthPhase.WAITING_CALL -> {
                val s = state.session
                val left = (remainingMillis ?: 0) / 1000
                ArsScreen(
                    title = "인증 전화 진행 중",
                    lines = listOfNotNull(
                        s?.displayName?.takeIf { it.isNotEmpty() }?.let { "요청한 서비스: $it" },
                        if (s?.confirmKey ?: true) PRESS_ONE else JUST_WAIT,
                    ),
                    notice = s?.notice?.takeIf { it.isNotEmpty() },
                    countdown = if (left > 0) "전화를 걸 수 있는 남은 시간 ${left}초" else "결과를 확인하는 중입니다…",
                    showProgress = true,
                    secondary = "인증 취소",
                )
            }
            ArsAuthPhase.FINISHED -> {
                val r = state.result
                val ok = r?.success ?: false
                ArsScreen(
                    title = if (ok) "인증되었습니다" else "인증에 실패했습니다",
                    lines = listOf(if (ok) r?.phoneMasked ?: "" else r?.message ?: ""),
                    primary = if (ok) null else "다시 시도",
                    secondary = if (!ok && canClose) "닫기" else null,
                    success = ok,
                )
            }
        }
    }
}
