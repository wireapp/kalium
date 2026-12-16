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

package com.wire.kalium.network.utils

import io.ktor.http.Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ObfuscateUtilTest {
    @Test
    fun jsonLogRedactsAuthenticationInfoLikeHttpHeaders() {
        val result = obfuscatedJsonMessage(
            """{"Authentication-Info":"nextnonce=secret","Location":"signed-url","message":"safe"}"""
        )
        val fields = Json.parseToJsonElement(result).jsonObject

        assertEquals("***", fields["Authentication-Info"]?.jsonPrimitive?.content)
        assertEquals("***", fields["Location"]?.jsonPrimitive?.content)
        assertEquals("safe", fields["message"]?.jsonPrimitive?.content)
    }

    @Test
    fun givenUrlWithUserInfoPortAndFragment_whenObfuscatingPath_thenOnlyHostPathAndQueryAreLogged() {
        val result = obfuscatePath(Url("https://alice:secret@nginz-https.anta.wire.link:8443/v5/self?size=5#section"))

        assertEquals("nginz-https.anta.wire.link/v5/self?size=5", result)
        assertFalse(result.contains("https:"))
        assertFalse(result.contains("8443"))
        assertFalse(result.contains("alice"))
        assertFalse(result.contains("secret"))
        assertFalse(result.contains("section"))
    }

    @Test
    fun givenAnyBackendHost_whenObfuscatingPath_thenHostIsLoggedInClear() {
        listOf(
            "wire.com",
            "prod-nginz-https.wire.com",
            "nginz-https.acme-corp.com",
            "evilwire.com",
            "acmecorpbackend",
            "a.b"
        ).forEach { host ->
            assertEquals("$host/v9/self", obfuscatePath(Url("https://$host/v9/self")), host)
        }
    }

    @Test
    fun givenHostWithReservedCharacter_whenObfuscatingPath_thenHostIsEncoded() {
        assertEquals("a%22b.acme-corp.com/v9/self", obfuscatePath(Url("https://a\"b.acme-corp.com/v9/self")))
    }

    @Test
    fun givenHostLessUrl_whenObfuscatingPath_thenNoHostIsInvented() {
        assertEquals("/v9/users/self?size=5", obfuscatePath(Url("/v9/users/self?size=5")))
    }

    @Test
    fun givenCustomBackendLookup_whenObfuscatingPath_thenDomainStaysInClear() {
        val result = obfuscatePath(Url("https://prod-nginz-https.wire.com/v5/custom-backend/by-domain/acme-corp.example.com"))

        assertEquals("prod-nginz-https.wire.com/v5/custom-backend/by-domain/acme-corp.example.com", result)
    }

    @Test
    fun givenQualifiedIdInPath_whenObfuscatingPath_thenDomainStaysInClearAndIdGetsTheHint() {
        val domain = "acme-corp.com"
        val id = "9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"

        val result = obfuscatePath(Url("https://nginz-https.$domain/v9/conversations/$domain/$id/members/$domain/$id"))

        assertEquals("nginz-https.$domain/v9/conversations/$domain/9a1d6c0***/members/$domain/9a1d6c0***", result)
        assertFalse(result.contains(id))
    }

    @Test
    fun givenQualifiedIdInOneSegment_whenObfuscatingPath_thenDomainStaysInClearAndIdGetsTheHint() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/users/9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a@acme-corp.com"))

        assertEquals("nginz-https.acme-corp.com/v9/users/9a1d6c0***@acme-corp.com", result)
    }

    @Test
    fun givenClientIdAndAssetKeyInPath_whenObfuscatingPath_thenTheyGetTheIdHint() {
        val result = obfuscatePath(
            Url("https://nginz-https.acme-corp.com/v9/clients/5f2b9e7c4d1a8e3b/assets/v4/acme-corp.com/3-1-9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a")
        )

        assertEquals("nginz-https.acme-corp.com/v9/clients/5f2b9e7***/assets/v4/acme-corp.com/3-1-9a1***", result)
    }

    @Test
    fun givenPathWordsAndVersion_whenObfuscatingPath_thenTheyStayInClear() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/some-new-endpoint/one2one/e2ei/Self"))

        assertEquals("nginz-https.acme-corp.com/v9/some-new-endpoint/one2one/e2ei/Self", result)
    }

    @Test
    fun givenIdNoLongerThanItsHint_whenObfuscatingPath_thenItIsFullyMasked() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/clients/abc1234/5"))

        assertEquals("nginz-https.acme-corp.com/v9/clients/{}/{}", result)
    }

    @Test
    fun givenSegmentWithReservedCharacters_whenObfuscatingPath_thenItIsEncoded() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/some%2Fword%0Aline%22x"))

        assertEquals("nginz-https.acme-corp.com/v9/some%2Fword%0Aline%22x", result)
    }

    @Test
    fun givenPushTokenInPath_whenObfuscatingPath_thenItIsFullyMasked() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/push/tokens/dGVzdC1wdXNoLXRva2Vu:APA91bHx"))

        assertEquals("nginz-https.acme-corp.com/v9/push/tokens/{}", result)
    }

    @Test
    fun givenIdKeysInQuery_whenObfuscatingPath_thenValuesGetTheIdHint() {
        val result = obfuscatePath(
            Url(
                "https://nginz-https.acme-corp.com/v9/notifications" +
                    "?since=9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a&client=5f2b9e7c4d1a&client_id=5f2b9e7c4d1a&sync_marker=abcdef12"
            )
        )

        assertEquals(
            "nginz-https.acme-corp.com/v9/notifications?since=9a1d6c0***&client=5f2b9e7***&client_id=5f2b9e7***&sync_marker=abcdef1***",
            result
        )
    }

    @Test
    fun givenIdKeyWithValueNoLongerThanItsHint_whenObfuscatingPath_thenItIsFullyMasked() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/notifications?client=5f2b9e7&since=abc"))

        assertEquals("nginz-https.acme-corp.com/v9/notifications?client=***&since=***", result)
    }

    @Test
    fun givenUuidValueUnderUncoveredKey_whenObfuscatingPath_thenItGetsTheIdHint() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/self?team=9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"))

        assertEquals("nginz-https.acme-corp.com/v9/self?team=9a1d6c0***", result)
    }

    @Test
    fun givenCredentialKeysInQuery_whenObfuscatingPath_thenValuesAreFullyMaskedWithoutHint() {
        val result = obfuscatePath(
            Url(
                "https://nginz-https.acme-corp.com/v9/conversations/join" +
                    "?code=9275abcd&key=abcdef12&sig=abcdef123&signature=abcdef123&access_token=eyJhbGci&refresh_token=eyJhbGci" +
                    "&push_token=APA91bHxyz&Device-Token=abcdefgh&password=hunter22"
            )
        )

        assertEquals(
            "nginz-https.acme-corp.com/v9/conversations/join?code=***&key=***&sig=***&signature=***&access_token=***" +
                "&refresh_token=***&push_token=***&Device-Token=***&password=***",
            result
        )
    }

    @Test
    fun givenCredentialKeysWithDigitsAndUppercase_whenObfuscatingPath_thenTheyAreStillMasked() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/conversations/join?CODE=123456&Key=7890&token=42"))

        assertEquals("nginz-https.acme-corp.com/v9/conversations/join?CODE=***&Key=***&token=***", result)
    }

    @Test
    fun givenContentKeysInQuery_whenObfuscatingPath_thenValuesAreMasked() {
        val result = obfuscatePath(
            Url("https://nginz-https.acme-corp.com/v9/search/contacts?q=alice%20smith&email=alice@acme-corp.com&phone=%2B491701234567&handle=alice")
        )

        assertEquals("nginz-https.acme-corp.com/v9/search/contacts?q=***&email=***&phone=***&handle=***", result)
    }

    @Test
    fun givenUncoveredQueryValues_whenObfuscatingPath_thenTheyStayInClear() {
        val result = obfuscatePath(
            Url("https://nginz-https.acme-corp.com/v9/teams?size=500&page=0&limit=abc&offset=20&cursor=eyJwYWdl&pagingState=abcdef0123456789&domain=acme-corp.com")
        )

        assertEquals(
            "nginz-https.acme-corp.com/v9/teams?size=500&page=0&limit=abc&offset=20&cursor=eyJwYWdl&pagingState=abcdef0123456789&domain=acme-corp.com",
            result
        )
    }

    @Test
    fun givenQueryValueWithReservedCharacters_whenObfuscatingPath_thenItIsEncoded() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/teams?cursor=a%26b%3Dc%22d%0Ae"))

        assertEquals("nginz-https.acme-corp.com/v9/teams?cursor=a%26b%3Dc%22d%0Ae", result)
    }

    @Test
    fun givenQueryKeyWithReservedCharacters_whenObfuscatingPath_thenItIsEncoded() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/teams?a%22b=1"))

        assertEquals("nginz-https.acme-corp.com/v9/teams?a%22b=1", result)
    }

    @Test
    fun givenIdValueWithReservedCharactersInItsHint_whenObfuscatingPath_thenTheHintIsEncoded() {
        val result = obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/notifications?since=a%26b%3Dcdefgh"))

        assertEquals("nginz-https.acme-corp.com/v9/notifications?since=a%26b%3Dcde***", result)
    }

    @Test
    fun givenRealEndpointPaths_whenObfuscatingPath_thenOnlyIdsAreHinted() {
        val endpoints = mapOf(
            "self/handle" to "self/handle",
            "conversations/list-ids" to "conversations/list-ids",
            "mls/key-packages/self/acme-corp.com/count" to "mls/key-packages/self/acme-corp.com/count",
            "conversations/one2one/acme-corp.com/9a1d6c0e" to "conversations/one2one/acme-corp.com/9a1d6c0***",
            "custom-backend/by-domain/acme-corp.com" to "custom-backend/by-domain/acme-corp.com",
            "feature-configs" to "feature-configs",
        )

        endpoints.forEach { (path, expected) ->
            assertEquals("nginz-https.acme-corp.com/v9/$expected", obfuscatePath(Url("https://nginz-https.acme-corp.com/v9/$path")), path)
        }
    }
}
