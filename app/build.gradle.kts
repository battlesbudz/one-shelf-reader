plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

android {
    namespace = "com.oneshelf.reader"
    compileSdk = 35
    defaultConfig { applicationId = "com.oneshelf.reader"; minSdk = 31; targetSdk = 35; ndk { abiFilters += (project.findProperty("oneshelf.abis") as String? ?: "arm64-v8a").split(",") }; versionCode = 2; versionName = "1.0.1"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    testOptions { unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

// Test workers talk to the daemon over a socket; IPv4 keeps that working
// in sandboxes where IPv6 loopback greeting breaks.
tasks.withType<Test> {
    jvmArgs("-Djava.net.preferIPv4Stack=true")
    // Robolectric runtime artifacts come from a local prefetched mirror
    // when present (offline dev sandbox); elsewhere (CI) fetch normally.
    val robolectricDeps = rootProject.projectDir.resolve(".gradle-home/robolectric-deps")
    if (robolectricDeps.isDirectory) {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", robolectricDeps.absolutePath)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Offline Piper speech engine (sherpa-onnx, Apache-2.0; see libs/README.md).
    implementation(files("../libs/sherpa-onnx-static-link-onnxruntime-1.13.8.aar"))
    // tar.bz2 voice-pack extraction.
    implementation("org.apache.commons:commons-compress:1.27.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
