package com.baro.ars2fa

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred

/** 인증 번호로 전화를 거는 방법. 테스트나 커스텀 발신을 위해 바꿀 수 있습니다. */
fun interface ArsDialer {
    /** [telUri] 예: `tel:0507-1234-5678`. 발신을 시작했으면 true. */
    suspend fun dial(telUri: String): Boolean
}

/**
 * 전화 권한(CALL_PHONE) 요청기. Activity/Fragment가 **STARTED 되기 전**(필드 초기화나 onCreate)에 만드세요.
 * (Activity Result API 규칙)
 */
class CallPermissionRequester(caller: ActivityResultCaller) {
    private var pending: CompletableDeferred<Boolean>? = null
    private val launcher: ActivityResultLauncher<String> =
        caller.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pending?.complete(granted)
            pending = null
        }

    /** 시스템 권한 창을 띄우고 허용 여부를 돌려준다. 이미 띄워져 있으면 그 결과를 기다린다. */
    suspend fun request(): Boolean {
        pending?.let { return it.await() }
        val d = CompletableDeferred<Boolean>()
        pending = d
        try {
            launcher.launch(Manifest.permission.CALL_PHONE)
        } catch (_: Exception) {
            pending = null
            return false
        }
        return d.await()
    }
}

/**
 * 기본 발신기 (Flutter `DefaultArsDialer`와 같은 동작).
 * - [directCall]이 true이고 CALL_PHONE이 있으면(없으면 [permission]으로 한 번 요청) 바로 발신합니다.
 *   번호가 다이얼러에 머물지 않습니다.
 * - 권한이 거부되었거나 바로 발신이 실패하면 다이얼러(`ACTION_DIAL`)를 열어 사용자가 통화 버튼을 누르게 합니다.
 * - 권한 창은 CALL_PHONE만 요청합니다. READ_PHONE_STATE 등 다른 전화 권한은 필요 없습니다.
 */
class DefaultArsDialer @JvmOverloads constructor(
    context: Context,
    private val directCall: Boolean = true,
    private val permission: CallPermissionRequester? = null,
) : ArsDialer {
    private val context: Context = context

    override suspend fun dial(telUri: String): Boolean {
        val number = telUri.removePrefix("tel:")
        val uri = Uri.fromParts("tel", number, null)
        if (directCall) {
            var granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted && permission != null) granted = permission.request()
            if (granted) {
                try {
                    launch(Intent(Intent.ACTION_CALL, uri))
                    return true
                } catch (_: SecurityException) {
                    // 다이얼러로 넘어갑니다.
                } catch (_: ActivityNotFoundException) {
                }
            }
        }
        return try {
            launch(Intent(Intent.ACTION_DIAL, uri))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun launch(intent: Intent) {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
