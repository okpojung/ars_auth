package com.baro.ars2fa

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

private val cfg = Ars2faConfig(
    apiKey = "test_key_123",
    mobileAppName = "BS Point",
    packageName = "com.example.bspoint",
    baseUrl = "https://ars2fa.test/",
    pollIntervalMillis = 10,
)

private class Call(val url: String, val headers: Map<String, String>, val body: JSONObject) {
    val path get() = url.removePrefix("https://ars2fa.test")
}

private class FakeTransport(val handler: (Call) -> HttpResponse) : HttpTransport {
    val calls = mutableListOf<Call>()
    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResponse {
        val c = Call(url, headers, JSONObject(body))
        calls += c
        return handler(c)
    }
}

private class FakeDialer(val ok: Boolean = true) : ArsDialer {
    val dialed = mutableListOf<String>()
    override suspend fun dial(telUri: String): Boolean {
        dialed += telUri
        return ok
    }
}

private fun j(body: Any, status: Int = 200) = HttpResponse(status, (if (body is Map<*, *>) JSONObject(body) else body).toString())

private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(ms)

private const val BASE = 1_793_433_600_000L // 2026-10-31T08:00:00.000Z

private fun sessionJson(serverMs: Long = BASE, extra: Map<String, Any> = emptyMap()) = mapOf(
    "session_id" to "ars_abcdefghijkl",
    "status" to "PENDING",
    "mode" to "APP",
    "dial_number" to "0507-1289-1030",
    "dial_uri" to "tel:0507-1289-1030",
    "expires_at" to iso(serverMs + 30_000),
    "expires_in" to 30,
    "display_name" to "바로포인트",
    "integrity" to "NOT_PROVIDED",
    "notice" to "바로포인트 인증 전화입니다.",
    "server_time" to iso(serverMs),
) + extra

private fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { opt(it) }

@OptIn(ExperimentalCoroutinesApi::class)
class Ars2faClientTest {
    private fun TestScope.client(t: HttpTransport, c: Ars2faConfig = cfg, clock: () -> Long = { BASE }) =
        Ars2faClient(c, t, clock, StandardTestDispatcher(testScheduler))

    @Test
    fun createSessionSendsIdentityBearerKeyAndModeApp() = runTest {
        val t = FakeTransport { j(sessionJson(), 201) }
        val s = client(t, clock = { BASE + 2_000 }).createSession(purpose = "로그인")
        val seen = t.calls.single()
        assertEquals("https://ars2fa.test/v1/ars/sessions", seen.url)
        assertEquals("Bearer test_key_123", seen.headers["authorization"])
        assertEquals(
            mapOf(
                "mobile_app_name" to "BS Point",
                "client_platform" to "ANDROID",
                "package_name" to "com.example.bspoint",
                "mode" to "APP",
                "purpose" to "로그인",
            ),
            seen.body.toMap(),
        )
        assertFalse(seen.body.has("api_key"))
        assertEquals("ars_abcdefghijkl", s.sessionId)
        assertEquals("tel:0507-1289-1030", s.dialUri)
        assertEquals(ArsSessionStatus.PENDING, s.status)
        // device clock is 2 s ahead of the server
        assertEquals(-2_000L, s.clockOffsetMillis)
        assertEquals(20_000L, s.remainingMillis(BASE + 12_000))
        assertFalse(s.toString().contains("0507"))
        assertFalse(cfg.toString().contains("test_key_123"))
        assertTrue(s.confirmKey) // absent -> true
        assertFalse(ArsSession.fromJson(JSONObject(sessionJson(extra = mapOf("confirm_key" to false)))).confirmKey)
        assertTrue(ArsSession.fromJson(JSONObject(sessionJson(extra = mapOf("confirm_key" to true)))).confirmKey)
    }

    @Test
    fun integrityProofFieldsAreSent() = runTest {
        val t = FakeTransport { j(sessionJson(), 201) }
        client(t).createSession(proof = IntegrityProof.android(nonce = "n1", token = "t1"))
        assertEquals("n1", t.calls[0].body["integrity_nonce"])
        assertEquals("t1", t.calls[0].body["integrity_token"])
    }

