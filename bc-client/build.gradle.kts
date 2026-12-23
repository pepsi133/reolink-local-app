import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Plain JVM module, so that the protocol tests run without an Android SDK.
// Use only APIs that also exist on Android 16 (minSdk 36).
kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(libs.coroutines.core)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
    // The optional tests against a real camera or a private capture read these variables.
    listOf("BC_CAPTURE_DIR", "BC_CAPTURE_PASS", "BC_LIVE_HOST", "BC_LIVE_USER", "BC_LIVE_PASS", "BC_LIVE_SHARED", "BC_LIVE_OUT")
        .forEach { name -> inputs.property(name, providers.environmentVariable(name).map { it.hashCode() }).optional(true) }
    testLogging {
        events("failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
