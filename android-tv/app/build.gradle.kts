import java.io.File

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keep Android TV version synchronized automatically with the Desktop root build.gradle.kts.
val rootVersion: String = run {
    val rootBuild = file("../../build.gradle.kts")
    if (rootBuild.isFile) {
        Regex("""^version\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
            .find(rootBuild.readText())?.groupValues?.get(1) ?: "3.6.0"
    } else {
        "3.6.0"
    }
}

val versionCodeComputed: Int = run {
    val parts = rootVersion.split('.').mapNotNull { it.toIntOrNull() }
    val maj = parts.getOrElse(0) { 3 }
    val min = parts.getOrElse(1) { 6 }
    val pat = parts.getOrElse(2) { 0 }
    maj * 10000 + min * 100 + pat
}

val cloudstreamLibrary = "4846fbacd2"

android {
    namespace = "com.moncloudi.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.moncloudi.tv"
        minSdk = 24
        targetSdk = 35
        versionCode = versionCodeComputed
        versionName = rootVersion
        buildConfigField("String", "APP_VERSION", "\"$rootVersion\"")
        multiDexEnabled = true
    }

    signingConfigs {
        // Optional release keystore via environment variables (falls back to debug signing so APK is always installable).
        val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank() && File(ksPath).isFile) {
            create("release") {
                storeFile = File(ksPath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "moncloudi"
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            // Keep CloudStream library & Jackson reflection classes intact so dynamically loaded .cs3 plugins work.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            optIn.addAll(
                "com.lagradost.cloudstream3.InternalAPI",
                "com.lagradost.cloudstream3.Prerelease",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.kotlin_module",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    // Jetpack Compose + Android TV (Leanback D-Pad focusable components)
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // Media3 ExoPlayer (native Android TV 4K/HDR/HLS/DASH/MKV/MPEG-TS player with custom HTTP headers)
    val media3 = "1.6.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")

    // Async image loading with disk + memory caching
    implementation("io.coil-kt:coil-compose:2.7.0")

    // CloudStream extension API (pure JVM JAR: works with standard compileSdk 35 + native Android PathClassLoader for .cs3)
    implementation("com.github.recloudstream.cloudstream:library-jvm:$cloudstreamLibrary") {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
    implementation("com.github.Blatzar:NiceHttp:0.4.18")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jsoup:jsoup:1.22.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.nayuki:qrcodegen:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