    @Test
    fun typeIsSentOnlyWhenSet() = runTest {
        val t = FakeTransport { j(sessionJson(), 201) }
        client(t).createSession()
        client(t).createSession(type = 0)
        client(t, Ars2faConfig("k", "BS Point", "p", "https://ars2fa.test", type = 1)).createSession()
        assertFalse(t.calls[0].body.has("type"))
        assertEquals(0, t.calls[1].body["type"])
        assertEquals(1, t.calls[2].body["type"])
    }

    @Test
    fun errorBodiesMapToCodes() {
        assertEquals("CARRIER_UNAVAILABLE", Ars2faClient.errorFrom(503, JSONObject(mapOf("code" to "CARRIER_UNAVAILABLE", "message" to "..."))).code)
        assertEquals("NO_NUMBER_AVAILABLE", Ars2faClient.errorFrom(503, JSONObject(mapOf("statusCode" to 503, "message" to "NO_NUMBER_AVAILABLE"))).code)
        assertEquals("HTTP_400", Ars2faClient.errorFrom(400, JSONObject("""{"message":["purpose must be shorter"],"error":"Bad Request"}""")).code)
        assertEquals("purpose must be shorter", Ars2faClient.errorFrom(400, JSONObject("""{"message":["purpose must be shorter"]}""")).message)
        assertEquals("HTTP_500", Ars2faClient.errorFrom(500, null).code)
    }

    @Test
    fun networkFailuresBecomeNetworkError() = runTest {
        for (t in listOf(
            FakeTransport { throw SocketTimeoutException() },
            FakeTransport { HttpResponse(502, "<html>bad gateway</html>") },
        )) {
            try {
                client(t).status("ars_x")
                fail("must throw")
            } catch (e: Ars2faException) {
                assertTrue(e.code == "NETWORK_ERROR" || e.code == "HTTP_502")
            }
        }
    }

    @Test
    fun statusParsing() {
        val st = ArsSessionState.fromJson(
            JSONObject("""{"session_id":"ars_x","status":"VERIFIED","phone":"01097111104","phone_masked":"010****1104","fail_reason":null}"""),
        )
        assertEquals(ArsSessionStatus.VERIFIED, st.status)
        assertTrue(st.status.isFinal)
        assertEquals("01097111104", st.phone)
        assertNull(st.failReason)
        assertFalse(st.toString().contains("01097111104"))
        assertEquals(ArsSessionStatus.CALL_CONFIRMED, ArsSessionStatus.parse("CALL_CONFIRMED"))
        assertEquals(ArsSessionStatus.UNKNOWN, ArsSessionStatus.parse("???"))
    }

    @Test
    fun iso8601() {
        assertEquals(BASE, Iso8601.parseMillis("2026-10-31T08:00:00.000Z"))
        assertEquals(BASE, Iso8601.parseMillis("2026-10-31T17:00:00+09:00"))
        assertEquals(BASE + 123, Iso8601.parseMillis("2026-10-31T08:00:00.123456Z"))
        assertEquals(BASE, Iso8601.parseMillis("2026-10-31T08:00:00"))
        assertNull(Iso8601.parseMillis("2026-13-31T08:00:00Z"))
        assertNull(Iso8601.parseMillis("yesterday"))
        assertEquals(0L, serverOffsetMillis(null, BASE))
    }

