package com.baro.ars2fa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** ars2fa API 호출 오류. */
class Ars2faException @JvmOverloads constructor(
    /** 예: NO_NUMBER_AVAILABLE, CARRIER_UNAVAILABLE, APP_INTEGRITY_FAILED, SESSION_NOT_FOUND, HTTP_401, NETWORK_ERROR */
    val code: String,
    message: String,
    val statusCode: Int? = null,
) : Exception(message) {
    override fun toString() = "Ars2faException($code${statusCode?.let { ", $it" } ?: ""})"
}

/** HTTP 응답 (상태 코드와 본문). */
class HttpResponse(val status: Int, val body: String)

/** HTTP POST를 보내는 방법. 테스트나 자체 네트워크 스택을 위해 바꿀 수 있습니다. 블로킹 호출입니다. */
fun interface HttpTransport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResponse
}

/** 기본 전송: [HttpURLConnection] (추가 라이브러리 없음, 리다이렉트 따라가지 않음). */
class UrlConnectionTransport : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResponse {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = timeoutMillis.toInt()
            c.readTimeout = timeoutMillis.toInt()
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.doOutput = true
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return HttpResponse(status, stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally {
            c.disconnect()
        }
    }
}

/** `/v1/ars/...` 고객 API 클라이언트. UI 없이 직접 쓸 수도 있습니다 (Flutter `Ars2faClient`). */
class Ars2faClient @JvmOverloads constructor(
    val config: Ars2faConfig,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private fun url(path: String) = config.baseUrl.trimEnd('/') + path

    private suspend fun post(path: String, body: Map<String, Any?>): JSONObject {
        val payload = JSONObject()
        for ((k, v) in config.identity() + body) if (v != null) payload.put(k, v)
        val headers = mapOf(
            "content-type" to "application/json; charset=utf-8",
            "accept" to "application/json",
            // api_key 는 본문 대신 헤더로 보냄
            "authorization" to "Bearer ${config.apiKey}",
        )
        val r = try {
            withTimeout(config.requestTimeoutMillis) {
                runInterruptible(io) { transport.post(url(path), headers, payload.toString(), config.requestTimeoutMillis) }
            }
        } catch (_: TimeoutCancellationException) {
            throw Ars2faException("NETWORK_ERROR", "timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw Ars2faException("NETWORK_ERROR", e.javaClass.simpleName)
        }
        val json = try {
            JSONObject(r.body)
        } catch (_: Exception) {
            null
        }
        if (r.status in 200..299 && json != null) return json
        throw errorFrom(r.status, json)
    }

    /** 무결성 증명용 1회용 nonce. */
    suspend fun integrityChallenge(): String {
        val j = post("/v1/ars/integrity/challenge", emptyMap())
        return j.str("nonce") ?: j.str("integrity_nonce") ?: throw IllegalStateException("nonce missing")
    }

    /** 인증 세션 생성 (APP 모드). 응답의 번호로 바로 발신하세요. */
    suspend fun createSession(
        purpose: String? = null,
        expectedPhone: String? = null,
        appsid: String? = null,
        type: Int? = null,
        proof: IntegrityProof? = null,
    ): ArsSession {
        val t = type ?: config.type
        val body = buildMap<String, Any?> {
            put("mode", "APP")
            put("purpose", purpose ?: config.purpose)
            put("expected_phone", expectedPhone ?: config.expectedPhone)
            put("appsid", appsid ?: config.appsid)
            if (t == 0 || t == 1) put("type", t)
            proof?.let { putAll(it.toMap()) }
        }
        return ArsSession.fromJson(post("/v1/ars/sessions", body), receivedAtMillis = clock())
    }

    suspend fun status(sessionId: String): ArsSessionState =
        ArsSessionState.fromJson(post("/v1/ars/sessions/status", mapOf("session_id" to sessionId)))

    suspend fun cancel(sessionId: String): ArsSessionState =
        ArsSessionState.fromJson(post("/v1/ars/sessions/cancel", mapOf("session_id" to sessionId)))

    companion object {
        /** Nest 오류 본문 `{code, message}` / `{message: 'NO_NUMBER_AVAILABLE'}` / `{message: [...]}` 를 해석. */
        @JvmStatic
        fun errorFrom(status: Int, json: JSONObject?): Ars2faException {
            val msg = json?.opt("message")
            val msgText = when (msg) {
                null, JSONObject.NULL -> ""
                is JSONArray -> (0 until msg.length()).joinToString(", ") { msg.opt(it).toString() }
                else -> msg.toString()
            }
            val code = json?.str("code")
                ?: if (Regex("^[A-Z][A-Z0-9_]+$").matches(msgText)) msgText else "HTTP_$status"
            return Ars2faException(code, msgText, statusCode = status)
        }
    }
}
