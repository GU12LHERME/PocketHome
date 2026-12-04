import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Assinatura fixa opcional (secrets do GitHub). Sem ela, o APK sai assinado com a chave de debug.
val keystorePath: String? = System.getenv("LAUNCHER_KEYSTORE")
val glowPreview = System.getenv("POCKETHOME_GLOW_PREVIEW") == "true"
check(!glowPreview || keystorePath == null) { "A prévia nunca usa a assinatura oficial" }

android {
    namespace = "com.pockethome"
    compileSdk = 36

    defaultConfig {
        applicationId = if (glowPreview) "com.pockethome.neonfitpreview" else "com.pockethome"
        manifestPlaceholders["launcherLabel"] = if (glowPreview) "PocketHome Contorno (teste)" else "@string/app_name"
        minSdk = 29
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "3.0.8"
        if (glowPreview) versionNameSuffix = "-contorno"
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