    @Test
    fun messages() {
        assertTrue(ArsResult.failed(reason = "multiple_calls").message.contains("여러 통"))
        assertEquals("지금은 인증 요청이 많습니다. 잠시 후 다시 시도해 주세요.", ArsResult.failed(errorCode = "NO_NUMBER_AVAILABLE").message)
        assertEquals("인증에 실패했습니다 (x).", ArsFailReason.label("x"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ArsAuthControllerTest {
    private fun TestScope.controller(dialer: ArsDialer, c: Ars2faConfig = cfg, handler: (Call) -> HttpResponse): Pair<ArsAuthController, FakeTransport> {
        val t = FakeTransport(handler)
        val clock = { BASE + testScheduler.currentTime }
        val client = Ars2faClient(c, t, clock, StandardTestDispatcher(testScheduler))
        return ArsAuthController(c, dialer, client, backgroundScope, clock) to t
    }

    @Test
    fun createDialPollUntilVerified() = runTest {
        var polls = 0
        val dialer = FakeDialer()
        val (c, _) = controller(dialer) { call ->
            when {
                call.path.endsWith("/sessions") -> j(sessionJson(), 201)
                call.path.endsWith("/status") -> j(
                    if (++polls < 3) mapOf("session_id" to "ars_abcdefghijkl", "status" to "PENDING")
                    else mapOf("session_id" to "ars_abcdefghijkl", "status" to "VERIFIED", "phone" to "01097111104", "phone_masked" to "010****1104"),
                )
                else -> j(emptyMap<String, Any>(), 404)
            }
        }
        val phases = mutableListOf<ArsAuthPhase>()
        c.addListener { phases += it.phase }
        val r = c.start().await()
        assertEquals(listOf("tel:0507-1289-1030"), dialer.dialed)
        assertTrue(r.success)
        assertEquals("01097111104", r.phone)
        assertEquals(ArsAuthPhase.FINISHED, c.phase)
        assertEquals(3, polls)
        assertEquals(ArsAuthPhase.WAITING_CALL, phases.first { it != ArsAuthPhase.STARTING })
        assertEquals(ArsAuthPhase.FINISHED, phases.last())
    }

    @Test
    fun failureReasonIsReturned() = runTest {
        val (c, _) = controller(FakeDialer()) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201)
            else j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "FAILED", "fail_reason" to "multiple_calls"))
        }
        val r = c.start().await()
        assertFalse(r.success)
        assertEquals("multiple_calls", r.reason)
        assertTrue(r.message.contains("여러 통"))
    }

    @Test
    fun finalStatusWithoutReasonUsesStatusName() = runTest {
        val (c, _) = controller(FakeDialer()) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201)
            else j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "EXPIRED"))
        }
        assertEquals("expired", c.start().await().reason)
    }

    @Test
    fun apiErrorNoNumberAndDialFailure() = runTest {
        val (c1, _) = controller(FakeDialer()) { j(mapOf("statusCode" to 503, "message" to "NO_NUMBER_AVAILABLE"), 503) }
        assertEquals("NO_NUMBER_AVAILABLE", c1.start().await().errorCode)

        val (c2, t2) = controller(FakeDialer(false)) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201)
            else j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "CANCELED", "fail_reason" to "canceled_by_client"))
        }
        val r2 = c2.start().await()
        assertEquals("dial_failed", r2.reason)
        assertTrue(t2.calls.any { it.path == "/v1/ars/sessions/cancel" })
    }

    @Test
    fun userCancelCallsTheCancelApi() = runTest {
        val (c, t) = controller(FakeDialer()) { call ->
            when {
                call.path.endsWith("/sessions") -> j(sessionJson(), 201)
                call.path.endsWith("/cancel") -> j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "CANCELED"))
                else -> j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "PENDING"))
            }
        }
        val d = c.start()
        advanceTimeBy(50)
        assertEquals(ArsAuthPhase.WAITING_CALL, c.phase)
        c.cancel()
        val r = d.await()
        assertEquals("canceled_by_client", r.reason)
        assertTrue(t.calls.any { it.path == "/v1/ars/sessions/cancel" })
    }

    @Test
    fun startWhileRunningReturnsTheSameResult() = runTest {
        val (c, t) = controller(FakeDialer()) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201)
            else j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "VERIFIED", "phone_masked" to "010****1104"))
        }
        val a = c.start()
        val b = c.start()
        assertTrue(a === b)
        assertTrue(a.await().success)
        assertEquals(1, t.calls.count { it.path == "/v1/ars/sessions" })
    }

    @Test
    fun neverPollsForeverAfterExpiry() = runTest {
        val (c, _) = controller(FakeDialer(), Ars2faConfig("k", "BS Point", "p", "https://ars2fa.test", pollIntervalMillis = 5_000)) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201)
            else j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "PENDING"))
        }
        val r = c.start().await()
        assertEquals("timeout", r.reason)
        assertTrue(testScheduler.currentTime in 120_000L..130_000L)
    }

    @Test
    fun revokedKeyWhilePollingFinishes() = runTest {
        val (c, _) = controller(FakeDialer()) { call ->
            if (call.path.endsWith("/sessions")) j(sessionJson(), 201) else j(mapOf("message" to "Unauthorized"), 401)
        }
        assertEquals("HTTP_401", c.start().await().errorCode)
    }

    @Test
    fun integrityProviderGetsTheNonce() = runTest {
        val nonces = mutableListOf<String>()
        val c0 = Ars2faConfig(
            "k", "BS Point", "p", "https://ars2fa.test", pollIntervalMillis = 10,
            integrityProvider = { nonce, cb -> nonces += nonce; cb.onResult(IntegrityProof.android(nonce, "tok")) },
        )
        val (c, t) = controller(FakeDialer(), c0) { call ->
            when {
                call.path.endsWith("/challenge") -> j(mapOf("nonce" to "n-1"))
                call.path.endsWith("/sessions") -> j(sessionJson(), 201)
                else -> j(mapOf("session_id" to "ars_abcdefghijkl", "status" to "VERIFIED"))
            }
        }
        assertTrue(c.start().await().success)
        assertEquals(listOf("n-1"), nonces)
        val session = t.calls.first { it.path == "/v1/ars/sessions" }.body
        assertEquals("n-1", session["integrity_nonce"])
        assertEquals("tok", session["integrity_token"])
    }
}

