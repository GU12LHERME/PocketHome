import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Assinatura fixa opcional (secrets do GitHub). Sem ela, o APK sai assinado com a chave de debug.
val preview = System.getenv("POCKETHOME_PREVIEW") == "1"
val keystorePath: String? = System.getenv("LAUNCHER_KEYSTORE")

android {
    namespace = "com.pockethome"
    compileSdk = 36

    defaultConfig {
        applicationId = if (preview) "com.pockethome.preview" else "com.pockethome"
        manifestPlaceholders["pocketHomeLabel"] = if (preview) "PocketHome Preview" else "@string/app_name"
        minSdk = 29
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = if (preview) "3.0.9-preview" else "3.0.9"
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("LAUNCHER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LAUNCHER_KEY_ALIAS")
                keyPassword = System.getenv("LAUNCHER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    // Bloqueia erros de lint; os relatórios ficam disponíveis nos artefatos do CI.
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        htmlReport = true
        textReport = true
        textOutput = file("build/reports/lint-resumo.txt")
    }

    // Testes de unidade usam o android.jar "de mentira": métodos devolvem valores padrão.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
