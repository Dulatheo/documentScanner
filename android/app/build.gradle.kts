import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// Upload-key signing for release builds. android/keystore.properties is
// git-ignored and lives only on the release machine; without it, release
// builds are left unsigned so debug and CI builds still work.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.dulatheo.documentscanner"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.documents.scanner.converter.app"
        // ML Kit Document Scanner requires API 21+; this app targets 24+ for
        // broader ML Kit / Play Services module compatibility (see README).
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        // Compose Compiler version paired with Kotlin 1.9.24 per Google's
        // compatibility map (developer.android.com/jetpack/androidx/releases/compose-kotlin).
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    androidResources {
        // TesseractOcr checks bundled model sizes with AssetManager.openFd,
        // which only works on uncompressed assets.
        noCompress += "traineddata"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Core / Compose
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room (persistence)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // ML Kit — Document Scanner API (capture, auto-crop, multi-page)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")

    // ML Kit — on-device Text Recognition v2, bundled models. Latin is the
    // default; Chinese and Devanagari models (each also reads Latin) are
    // picked by OcrService for zh / hi-mr-ne users. ML Kit has no Cyrillic
    // or Arabic model.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")

    // Tesseract (Apache 2.0) for Cyrillic, which ML Kit can't read. 4.8.0+
    // ships 16 KB-aligned native libs. Models (tessdata_fast rus + eng) are
    // bundled in assets/tessdata and copied to filesDir on first use.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.8.0")

    // Coil for async image loading of on-disk page images/thumbnails
    implementation("io.coil-kt:coil-compose:2.6.0")

    // Accompanist system UI controller (status bar theming to match light/dark tokens)
    implementation("com.google.accompanist:accompanist-systemuicontroller:0.34.0")

    // PDFBox-Android — used solely to password-protect an already-generated
    // PDF (Premium feature, DESIGN_SPEC §5/§9). android.graphics.pdf.PdfDocument
    // (used elsewhere for PDF generation itself) has no encryption support at
    // all, and hand-rolling the PDF standard security handler isn't worth the
    // risk of producing a non-conformant "encrypted" file — this is Apache
    // PDFBox's actively-maintained Android port (Apache 2.0 licensed).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // Google Play Billing — Premium subscriptions (monthly/yearly base
    // plans with a 3-day trial offer; see PremiumManager).
    implementation("com.android.billingclient:billing:8.0.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