class ArsScreenTest {
    private val session = ArsSession.fromJson(JSONObject(sessionJson()), BASE)

    private fun waiting(confirmKey: Boolean) = ArsAuthState(
        ArsAuthPhase.WAITING_CALL,
        session = ArsSession.fromJson(JSONObject(sessionJson(extra = mapOf("confirm_key" to confirmKey))), BASE),
    )

    @Test
    fun waitingGuidanceFollowsConfirmKeyAndNeverShowsTheNumber() {
        for ((key, text) in listOf(true to ArsScreen.PRESS_ONE, false to ArsScreen.JUST_WAIT)) {
            val s = ArsScreen.of(waiting(key), 12_400, canClose = true)
            assertTrue(text in s.lines)
            assertTrue("요청한 서비스: 바로포인트" in s.lines)
            assertEquals("전화를 걸 수 있는 남은 시간 12초", s.countdown)
            assertEquals("인증 취소", s.secondary)
            assertFalse(s.allText().any { it.contains("0507") })
        }
        assertEquals("결과를 확인하는 중입니다…", ArsScreen.of(waiting(true), 0, false).countdown)
    }

    @Test
    fun idleAndFinished() {
        assertEquals("ARS 인증", ArsScreen.of(ArsAuthState(), null, false).primary)
        val ok = ArsScreen.of(
            ArsAuthState(ArsAuthPhase.FINISHED, session, result = ArsResult.verified(
                ArsSessionState("ars_x", ArsSessionStatus.VERIFIED, phone = "01097111104", phoneMasked = "010****1104"),
            )),
            null, true,
        )
        assertEquals(true, ok.success)
        assertEquals(listOf("010****1104"), ok.lines)
        assertNull(ok.primary)
        assertFalse(ok.allText().any { it.contains("01097111104") })
        val bad = ArsScreen.of(ArsAuthState(ArsAuthPhase.FINISHED, result = ArsResult.failed(reason = "timeout")), null, true)
        assertEquals(listOf("인증 시간이 지났습니다."), bad.lines)
        assertEquals("다시 시도", bad.primary)
        assertEquals("닫기", bad.secondary)
        assertNull(ArsScreen.of(ArsAuthState(ArsAuthPhase.FINISHED, result = ArsResult.failed(reason = "timeout")), null, false).secondary)
    }
}
