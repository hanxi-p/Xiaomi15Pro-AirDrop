import java.util.Properties

plugins { id("com.android.application") }

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}

fun signingProperty(name: String): String? =
    keystoreProperties.getProperty(name)?.takeIf { it.isNotBlank() }

val localKeystoreFile = signingProperty("storeFile")
val localKeystorePassword = signingProperty("storePassword")
val localKeyAlias = signingProperty("keyAlias")
val localKeyPassword = signingProperty("keyPassword")
val hasLocalSigningConfig = listOf(
    localKeystoreFile, localKeystorePassword, localKeyAlias, localKeyPassword,
).all { it != null }

android {
    namespace = "io.github.wxxsfxyzm.miairdrop.coex"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.wxxsfxyzm.miairdrop.coex"
        minSdk = 35
        targetSdk = 35
        versionCode = 2026123001
        versionName = "1.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        create("release") {
            if (hasLocalSigningConfig) {
                storeFile = file(localKeystoreFile!!)
                storePassword = localKeystorePassword
                keyAlias = localKeyAlias
                keyPassword = localKeyPassword
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (hasLocalSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasLocalSigningConfig) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    packaging { jniLibs.useLegacyPackaging = false }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.resources.excludes.addAll("kotlin/**", "META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation("org.luckypray:dexkit:2.3.1")
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:1.5.0")
    compileOnly("io.github.libxposed:api:102.0.0")
}
