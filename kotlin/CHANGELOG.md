# Changelog (Android Kotlin SDK)

## 2.1.0 - 2026-12-27

- 첫 Kotlin/Java SDK. Flutter `ars2fa` 2.1.0과 같은 서버 규약(`mode: APP`, `type` 0/1, `confirm_key`, Integrity challenge).
- `Ars2fa.Contract` / `Ars2fa.intent` (Activity Result), `LoginArsView` (임베드), `ArsAuthController` (화면 없이).
- 버튼 즉시 발신(`CALL_PHONE`, 거부 시 다이얼러), 대기 화면·남은 시간, 취소 시 서버 세션 취소, 전화 앱에서 돌아오면 즉시 확인.
- Android 15+ edge-to-edge에서 인증 화면이 제목 줄에 가리지 않도록 인셋 적용.