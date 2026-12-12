plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(project(":mocap-core"))          // shared math (Vec3, Quat, Mat3)
    api(libs.gdx.core)
    api(libs.gdx.bullet)                 // Bullet physics (same engine family MikuMikuDance uses)
    implementation(libs.junrar)          // RAR4 archives (UnRAR licence: extraction only)
    testImplementation(libs.junit)
    testRuntimeOnly("com.badlogicgames.gdx:gdx-bullet-platform:${libs.versions.gdx.get()}:natives-desktop")
    testRuntimeOnly("com.badlogicgames.gdx:gdx-platform:${libs.versions.gdx.get()}:natives-desktop")
}

tasks.test {
    maxHeapSize = "2g"
    // real MMD assets used by the optional tests (not committed): see tools/mmd/README.md
    systemProperty("mmd.assets", System.getenv("MMD_TEST_ASSETS") ?: "")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
