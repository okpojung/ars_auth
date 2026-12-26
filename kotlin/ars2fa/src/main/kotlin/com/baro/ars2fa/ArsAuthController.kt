package com.baro.ars2fa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** 진행 단계. */
enum class ArsAuthPhase { IDLE, STARTING, WAITING_CALL, FINISHED }

/** 컨트롤러 상태 (화면은 이것만 보고 그린다). */
data class ArsAuthState(
    val phase: ArsAuthPhase = ArsAuthPhase.IDLE,
    val session: ArsSession? = null,
    val lastState: ArsSessionState? = null,
    val result: ArsResult? = null,
)

/**
 * 인증 흐름: 세션 생성 → 바로 발신 → 상태 폴링 → 결과 (Flutter `ArsAuthController`).
 * UI와 분리되어 있어 직접 써도 되고 [LoginArsView]/[LoginArsActivity]가 내부에서 씁니다.
 *
 * 메인 스레드에서 쓰세요. [scope]를 넘기지 않으면 자체 MainScope를 만들고 [close]에서 정리합니다.
 */
class ArsAuthController @JvmOverloads constructor(
    val config: Ars2faConfig,
    val dialer: ArsDialer,
    val client: Ars2faClient = Ars2faClient(config),
    scope: CoroutineScope? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** 상태가 바뀔 때 (Java용). 메인 스레드에서 불린다. */
    fun interface Listener {
        fun onStateChanged(state: ArsAuthState)
    }

    /** 최종 결과 콜백 (Java용). */
    fun interface ResultCallback {
        fun onResult(result: ArsResult)
    }

    private val ownsScope = scope == null
    val scope: CoroutineScope = scope ?: MainScope()
    private val _state = MutableStateFlow(ArsAuthState())
    val state: StateFlow<ArsAuthState> = _state.asStateFlow()
    val phase: ArsAuthPhase get() = _state.value.phase

    private val listeners = CopyOnWriteArrayList<Listener>()
    private var done: CompletableDeferred<ArsResult>? = null
    private var pollJob: Job? = null
    private val polling = AtomicBoolean(false)

    fun addListener(l: Listener) = listeners.add(l)
    fun removeListener(l: Listener) = listeners.remove(l)

    /** 남은 시간 (서버 시계 기준, ms). 대기 중이 아니면 null. */
    fun remainingMillis(): Long? =
        if (phase == ArsAuthPhase.WAITING_CALL) _state.value.session?.remainingMillis(clock()) else null

    /** 인증을 시작하고 최종 결과를 돌려준다. 이미 진행 중이면 같은 결과를 기다린다. */
    fun start(): Deferred<ArsResult> {
        val running = done
        if (running != null && (phase == ArsAuthPhase.STARTING || phase == ArsAuthPhase.WAITING_CALL)) return running
        val d = CompletableDeferred<ArsResult>()
        done = d
        set(ArsAuthState(ArsAuthPhase.STARTING))
        scope.launch { run() }
        return d
    }

    /** Java용: 시작하고 결과를 콜백으로 받는다 (메인 스레드). */
    fun start(callback: ResultCallback) {
        val d = start()
        scope.launch { callback.onResult(d.await()) }
    }

    private suspend fun run() {
        try {
            var proof: IntegrityProof? = null
            config.integrityProvider?.let { provider ->
                val nonce = client.integrityChallenge()
                proof = suspendCancellableCoroutine { c ->
                    provider.provide(nonce) { p -> if (c.isActive) c.resume(p) }
                }
            }
            val s = client.createSession(proof = proof)
            if (phase != ArsAuthPhase.STARTING) { // 사용자가 그 사이에 취소함
                runCatching { client.cancel(s.sessionId) }
                return
            }
            set(_state.value.copy(phase = ArsAuthPhase.WAITING_CALL, session = s))
            val dialed = dialer.dial(s.dialUri)
            if (phase != ArsAuthPhase.WAITING_CALL) return
            if (!dialed) {
                safeCancel()
                finish(ArsResult.failed(sessionId = s.sessionId, reason = "dial_failed"))
                return
            }
            pollJob = scope.launch {
                while (isActive && phase == ArsAuthPhase.WAITING_CALL) {
                    delay(config.pollIntervalMillis)
                    checkNow()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Ars2faException) {
            finish(ArsResult.failed(sessionId = _state.value.session?.sessionId, errorCode = e.code))
        } catch (_: Exception) {
            finish(ArsResult.failed(sessionId = _state.value.session?.sessionId, errorCode = "NETWORK_ERROR"))
        }
    }

    /** 즉시 상태를 확인한다 (앱이 포그라운드로 돌아왔을 때 등). */
    suspend fun checkNow() {
        val s = _state.value.session ?: return
        if (phase != ArsAuthPhase.WAITING_CALL || !polling.compareAndSet(false, true)) return
        try {
            // safety net: 서버는 창이 끝난 뒤 약 20초 안에 판정한다. 영원히 폴링하지 않는다.
            if (clock() + s.clockOffsetMillis > s.expiresAtMillis + 90_000) {
                finish(ArsResult.failed(sessionId = s.sessionId, reason = "timeout"))
                return
            }
            val st = client.status(s.sessionId)
            if (phase != ArsAuthPhase.WAITING_CALL) return
            when {
                st.status == ArsSessionStatus.VERIFIED -> finish(ArsResult.verified(st))
                st.status.isFinal -> finish(
                    ArsResult.failed(sessionId = s.sessionId, reason = st.failReason ?: st.status.name.lowercase()),
                )
                else -> set(_state.value.copy(lastState = st))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Ars2faException) {
            if (e.statusCode == 404 || e.statusCode == 401 || e.statusCode == 403) {
                finish(ArsResult.failed(sessionId = s.sessionId, errorCode = e.code))
            }
            // 일시적 네트워크 오류는 다음 폴링에서 재시도
        } catch (_: Exception) {
            // 응답 형식 오류 등도 다음 폴링에서 재시도
        } finally {
            polling.set(false)
        }
    }

    /** Java/onResume용. */
    fun checkNowAsync(): Job = scope.launch { checkNow() }

    /** 사용자가 중단. 서버 세션도 취소한다. */
    suspend fun cancel() {
        if (phase == ArsAuthPhase.FINISHED || phase == ArsAuthPhase.IDLE) return
        val id = _state.value.session?.sessionId
        safeCancel()
        finish(ArsResult.failed(sessionId = id, reason = "canceled_by_client"))
    }

    /** Java/버튼용. */
    fun cancelAsync(): Job = scope.launch { cancel() }

    private suspend fun safeCancel() {
        val s = _state.value.session ?: return
        try {
            client.cancel(s.sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun finish(r: ArsResult) {
        if (phase == ArsAuthPhase.FINISHED) return
        pollJob?.cancel()
        set(_state.value.copy(phase = ArsAuthPhase.FINISHED, result = r))
        done?.let { if (!it.isCompleted) it.complete(r) }
    }

    private fun set(s: ArsAuthState) {
        _state.value = s
        listeners.forEach { it.onStateChanged(s) }
    }

    /**
     * 화면이 닫힐 때: 진행 중이면 서버 세션을 백그라운드에서 취소하고(결과는 canceled_by_client) [close]한다.
     */
    fun dispose() {
        val s = _state.value
        if (s.phase == ArsAuthPhase.STARTING || s.phase == ArsAuthPhase.WAITING_CALL) {
            val id = s.session?.sessionId
            if (id != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { client.cancel(id) } }
            }
            finish(ArsResult.failed(sessionId = id, reason = "canceled_by_client"))
        }
        close()
    }

    /** 폴링을 멈추고 리스너를 지운다. 자체 scope면 함께 정리한다. */
    fun close() {
        pollJob?.cancel()
        listeners.clear()
        if (ownsScope) scope.cancel()
    }
}
