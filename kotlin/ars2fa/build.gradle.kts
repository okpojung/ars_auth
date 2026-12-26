import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

android {
    namespace = "com.baro.ars2fa"
    compileSdk = 36
    defaultConfig {
        minSdk = 21
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api("androidx.activity:activity-ktx:1.8.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    // android.jar의 org.json은 단위 테스트에서 동작하지 않으므로 실제 구현을 씁니다.
    testImplementation("org.json:json:20231013")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.baro"
            artifactId = "ars2fa"
            version = "2.1.0"
            afterEvaluate { from(components["release"]) }
        }
    }
}