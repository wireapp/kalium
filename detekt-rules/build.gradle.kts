import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version libs.versions.kotlin
}

// Resolved by consumers as `com.wire.kalium:detekt-rules` through Gradle's included-build substitution.
// Not `com.wire`: the apps still pin the external jar `com.wire:detekt-rules:<version>`, and a shared coordinate
// would make Gradle replace that jar with this build, dropping rules that live only in the jar.
group = "com.wire.kalium"

dependencies {
    compileOnly(libs.detekt.api)

    testImplementation(libs.detekt.test)
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
