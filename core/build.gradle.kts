import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Pure Kotlin/JVM: no Android dependencies. The self-tests live in src/selftest (plain `main` programs,
// see ../tools/run-selftests.sh) so that no test framework has to be downloaded.
