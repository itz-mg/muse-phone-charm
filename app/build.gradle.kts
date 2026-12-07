plugins { id("com.android.application") }

android {
    namespace = "dev.cameronpak.muser1"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.cameronpak.muser1"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0-phone"
        testInstrumentationRunner = "dev.cameronpak.muser1.DeviceChecks"
    }
    // Built with a JDK 21-25 toolchain (Java 25 supported). The bytecode
    // target stays at 17 for Android compatibility; the Kotlin jvmTarget is
    // capped at 23 because D8 rejects class files newer than Major 67.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
