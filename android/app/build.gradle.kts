plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "lokal.passwort"
    compileSdk = 36
    defaultConfig { applicationId = "lokal.passwort"; minSdk = 29; targetSdk = 36; versionCode = 5; versionName = "1.4.0" }
    buildFeatures { compose = true; buildConfig = true }
    val ks = System.getenv("PW_KEYSTORE")
    signingConfigs { if (ks != null) create("own") { storeFile = file(ks); storePassword = System.getenv("PW_KEYSTORE_PASS"); keyAlias = "app"; keyPassword = System.getenv("PW_KEYSTORE_PASS") } }
    buildTypes { release { isMinifyEnabled = false; if (ks != null) signingConfig = signingConfigs.getByName("own") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += listOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/**") }
    testOptions { unitTests.isIncludeAndroidResources = true }
    dependenciesInfo { includeInApk = false }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("app.keemobile:kotpass:0.13.0")          // KDBX-Format
    implementation("com.squareup.okhttp3:okhttp:4.12.0")    // nur fuer die Public-Suffix-Liste
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.autofill:autofill:1.3.0")      // Vorschlaege in der Tastatur
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
