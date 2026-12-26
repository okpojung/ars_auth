import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 키는 소스에 넣지 않습니다: ~/.gradle/gradle.properties 또는 -P / 환경 변수로 주입하세요.
fun setting(name: String, default: String = "") =
    providers.gradleProperty(name).orElse(providers.environmentVariable(name)).getOrElse(default)

fun quoted(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.baro.ars2fa.sample"
    compileSdk = 36
    defaultConfig {
        // ars2fa 콘솔에 등록한 패키지명으로 바꿔 시험하세요: -PARS2FA_PACKAGE=...
        applicationId = setting("ARS2FA_PACKAGE", "com.baro.ars2fa.sample")
        minSdk = 21
        targetSdk = 36
        versionCode = 1
        versionName = "2.1.0"
        buildConfigField("String", "ARS2FA_API_KEY", quoted(setting("ARS2FA_API_KEY")))
        buildConfigField("String", "ARS2FA_APP_NAME", quoted(setting("ARS2FA_APP_NAME", "Example")))
        buildConfigField("String", "ARS2FA_TYPE", quoted(setting("ARS2FA_TYPE")))
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":ars2fa"))
}