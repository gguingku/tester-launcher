plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jace.testerlauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jace.testerlauncher"
        minSdk = 26
        targetSdk = 35
        versionCode = 16
        versionName = "2.5"
        // 요즘 폰(64비트 ARM)용만 넣어서 용량 줄이기 (글자 인식 라이브러리가 큼)
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // 기본판: 자동 탭 없음 (그룹 공유·플레이 스토어용), 별도 앱(.basic)
    // 전체판: 녹화·재생 포함, 기존 앱 주소를 이어받아 체크 목록·기록 유지
    flavorDimensions += "edition"
    productFlavors {
        create("basic") {
            dimension = "edition"
            applicationIdSuffix = ".basic"
            buildConfigField("boolean", "HAS_TAP", "false")
        }
        create("full") {
            dimension = "edition"
            versionNameSuffix = "-full"
            buildConfigField("boolean", "HAS_TAP", "true")
        }
    }

    // 고정된 서명 키: 새 버전 APK를 기존 앱 위에 덮어 설치할 수 있게 함
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 스크린샷 속 앱 이름 읽기 (한글+영문, 폰 안에서 처리)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
}
