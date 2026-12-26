# ars2fa Android SDK (Kotlin)

Flutter `ars2fa` 위젯(`LoginARS`, `Ars2fa.authenticate`)과 같은 **발신 ARS 휴대폰 인증 화면**을 네이티브 Android(Kotlin·Java) 앱에서 쓰기 위한 라이브러리입니다.
Flutter 패키지(루트 `lib/`)와는 독립적이며 같은 ars2fa 서버 API(`/v1/ars/...`)를 씁니다.

| 항목 | 값 |
|---|---|
| 모듈 | `kotlin/ars2fa` (AAR), 예제 `kotlin/sample` |
| 패키지 | `com.baro.ars2fa` |
| 버전 | 2.1.0 (Flutter SDK 2.1.0과 같은 서버 규약) |
| minSdk / compileSdk | 21 / 36, Java 17 |
| 의존성 | `androidx.activity`, `kotlinx-coroutines-android` |

## 흐름

1. [ARS 인증] (또는 화면이 열리자마자) → 서버에 세션 생성 (`mode: APP`)
2. 받은 인증 번호로 **바로 발신** (번호는 화면에 표시하지 않음). `CALL_PHONE`이 거부되면 다이얼러가 열립니다.
3. 대기 화면: 요청한 서비스 이름, "안내가 나오면 1번을 누르세요"(type 1) 또는 "전화가 연결되면 잠시 기다려 주세요"(type 0), 남은 시간
4. 상태를 폴링해 `VERIFIED`면 성공, `FAILED`·`EXPIRED`·`CANCELED`면 실패 사유와 함께 결과 반환
5. 대기 중 [인증 취소]·뒤로 가기 → 서버 세션 취소

## 설치

지금은 소스 모듈로 넣는 방식입니다.

```kotlin
// settings.gradle.kts
include(":ars2fa")
project(":ars2fa").projectDir = file("../ars_auth/kotlin/ars2fa")

// app/build.gradle.kts
dependencies { implementation(project(":ars2fa")) }
```

AAR로 쓰려면 `./gradlew :ars2fa:assembleRelease` 후 `ars2fa/build/outputs/aar/ars2fa-release.aar`를 넣고,
`androidx.activity:activity-ktx`와 `kotlinx-coroutines-android`를 함께 추가하세요.
로컬 Maven: `./gradlew :ars2fa:publishToMavenLocal` → `com.baro:ars2fa:2.1.0`.

## 사용 (Kotlin)

```kotlin
class LoginActivity : ComponentActivity() {
    private val ars = registerForActivityResult(Ars2fa.Contract()) { r ->
        when {
            r == null -> {}                       // 사용자가 닫음
            r.success -> verifyOnServer(r.sessionId, r.phone)
            else -> toast(r.message)              // 한국어 실패 안내
        }
    }

    fun onPhoneLoginClick() = ars.launch(
        Ars2faConfig(
            apiKey = BuildConfig.ARS2FA_API_KEY,
            mobileAppName = "바로앱",             // 콘솔에 등록한 앱 이름
            packageName = packageName,            // 콘솔에 등록한 패키지명과 같아야 함
            purpose = "로그인",
            type = 0,                             // 0: 1번 누르기 없음, 1: 1번 누르기, null: 콘솔 설정
        ),
    )
}
```

`Ars2fa.Contract(autoStart = false)`로 열면 먼저 안내 화면과 [ARS 인증] 버튼을 보여 줍니다.

## 사용 (Java)

```java
Ars2faConfig config = new Ars2faConfig.Builder(apiKey, "바로앱")
        .packageName(getPackageName())
        .purpose("로그인")
        .type(0)
        .build();
startActivityForResult(Ars2fa.intent(this, config), REQUEST_ARS);

// onActivityResult
ArsResult r = Ars2fa.resultFrom(resultCode, data);   // null 이면 닫음
```

전체 예제: `sample/src/main/java/com/baro/ars2fa/sample/JavaUsage.java`

## 화면에 직접 넣기 (View)

