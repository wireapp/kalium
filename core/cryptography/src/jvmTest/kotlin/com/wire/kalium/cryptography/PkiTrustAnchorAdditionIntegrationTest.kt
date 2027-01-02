/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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

package com.wire.kalium.cryptography

import com.wire.kalium.cryptography.PkiTrustAnchorsTest.Companion.FIRST_TRUST_ANCHOR
import com.wire.kalium.cryptography.PkiTrustAnchorsTest.Companion.SECOND_TRUST_ANCHOR
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class PkiTrustAnchorAdditionIntegrationTest {

    @Test
    fun givenInstalledRoot_whenAddingExistingAndNewRoots_thenCoreCryptoKeepsBothRoots() = runTest {
        val root = Files.createTempDirectory("cc-pki-addition-test").toFile()
        val central = coreCryptoCentral(root.absolutePath, ByteArray(32))

        try {
            central.configurePkiEnvironment(UnexpectedPkiHooks)
            central.addPkiTrustAnchors(FIRST_TRUST_ANCHOR)
            central.addPkiTrustAnchors(FIRST_TRUST_ANCHOR)
            central.addPkiTrustAnchors(SECOND_TRUST_ANCHOR)

            val installedRoots = central.getPkiTrustAnchors()
            assertEquals(2, installedRoots.size)
            assertEquals(
                emptyList(),
                findPkiTrustAnchorsToAdd(
                    installedAnchors = installedRoots,
                    pemBundle = "$FIRST_TRUST_ANCHOR\n$SECOND_TRUST_ANCHOR"
                )
            )
        } finally {
            central.close()
            root.deleteRecursively()
        }
    }

    private object UnexpectedPkiHooks : PkiEnvironmentHooks {
        override suspend fun httpRequest(
            method: PkiHttpMethod,
            url: String,
            headers: List<PkiHttpHeader>,
            body: ByteArray
        ): PkiHttpResponse = error("No HTTP request is expected while adding roots")

        override suspend fun authenticate(
            idp: String,
            keyAuth: String,
            acmeAud: String
        ): String = error("No authentication is expected while adding roots")

        override suspend fun getBackendNonce(): String =
            error("No backend nonce is expected while adding roots")

        override suspend fun fetchBackendAccessToken(dpop: String): String =
            error("No backend access token is expected while adding roots")
    }
}
