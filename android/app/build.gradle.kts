import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Sürüm numarası: ../version.properties. APK üreten her derlemede build bir artar.
val versionFile = rootProject.file("../version.properties")
fun versionPart(name: String): Int =
    Regex("""(?m)^$name=(\d+)""").find(versionFile.readText())!!.groupValues[1].toInt()
// -PnoBump: mevcut numarayla derle (scripts/release.sh test edilmiş sürümü yeniden üretirken kullanır).
val producesApk = !project.hasProperty("noBump") && gradle.startParameter.taskNames.any { task ->
    listOf("assemble", "install", "bundle").any { task.contains(it, ignoreCase = true) }
}
val appBuild: Int = versionPart("build").let { current ->
    if (!producesApk) current
    else (current + 1).also { next ->
        versionFile.writeText(versionFile.readText().replace(Regex("""(?m)^build=\d+"""), "build=$next"))
    }
}
val appVersion = "${versionPart("major")}.${versionPart("minor")}.$appBuild"

// Sürüm imzalama anahtarı: android/keystore.properties (git dışı). Yoksa release, debug anahtarıyla imzalanır.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "dev.notifsync"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.notifsync"
        minSdk = 26
        targetSdk = 35
        versionCode = appBuild
        versionName = appVersion
    }

    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Geliştirme sürümü, GitHub'dan kurulan sürümle yan yana durabilsin.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
