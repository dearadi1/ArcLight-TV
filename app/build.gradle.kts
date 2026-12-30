plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "tv.arclight"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        // Keep the installed app and its private data accessible across upgrades.
        applicationId = "me.dearadi.yingjian"
        minSdk = 24
        targetSdk = 37
        versionCode = 28
        versionName = "1.0.5"
        testApplicationId = "tv.arclight.test"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        create("offlineCheck") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging { resources.merges += listOf("META-INF/LICENSE*", "META-INF/NOTICE*") }
}

ksp { arg("room.schemaLocation", file("schemas").path) }

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.tv:tv-material:1.1.0")
    val lifecycle = "2.11.1"
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:$lifecycle")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycle")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    val media3 = "1.11.1"
    listOf("exoplayer", "exoplayer-hls", "exoplayer-dash", "datasource", "datasource-okhttp",
        "database", "ui", "ui-compose", "session", "inspector").forEach {
        implementation("androidx.media3:media3-$it:$media3")
    }
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.zxing:core:3.6.0")
    implementation("io.ktor:ktor-server-cio-jvm:3.6.3")
    implementation("io.ktor:ktor-server-websockets-jvm:3.6.3")
    val coil = "3.7.0"
    implementation("io.coil-kt.coil3:coil-compose:$coil")
    implementation("io.coil-kt.coil3:coil-network-okhttp:$coil")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
