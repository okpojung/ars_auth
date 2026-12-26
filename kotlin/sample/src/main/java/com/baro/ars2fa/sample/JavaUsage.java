package com.baro.ars2fa.sample;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;

import com.baro.ars2fa.Ars2fa;
import com.baro.ars2fa.Ars2faConfig;
import com.baro.ars2fa.ArsResult;

/**
 * Java 앱(예: 기존 바로앱)에서 쓰는 방법. 빌드로 Java 호환성을 확인하기 위한 예제이며 실행 화면에는 연결하지 않았습니다.
 */
public final class JavaUsage {
    private static final int REQUEST_ARS = 7001;

    private JavaUsage() {}

    /** 인증 화면 열기. */
    public static void start(Activity activity, String apiKey) {
        Ars2faConfig config = new Ars2faConfig.Builder(apiKey, "바로앱")
                .packageName(activity.getPackageName())
                .purpose("로그인")
                .type(0)
                .build();
        activity.startActivityForResult(Ars2fa.intent(activity, config), REQUEST_ARS);
    }

    /** Activity.onActivityResult 에서 호출. */
    public static void onActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_ARS) return;
        ArsResult r = Ars2fa.resultFrom(resultCode, data);
        if (r == null) return; // 사용자가 닫음
        String text = r.getSuccess() ? "인증 성공: " + r.getPhoneMasked() : r.getMessage();
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}