import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin module: engine detection, path safety and the add-on contract.
// It has no Android dependencies, so its unit tests run on any JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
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

dependencies {
    testImplementation(libs.junit)
}
