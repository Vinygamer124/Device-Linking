import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// FIXED signing key: every build (including GitHub Actions, where a debug key would be regenerated on each run) is signed
// with the same key, so a new APK installs over the old one. The key is NOT stored in the repository:
//  - GitHub Actions: the workflow writes it from repository secrets and sets WDS_KEYSTORE_FILE / WDS_KEYSTORE_PASSWORD /
//    WDS_KEY_ALIAS / WDS_KEY_PASSWORD (see docs/signing.md).
//  - Local builds: put the same four values in app/keystore/keystore.properties (git-ignored; storeFile, storePassword,
//    keyAlias, keyPassword) next to the .jks file.
// With neither, Gradle falls back to the default debug key (such APKs can't update a release install).
val keystoreProps = Properties().apply {
    val f = file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(prop)
val signingStoreFile: File? =
    System.getenv("WDS_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }?.let { file(it) }
        ?: keystoreProps.getProperty("storeFile")?.let { file("keystore/$it") }

android {
    // PrivService (Shizuku) dùng reflection có chủ đích; lintVital của bản release coi đó là lỗi chặn build.
    // Lỗi lint đã có từ trước nằm trong baseline; chỉ lỗi mới mới làm hỏng `lintDebug`.
    lint {
        checkReleaseBuilds = false
        abortOnError = true
        baseline = file("lint-baseline.xml")
    }

    namespace = "com.wds.storage"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wds.storage"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Tăng theo số lần chạy CI để máy nào cũng coi là bản mới hơn; build trên máy giữ mức tối thiểu 3.
        versionCode = maxOf(11, System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "1.7.0"
        // Kho GitHub để hỏi Releases API ("owner/repo"). Trên GitHub Actions lấy tự động từ GITHUB_REPOSITORY; build cục bộ thì
        // đặt wds.updateRepo trong gradle.properties (hoặc ~/.gradle/gradle.properties). Trống = tắt kiểm tra cập nhật.
        val updateRepo = System.getenv("GITHUB_REPOSITORY") ?: (project.findProperty("wds.updateRepo") as String?) ?: ""
        buildConfigField("String", "UPDATE_REPO", "\"${updateRepo.trim()}\"")
        // libwds_iroh.so (Rust, Iroh 1.5.0) được CI build vào app/src/main/jniLibs/<abi>/.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        if (signingStoreFile != null && signingStoreFile.exists()) {
            create("fixed") {
                storeFile = signingStoreFile
                storePassword = signingValue("WDS_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("WDS_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("WDS_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("fixed")?.let { signingConfig = it }
        }
        release {
            signingConfigs.findByName("fixed")?.let { signingConfig = it }
            // R8 cắt mã thừa và tối ưu, shrinkResources bỏ tài nguyên không dùng. Luật giữ lớp: proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        buildConfig = true // BuildConfig.UPDATE_REPO
        compose = true
        aidl = true // IPrivService (Shizuku UserService)
    }

    testOptions {
        unitTests.isReturnDefaultValues = true // lớp Android chưa được mock trả giá trị mặc định thay vì ném lỗi
    }
}

// Đóng gói CHANGELOG.md vào APK để mục Cập nhật hiện thay đổi của bản đang cài.
val copyChangelog = tasks.register<Copy>("copyChangelog") {
    from(rootProject.file("CHANGELOG.md"))
    into(layout.buildDirectory.dir("generated/changelog"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/changelog"))
tasks.named("preBuild") { dependsOn(copyChangelog) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // Blur nền thật cho vật liệu kính (Liquid Glass). 1.1.1 dựng bằng Kotlin 2.0.21 + Compose 1.7, khớp BOM 2024.09.
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.navigation:navigation-compose:2.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Tạo và quét mã QR ghép nối (đã gồm zxing core). Quét hoạt động offline, không cần Play Services.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    // Shizuku: lớp đặc quyền TUỲ CHỌN cho cảm ứng (xem docs/shizuku.md). Kiểm tra phiên bản mới nhất khi nâng cấp.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Trình phát video: ExoPlayer đọc được nhiều container hơn VideoView (MKV, WebM, TS...) và tự thử bộ giải mã
    // khác (kể cả bộ giải mã phần mềm của hệ thống) khi bộ giải mã phần cứng ưu tiên không khởi tạo được.
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    // Bản đồ OpenStreetMap cho tính năng xem vị trí thời gian thực.
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // Chỉ cho kiểm thử, không vào APK.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // org.json của Android chỉ là stub trong unit test
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