```kotlin
val controller = ArsAuthController(config, DefaultArsDialer(this, true, CallPermissionRequester(this)))
val view = LoginArsView(this).apply {
    bind(controller)
    listener = object : LoginArsView.Listener {
        override fun onAuthComplete(result: ArsResult) { /* 성공 */ }
        override fun onAuthFailure(result: ArsResult) { /* 실패 */ }
    }
}
// 화면을 닫을 때 controller.dispose()
```

`CallPermissionRequester`는 `onCreate` 전에(필드 초기화에서) 만들어야 합니다(Activity Result API 규칙).
화면 없이 쓰려면 `ArsAuthController.start()`와 `state`(StateFlow)만 사용하면 됩니다.

## 결과 (`ArsResult`)

| 필드 | 설명 |
|---|---|
| `success` | 인증 성공 여부 |
| `sessionId` | 서버 세션 ID. **회원 확인은 앱 서버가 이 ID로 ars2fa 서버에 다시 확인**하세요. |
| `phone` / `phoneMasked` | 통신사 발신번호 (성공 시). 로그에 남기지 마세요. |
| `reason` | 실패 사유 (`timeout`, `multiple_calls`, `canceled_by_client`, `dial_failed` 등) |
| `errorCode` | API 오류 (`UNAUTHORIZED_API_KEY`, `APP_NOT_ALLOWED`, `NO_NUMBER_AVAILABLE`, `NETWORK_ERROR`, `CONFIG_LOST` 등) |
| `message` | 사용자에게 보여 줄 한국어 문구 |

## 설정 (`Ars2faConfig`)

| 이름 | 기본값 | 설명 |
|---|---|---|
| `apiKey` | (필수) | `Authorization: Bearer`로만 전송. `toString()`에 나오지 않습니다. |
| `mobileAppName` | (필수) | 콘솔에 등록한 앱 이름 |
| `packageName` | null | 콘솔 허용 패키지와 다르면 `APP_NOT_ALLOWED` |
| `baseUrl` | `https://ars2fa.baro.me` | |
| `purpose` | null | 콘솔·로그에 남는 용도 |
| `expectedPhone` | null | 이 번호로 걸어야만 성공 |
| `appsid` | null | 서버 규약 그대로 전달 |
| `type` | null | 0 / 1 / 콘솔 설정 |
| `integrityProvider` | null | Play Integrity 토큰 공급 (nonce를 받아 콜백으로 토큰 반환) |
| `pollIntervalMillis` | 1500 | 상태 확인 간격 |
| `requestTimeoutMillis` | 15000 | 요청 타임아웃 |
| `useDirectCall` | true | false면 항상 다이얼러를 엽니다 |

## 보안 메모

- API Key와 콜백은 Intent에 넣지 않고 프로세스 안에만 보관합니다. 인증 화면이 떠 있는 동안 프로세스가 종료되면 `CONFIG_LOST`로 실패합니다.
- 인증 번호(0507…)는 화면·`toString()`에 나오지 않습니다. 전화번호는 `toString()`에서 마스킹됩니다.
- 앱에 넣은 API Key는 추출될 수 있습니다. 콘솔에서 패키지명 제한과 Play Integrity를 함께 쓰고, 최종 판단은 앱 서버에서 하세요.
- 예제 앱은 키를 소스에 넣지 않습니다: `-PARS2FA_API_KEY=... -PARS2FA_APP_NAME=... -PARS2FA_PACKAGE=...` 또는 `~/.gradle/gradle.properties`.

## 개발

```powershell
cd kotlin
./gradlew :ars2fa:testDebugUnitTest :ars2fa:assembleRelease :sample:assembleDebug
```

- 단위 테스트 19개: API 요청 형식(헤더·본문·type), 오류 코드 변환, ISO-8601·서버 시간 보정, 폴링·실패·취소·중복 시작·만료 후 중단·키 폐기, Integrity nonce, 화면 문구(번호 미노출).
- iOS용 네이티브 SDK는 없습니다 (iOS는 Flutter 패키지 사용).