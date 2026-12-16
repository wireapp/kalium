/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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

plugins {
    `java-gradle-plugin`
    `kotlin-dsl`
    `maven-publish`
}

group = "com.wire.kalium"
version = providers.gradleProperty("kalium.appleAvsRuntimePlugin.version")
    .orElse(providers.gradleProperty("kalium.publish.version"))
    .getOrElse("0.1.0-SNAPSHOT")
description = "Links and embeds the dynamic Apple AVS XCFramework for Kalium consumers"

repositories {
    google()
    mavenCentral()
}

val kaliumCatalog = extensions.getByType<VersionCatalogsExtension>().named("kalium")
val kotlinVersion = kaliumCatalog.findVersion("kotlin").get().requiredVersion
val avsVersion = kaliumCatalog.findVersion("avs").get().requiredVersion
// Provenance of `archiveSha256`: it is the sha256 GitHub publishes for the official
// `avs.xcframework.zip` release asset, readable without downloading it:
//
//   curl -sS https://api.github.com/repos/wireapp/wire-avs/releases/tags/<avsVersion> \
//     | jq -r '.assets[] | select(.name == "avs.xcframework.zip") | .digest'
//
// When bumping `avs` in gradle/libs.versions.toml, take the digest from that field (or from the
// wire-avs release job output) and add a new entry below. Do NOT download the archive locally and
// paste back whatever it hashes to: that makes any served bytes self-certifying and defeats the
// pin. `macosMinimumVersion` comes from the macOS slice's LC_BUILD_VERSION minos.
//
// Limitation: this is trust-on-first-use. A digest published by a compromised release process
// would match a compromised archive. Defending against that needs a signed attestation or a
// reproducible build of AVS, not another checksum published alongside the asset.
val avsRuntimeMetadata = requireNotNull(
    mapOf(
        "10.4.32" to mapOf(
            "archiveSha256" to "8692b5ce021fe577d40f722c465d53f91700a07b2f5fc373857878cfd6a15a45",
            "macosMinimumVersion" to "15.0",
        ),
        "10.4.34" to mapOf(
            "archiveSha256" to "e86d87c619f86d0941a8362cc00eb0127646b9509534676f7e73b6b9b1a0f50e",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.3" to mapOf(
            "archiveSha256" to "5f3e47408c31666c65bac2811ef7a26a353e551972a5f138bd774b7daec01d82",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.8" to mapOf(
            "archiveSha256" to "0d58623fdf25570477ca0bc9018d7cf2767c10804be6740b2e6c78fa11ab675b",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.10" to mapOf(
            "archiveSha256" to "67ebe389b81a66aaf95fa3cb151c2863728ec4c08b0c6879822ef21aa7fcd1fb",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.19" to mapOf(
            "archiveSha256" to "637e71bb26ae8d50446e500fd4141bcdb8ee4a13bc6bb1d861d6d656780e2d77",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.33" to mapOf(
            "archiveSha256" to "ec50636705f5116899e890fbd8d837d7e1093b508253cd51ab3a0958ffa85cc1",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.35" to mapOf(
            "archiveSha256" to "6aae4468f685245622703d5da1a960a656dd4868982cd6ce90c4cdff1764ee98",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.41" to mapOf(
            "archiveSha256" to "60567d4fcf43ee5791bc87db5414d16f2f100f866efc65012f2c19374ae2258a",
            "macosMinimumVersion" to "15.0",
        ),
        "10.5.44" to mapOf(
            "archiveSha256" to "871f0ff283dda3b15926e914e0e608150600a6803f81c61d36c7d3eb0ddb3132",
            "macosMinimumVersion" to "15.0",
        ),
        "10.6.8" to mapOf(
            "archiveSha256" to "e5907ae4a89644c39c54685a08de161178658830e3a2ac8bf1057af571d9dbe2",
            "macosMinimumVersion" to "15.0",
        ),
        "10.6.10" to mapOf(
            "archiveSha256" to "075eebfc2910ab82b5b73f104046f9f35f2777d03c2cc373d39403c9242859c9",
            "macosMinimumVersion" to "15.0",
        ),
        "10.6.19" to mapOf(
            "archiveSha256" to "4f6b3e8293e658b0ee73c70477da9d9cdb3b45768a6acf95273576499d4cbc1f",
            "macosMinimumVersion" to "11.0",
        ),
        "10.6.22" to mapOf(
            "archiveSha256" to "4e4c787a5d00b6fe186145336401480e26a930946f6cd168c452b3670b8b5c34",
            "macosMinimumVersion" to "11.0",
        ),
    )[avsVersion]
) {
    "Apple AVS runtime metadata is missing for AVS $avsVersion. " +
        "Either select a registered AVS version in gradle/libs.versions.toml or add an " +
        "avsRuntimeMetadata entry for $avsVersion with the official archiveSha256 and " +
        "macosMinimumVersion."
}
val avsArchiveSha256 = avsRuntimeMetadata.getValue("archiveSha256")
val avsMacosMinimumVersion = avsRuntimeMetadata.getValue("macosMinimumVersion")

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:$kotlinVersion")
    testImplementation(gradleTestKit())
    testImplementation(kotlin("test-junit5"))
}

gradlePlugin {
    plugins {
        create("appleAvsRuntime") {
            id = "com.wire.kalium.apple-avs-runtime"
            implementationClass = "com.wire.kalium.gradle.avs.AppleAvsRuntimePlugin"
            displayName = "Kalium Apple AVS runtime"
            description = project.description
        }
    }
}

tasks.processResources {
    inputs.property("avsVersion", avsVersion)
    inputs.property("avsArchiveSha256", avsArchiveSha256)
    inputs.property("avsMacosMinimumVersion", avsMacosMinimumVersion)
    filesMatching("com/wire/kalium/gradle/avs/avs-runtime.properties") {
        expand(
            "avsVersion" to avsVersion,
            "avsArchiveSha256" to avsArchiveSha256,
            "avsMacosMinimumVersion" to avsMacosMinimumVersion,
        )
    }
}

tasks.test {
    useJUnitPlatform()
    val kaliumVersionCatalog = rootProject.file("../../gradle/libs.versions.toml")
    inputs.file(kaliumVersionCatalog)
    systemProperty("kalium.versionCatalog", kaliumVersionCatalog.absolutePath)
}
