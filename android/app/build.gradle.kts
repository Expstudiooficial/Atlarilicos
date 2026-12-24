plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val number = file("../../Cargo.toml").readLines().first { it.startsWith("version") }.substringAfter('"').substringBefore('"')

android {
    namespace = "com.expstudio.maker"
    compileSdk = 36
    defaultConfig {
        applicationId = namespace; minSdk = 28; targetSdk = 36
        versionName = number; versionCode = number.split(".").fold(0) { a, v -> a * 100 + v.toInt() }
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    sourceSets["main"].assets.srcDir("../../ui")
    sourceSets["main"].jniLibs.srcDir("../../target/jni")
    // Signed with a key that lives outside the repository. Without one, Gradle's debug key is used.
    val key = System.getenv("MAKER_KEYSTORE")
    if (key != null) signingConfigs.create("release") { storeFile = file(key); storePassword = System.getenv("MAKER_KEYSTORE_PASSWORD"); keyAlias = System.getenv("MAKER_KEY_ALIAS"); keyPassword = storePassword }
    buildTypes.getByName("release") { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro"); signingConfig = signingConfigs.getByName(if (key != null) "release" else "debug") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    lint { checkReleaseBuilds = false }
}
