plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("kapt")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "pl.wrzuta"
    compileSdk = 35
    bundle.language.enableSplit = false
    defaultConfig {
        applicationId = "pl.wrzuta"
        minSdk = 26
        targetSdk = 35
        versionCode = 24
        versionName = "1.23"
    }
    // A fixed key from the WRZUTA_KEYSTORE secret keeps every CI-built APK installable as an update.
    // Without it (local builds) Android's per-machine debug key is used.
    val keystore = System.getenv("WRZUTA_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
    val wrzutaSigning = keystore?.let { store ->
        signingConfigs.create("wrzuta") {
            storeFile = store
            storePassword = System.getenv("WRZUTA_KEYSTORE_PASSWORD")
            keyAlias = "wrzuta"
            keyPassword = System.getenv("WRZUTA_KEYSTORE_PASSWORD")
        }
    }
    buildTypes.getByName("debug") { wrzutaSigning?.let { signingConfig = it } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    packaging.resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/INDEX.LIST")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")
    val media3 = "1.7.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
