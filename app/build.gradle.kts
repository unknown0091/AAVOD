import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Clave de release (fuera del repo). Sin ella el APK de release sale sin firmar: nunca firmarlo con otra, porque el id del telefono
// (License.kt) depende de la firma y se perderian las activaciones.
val keystore = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "ar.com.psg.video"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.aastream.video"
        minSdk = 29
        targetSdk = 37

        versionCode = 5
        versionName = "0.1.4"

        // Para probar contra un servidor local: adb reverse tcp:8787 tcp:8787 y -PlicenseApi=http://127.0.0.1:8787/api/pro
        val licenseApi = providers.gradleProperty("licenseApi").getOrElse("https://autodashos.com/api/pro")
        buildConfigField("String", "LICENSE_API", "\"$licenseApi\"")
        base.archivesName = "AA-STREAM-" + versionName
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (keystore.containsKey("storeFile")) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { generateLocaleConfig = true }
}

base.archivesName = "AA-STREAM-" + android.defaultConfig.versionName

tasks.withType<Test>().configureEach {
    testLogging { events("passed", "failed", "skipped") }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
