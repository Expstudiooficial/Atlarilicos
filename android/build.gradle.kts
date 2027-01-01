import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension

plugins {
    id("com.android.application") version "8.13.0" apply false
    id("com.android.library") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}

// The same number as the system, so Android knows which copy of an app is newer: 1.4.1 is 10401.
val version1 = Regex("(?m)^version = \"(.*)\"").find(file("../Cargo.toml").readText())!!.groupValues[1]
val abis = (findProperty("abis") as String? ?: "arm64-v8a,x86_64").split(",")

subprojects {
    val app = name != "kit"
    apply(plugin = if (app) "com.android.application" else "com.android.library")
    apply(plugin = "org.jetbrains.kotlin.android")
    if (app) {
        extensions.configure<ApplicationExtension> {
            namespace = "com.expstudio.atlarilic.${project.name}"
            compileSdk = 36
            defaultConfig {
                applicationId = namespace
                minSdk = 26
                targetSdk = 35
                versionCode = version1.split(".").fold(0) { n, x -> n * 100 + x.toInt() }
                versionName = version1
                ndk { abiFilters += abis }
            }
            // Signed with a key that lives outside the repository. Without one, Gradle's debug key is used.
            val ks = System.getenv("ATLARILIC_KEYSTORE")
            if (ks != null) signingConfigs.create("release") {
                storeFile = file(ks); storePassword = System.getenv("ATLARILIC_KEYSTORE_PASSWORD"); keyAlias = "atlarilic"; keyPassword = storePassword
            }
            buildTypes.getByName("release") {
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), rootProject.file("keep.pro"))
                signingConfig = signingConfigs.getByName(if (ks != null) "release" else "debug")
            }
            compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
            packaging { jniLibs.useLegacyPackaging = false; resources.excludes += setOf("META-INF/**", "kotlin/**", "**.bin") }
            lint { checkReleaseBuilds = false }
        }
        dependencies { add("implementation", project(":kit")) }
    } else {
        extensions.configure<LibraryExtension> {
            namespace = "com.expstudio.atlarilic.kit"
            compileSdk = 36
            defaultConfig { minSdk = 26 }
            sourceSets.getByName("main").assets.srcDir(rootProject.file("../features"))
            compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
        }
    }
    extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension> { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
