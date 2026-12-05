import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing, from a properties file that never lives in this repository:
//
//   storeFile=/Users/you/.retrohive/upload.jks
//   storePassword=...
//   keyAlias=upload
//   keyPassword=...
//
// at ~/.retrohive/android-signing.properties, or wherever RETROHIVE_SIGNING
// points. Without it, release builds are simply unsigned - debug builds and
// `make release` never need it; `make bundle` does, and says so.
val signingFile = file(System.getenv("RETROHIVE_SIGNING")
    ?: "${System.getProperty("user.home")}/.retrohive/android-signing.properties")
val signing = signingFile.takeIf { it.isFile }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "org.retrocs.retrohive"
    // 35, because Play requires it.
    //
    // New apps and updates have had to target API 35 since 31 August 2025;
    // Console rejects an upload below it. compileSdk moves with targetSdk - you
    // cannot target an API you have not compiled against.
    compileSdk = 35

    defaultConfig {
        applicationId = "org.retrocs.retrohive"
        // 26 rather than 21: it is where the API this uses stops needing
        // workarounds, and a phone older than that is not browsing a catalogue.
        minSdk = 26
        targetSdk = 35
        // The build number, read from BUILDNUMBER at the root of this repository
        // rather than written here.
        //
        // One number, in one place: a versionCode in a build file is a second
        // copy of it, and the two only ever agree until somebody forgets.
        //
        // **Not `BUILD`**, which is what the other three repositories call it.
        // macOS has a case-insensitive filesystem, so `BUILD` and Gradle's own
        // `build/` output directory are the same path. Three things went wrong
        // at once and none of them said so:
        //
        //   - Gradle could not create `build/`, and reported it as being unable
        //     to write a problems report nobody had asked for
        //   - once `build/` existed, this line read a directory and failed with
        //     "BUILD (Is a directory)"
        //   - `.gitignore` already ignores `build/`, so the file would never
        //     have been committed either
        //
        // The fallback of 0 is for a checkout with no BUILDNUMBER at all - it
        // builds, and it is obviously wrong, which is better than refusing to
        // build over a missing integer.
        versionCode = rootProject.file("BUILDNUMBER").takeIf { it.exists() }
            ?.readText()?.trim()?.toIntOrNull() ?: 0
        versionName = rootProject.file("VERSION").readText().trim().also {
            require(it.isNotEmpty()) { "VERSION must contain the app version name." }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        signing?.let { props ->
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Null when there is no signing file: an unsigned release, as before.
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        // So the app can say which build it is. Read from BuildConfig rather
        // than restated in a screen, because versionCode comes from the
        // BUILDNUMBER file and a hand-written copy would drift from it.
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val compose = "1.6.8"

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui:$compose")
    implementation("androidx.compose.material3:material3:1.2.1")
    // Extended rather than core.
    //
    // The four section icons - games, memory, film, music - are not in the core
    // set, which carries about forty common glyphs and none of them fit. R8
    // strips what a release build does not reference, so the cost is a larger
    // debug APK rather than a larger app.
    implementation("androidx.compose.material:material-icons-extended:$compose")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // No database.
    //
    // Room and its KSP processor were here for the local copy the sync engine
    // kept. Nothing stores anything now, so the runtime was dead weight and the
    // processor was an annotation pass over a module with no annotations to
    // find - the same removal GRDB got on iOS, missed here until the test
    // compile started failing to see the module's own classes.

    // Tokens. The Keychain equivalent: keys in the hardware store, not a
    // preferences file anybody with the backup can read.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // OkHttp and kotlinx.serialization, and nothing else.
    //
    // The iOS client uses URLSession with no networking library, and the same
    // argument applies here in reverse: HttpURLConnection is unpleasant enough
    // that avoiding OkHttp costs more than it saves. Retrofit on top would be a
    // third layer for a dozen calls.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // Photographs, cached to disk by URL.
    implementation("io.coil-kt:coil-compose:2.6.0")
    // Animated GIFs, which Coil decodes only with this and a decoder registered.
    //
    // The engine already keeps an animated avatar animated - it detects the
    // frames and resizes with Imagick rather than flattening to the first one -
    // so without this the client is the only thing throwing the animation away.
    implementation("io.coil-kt:coil-gif:2.6.0")

    // Reading a barcode.
    //
    // CameraX for the preview and the frame stream, ML Kit for the decoding.
    // `barcode-scanning` rather than the Play-services variant: the bundled one
    // is larger and works on a device with no Google Play, which a phone kept
    // for one purpose often is.
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:barcode-scanning:17.2.0")

    // The permission request, which is a Compose contract rather than the
    // activity-result plumbing by hand.
    implementation("androidx.activity:activity-compose:1.9.2")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
