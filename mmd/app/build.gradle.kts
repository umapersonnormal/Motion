import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.kinetrace.stage"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kinetrace.stage"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            if (project.hasProperty("withX86")) ndk { abiFilters += "x86_64" }
        }
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += "x86_64" }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("gdxNatives"))
    packaging {
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        jniLibs.useLegacyPackaging = true
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

// ---- libGDX ships the Android builds of Bullet (libgdx-bullet.so) and libgdx.so in "natives" jars -------
val gdxNatives: Configuration by configurations.creating
dependencies {
    for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86_64")) {
        gdxNatives("com.badlogicgames.gdx:gdx-platform:${libs.versions.gdx.get()}:natives-$abi")
        gdxNatives("com.badlogicgames.gdx:gdx-bullet-platform:${libs.versions.gdx.get()}:natives-$abi")
    }
}
val copyGdxNatives by tasks.registering(Sync::class) {
    description = "Unpacks the libGDX / Bullet native libraries into jniLibs folders."
    into(layout.buildDirectory.dir("gdxNatives"))
    gdxNatives.files.forEach { jar ->
        val abi = Regex("natives-(.+)\\.jar").find(jar.name)!!.groupValues[1]
        from(zipTree(jar)) { include("**/*.so"); eachFile { path = "$abi/$name" }; includeEmptyDirs = false }
    }
}
tasks.named("preBuild") { dependsOn(copyGdxNatives) }

dependencies {
    implementation(project(":mmd-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
