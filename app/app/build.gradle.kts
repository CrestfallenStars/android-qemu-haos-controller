import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val termuxAssetsDir = layout.buildDirectory.dir("generated/termuxAssets")

val syncTermuxAssets by tasks.registering {
    val srcDir = rootProject.projectDir.parentFile.resolve("termux")
    val filesToBundle = listOf(
        "haosctl" to "0755",
        "haosctl_cfg.py" to "0755",
        "haosctl_install.py" to "0755",
        "haos_bridge.py" to "0755",
        "hk_mdns.c" to "0644",
        "hk_mdns.services.txt" to "0644"
    )
    inputs.files(filesToBundle.map { srcDir.resolve(it.first) })
    outputs.dir(termuxAssetsDir)

    doLast {
        val outDir = termuxAssetsDir.get().asFile.resolve("termux")
        outDir.mkdirs()
        val entries = mutableListOf<String>()
        for ((name, mode) in filesToBundle) {
            val src = srcDir.resolve(name)
            if (!src.isFile) continue
            val bytes = src.readBytes()
            outDir.resolve(name).writeBytes(bytes)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val preserveExisting = (name == "hk_mdns.services.txt")
            entries.add(
                """{"name":"$name","sha256":"$digest","mode":"$mode","preserve_existing":$preserveExisting}"""
            )
        }
        outDir.resolve("manifest.json").writeText("{\"files\":[${entries.joinToString(",")}]}\n")
    }
}

android {
    namespace = "com.haos.ctl"
    compileSdk = 34

    sourceSets["main"].assets.srcDir(termuxAssetsDir)

    defaultConfig {
        applicationId = "com.haos.ctl"
        minSdk = 28
        targetSdk = 34
        versionCode = 17
        versionName = "1.0.0-beta"
    }

    val keystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
    val keystorePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
    val keyAliasName = System.getenv("RELEASE_KEY_ALIAS")
    val keyPasswordValue = System.getenv("RELEASE_KEY_PASSWORD")

    signingConfigs {
        if (!keystorePath.isNullOrBlank() &&
            !keystorePassword.isNullOrBlank() &&
            !keyAliasName.isNullOrBlank() &&
            !keyPasswordValue.isNullOrBlank()
        ) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("release")?.let {
                signingConfig = it
            }
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.named("preBuild") {
    dependsOn(syncTermuxAssets)
}
