/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see http://www.gnu.org/licenses/.
 */

import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    alias(libs.plugins.kotlin.serialization)
    id(libs.plugins.kalium.library.get().pluginId)
    id("com.wire.kalium.apple-avs-runtime")
}

val generatedAppleKotlinDir = layout.buildDirectory.dir("generated/receiving/appleMain/kotlin")
val preparedCoreCryptoVersion = libs.coreCryptoKmp.get().versionConstraint.requiredVersion
val generateReceivingCompatibility by tasks.registering(GenerateKotlinSourceTask::class) {
    outputDirectory.set(generatedAppleKotlinDir)
    relativePath.set("com/wire/kalium/logic/sync/receiving/ReceivingCompatibility.kt")
    source.set(
        "package com.wire.kalium.logic.sync.receiving\n\n" +
            "internal const val PREPARED_CORE_CRYPTO_VERSION = \"$preparedCoreCryptoVersion\"\n"
    )
}

kaliumLibrary {
    multiplatform()
}

kotlin {
    iosSimulatorArm64 {
        binaries.executable("swiftFixture", listOf(NativeBuildType.DEBUG)) {
            compilation = compilations.getByName("test")
            baseName = "swift-receiving-fixture"
            entryPoint = "com.wire.kalium.logic.sync.receiving.runSwiftReceivingFixture"
        }
        binaries.configureEach {
            val entitlements = rootProject.file("core/cryptography/src/iosTest/entitlements.plist")
            linkerOpts("-framework", "Security", "-sectcreate", "__TEXT", "__entitlements", entitlements.absolutePath)
            linkTaskProvider.configure { inputs.file(entitlements) }
        }
    }
    sourceSets {
        matching { it.name.endsWith("Test") }.configureEach {
            languageSettings.optIn("kotlinx.coroutines.ExperimentalCoroutinesApi")
        }
        appleMain {
            kotlin.srcDir(generateReceivingCompatibility)
        }
        commonMain.dependencies {
            api(projects.core.common)
            api(projects.core.data)
            api(projects.core.util)
            implementation(projects.core.cryptography)
            implementation(projects.data.persistence)
            implementation(projects.data.networkModel)
            implementation(projects.data.network)
            implementation(projects.data.dataMappers)
            implementation(libs.ktxSerialization)
            implementation(libs.ktxDateTime)
            implementation(libs.okio.core)
            implementation(libs.coroutines.core)
        }
        appleMain.dependencies {
            implementation(projects.domain.callingNotifications)
            implementation(projects.domain.usernetwork)
        }
        commonTest.dependencies {
            implementation(projects.data.persistenceTest)
            implementation(libs.coroutines.test)
        }
    }
}

// iOS CI runs this module on two runners. NotificationProcessorNativeTest takes nearly all of the
// test time, so half 1 runs its methods that start with these letters and half 2 runs every other test.
val firstHalfTests = listOf("m", "p", "r", "s", "t")
    .map { "com.wire.kalium.logic.sync.receiving.NotificationProcessorNativeTest.$it*" }
val testHalf = providers.gradleProperty("receivingIosTestHalf").orNull

// Receiving integration tests use the simulator Keychain for account tokens and CoreCrypto.
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    standalone.set(false)
    when (testHalf) {
        null -> Unit
        "1" -> firstHalfTests.forEach(filter::includeTestsMatching)
        "2" -> firstHalfTests.forEach(filter::excludeTestsMatching)
        else -> error("receivingIosTestHalf must be 1 or 2, was $testHalf")
    }
}
