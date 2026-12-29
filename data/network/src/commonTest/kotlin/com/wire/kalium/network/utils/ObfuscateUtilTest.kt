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
    fun givenHost_whenObfuscatingPath_thenItIsLoggedInClearAndEncoded() = assertLoggedUrls(
        "https://wire.com/v9/self" to "wire.com/v9/self",
        "https://prod-nginz-https.wire.com/v9/self" to "prod-nginz-https.wire.com/v9/self",
        "https://evilwire.com/v9/self" to "evilwire.com/v9/self",
        "https://acmecorpbackend/v9/self" to "acmecorpbackend/v9/self",
        "https://a.b/v9/self" to "a.b/v9/self",
        "http://localhost:8080/v9/self" to "localhost/v9/self",
        "https://a\"b.acme-corp.com/v9/self" to "a%22b.acme-corp.com/v9/self",
        "https://$HOST" to "$HOST/",
    )

    @Test
    fun givenPathSegments_whenObfuscatingPath_thenOnlyIdsAreHinted() = assertLoggedPaths(
        // words, versions and domains stay in clear
        "v9/some-new-endpoint/one2one/e2ei/Self" to "v9/some-new-endpoint/one2one/e2ei/Self",
        "v5/custom-backend/by-domain/acme-corp.example.com" to "v5/custom-backend/by-domain/acme-corp.example.com",
        "v9/self/handle" to "v9/self/handle",
        "v9/conversations/list-ids" to "v9/conversations/list-ids",
        "v9/mls/key-packages/self/acme-corp.com/count" to "v9/mls/key-packages/self/acme-corp.com/count",
        "v9/feature-configs" to "v9/feature-configs",
        // IDs keep the first 7 characters
        "v9/conversations/acme-corp.com/$UUID/members/acme-corp.com/$UUID" to
            "v9/conversations/acme-corp.com/9a1d6c0***/members/acme-corp.com/9a1d6c0***",
        "v9/users/$UUID@acme-corp.com" to "v9/users/9a1d6c0***@acme-corp.com",
        "v9/clients/5f2b9e7c4d1a8e3b" to "v9/clients/5f2b9e7***",
        "v9/assets/v4/acme-corp.com/3-1-$UUID" to "v9/assets/v4/acme-corp.com/3-1-9a1***",
        "v9/conversations/one2one/acme-corp.com/9a1d6c0e" to "v9/conversations/one2one/acme-corp.com/9a1d6c0***",
        // an ID no longer than its hint is fully masked
        "v9/clients/abc1234/5" to "v9/clients/{}/{}",
        // reserved characters are encoded
        "v9/some%2Fword%0Aline%22x" to "v9/some%2Fword%0Aline%22x",
    )

    @Test
    fun givenPushTokenInPath_whenObfuscatingPath_thenItIsFullyMasked() = assertLoggedPaths(
        "v9/push/tokens/dGVzdC1wdXNoLXRva2Vu:APA91bHx" to "v9/push/tokens/{}",
        "push/tokens/dGVzdC1wdXNoLXRva2Vu" to "push/tokens/{}",
    )

    @Test
    fun givenCredentialSegmentsInPath_whenObfuscatingPath_thenTheyAreFullyMasked() = assertLoggedPaths(
        "v19/meeting/acme-corp.com/value-One/value-Two/join" to "v19/meeting/acme-corp.com/{}/{}/join",
        "v19/meetings/acme-corp.com/$UUID/invitations/delete" to "v19/meetings/acme-corp.com/9a1d6c0***/invitations/delete",
    )

    @Test
    fun givenTokensSegmentOutsidePush_whenObfuscatingPath_thenTheNextSegmentStaysInClear() = assertLoggedPaths(
        "v9/oauth/tokens/some-word" to "v9/oauth/tokens/some-word",
        "v9/tokens/some-word" to "v9/tokens/some-word",
        "v9/push/some-word" to "v9/push/some-word",
    )

    @Test
    fun givenIdKeysInQuery_whenObfuscatingPath_thenValuesGetTheIdHint() = assertLoggedPaths(
        "v9/notifications?since=$UUID&client=5f2b9e7c4d1a&client_id=5f2b9e7c4d1a&sync_marker=abcdef12" to
            "v9/notifications?since=9a1d6c0***&client=5f2b9e7***&client_id=5f2b9e7***&sync_marker=abcdef1***",
        "v9/self?team=$UUID" to "v9/self?team=9a1d6c0***",
        "v9/mls/key-packages/claim/acme-corp.com/$UUID?skip_own=5f2b9e7c4d1a" to
            "v9/mls/key-packages/claim/acme-corp.com/9a1d6c0***?skip_own=5f2b9e7***",
        "v9/notifications?since=a%26b%3Dcdefgh" to "v9/notifications?since=a%26b%3Dcde***",
    )

    @Test
    fun givenIdKeyWithValueNoLongerThanItsHint_whenObfuscatingPath_thenItIsFullyMasked() = assertLoggedPaths(
        "v9/notifications?client=5f2b9e7&since=abc" to "v9/notifications?client=***&since=***",
        "v9/notifications?since=ab***" to "v9/notifications?since=***",
    )

    @Test
    fun givenCredentialKeysInQuery_whenObfuscatingPath_thenValuesAreFullyMaskedWithoutHint() = assertLoggedPaths(
        "v9/join?code=9275abcd&key=abcdef12&sig=abcdef123&signature=abcdef123&password=hunter22" to
            "v9/join?code=***&key=***&sig=***&signature=***&password=***",
        "v9/join?access_token=eyJhbGci&refresh_token=eyJhbGci&push_token=APA91bHxyz&Device-Token=abcdefgh" to
            "v9/join?access_token=***&refresh_token=***&push_token=***&Device-Token=***",
        "v9/join?CODE=123456&Key=7890&token=42" to "v9/join?CODE=***&Key=***&token=***",
    )

    @Test
    fun givenSignedLink_whenObfuscatingPath_thenSignatureAndCredentialAreMaskedAndSizePageAndCursorStay() = assertLoggedPaths(
        "v9/files?X-Amz-Signature=abcdef123&X-Amz-Credential=AKIAEXAMPLE%2F20261229&size=20&page=2&cursor=eyJwYWdl" to
            "v9/files?X-Amz-Signature=***&X-Amz-Credential=***&size=20&page=2&cursor=eyJwYWdl",
        "v9/files?x-goog-signature=abcdef123&x-goog-credential=svc%40example.com&Signature=abc&credential=abc" to
            "v9/files?x-goog-signature=***&x-goog-credential=***&Signature=***&credential=***",
    )

    @Test
    fun givenContentKeysInQuery_whenObfuscatingPath_thenValuesAreMasked() = assertLoggedPaths(
        "v9/search/contacts?q=alice%20smith&email=alice@acme-corp.com&phone=%2B491701234567&handle=alice" to
            "v9/search/contacts?q=***&email=***&phone=***&handle=***",
    )

    @Test
    fun givenUncoveredQueryValues_whenObfuscatingPath_thenTheyStayInClearAndAreEncoded() = assertLoggedPaths(
        "v9/teams?size=500&page=0&limit=abc&offset=20&cursor=eyJwYWdl&pagingState=abcdef0123456789&domain=acme-corp.com" to
            "v9/teams?size=500&page=0&limit=abc&offset=20&cursor=eyJwYWdl&pagingState=abcdef0123456789&domain=acme-corp.com",
        "v9/teams?cursor=a%26b%3Dc%22d%0Ae" to "v9/teams?cursor=a%26b%3Dc%22d%0Ae",
        "v9/teams?a%22b=1" to "v9/teams?a%22b=1",
    )

    @Test
    fun givenRepeatedQueryKey_whenObfuscatingPath_thenOnlyTheFirstValueIsLogged() = assertLoggedPaths(
        "v9/teams?size=1&size=2" to "v9/teams?size=1",
    )

    @Test
    fun givenText_whenObfuscatingUrls_thenOnlyItsHttpAndWebSocketUrlsAreMasked() = listOf(
        "no url: at Foo.kt:12" to "no url: at Foo.kt:12",
        "https://a.com/x?q=1" to "a.com/x?***",
        "[url=HTTPS://a.com/push/tokens/abc?t=1], {k=wss://b.com/await?client=1}." to "[url=a.com/push/tokens/{}?***], {k=b.com/await?***}.",
        "to \"http://a.com/x\"\nthen ws://b.com/y" to "to \"a.com/x\"\nthen b.com/y",
        "://x http:// file://y foo://https://a.com/$UUID" to "://x http:// file://y foo://a.com/9a1d6c0***",
    ).forEach { (text, expected) -> assertEquals(expected, obfuscateUrls(text)) }

    private fun assertLoggedUrls(vararg cases: Pair<String, String>) = cases.forEach { (url, expected) ->
        assertEquals(expected, obfuscatePath(Url(url)), url)
    }

    private fun assertLoggedPaths(vararg cases: Pair<String, String>) = cases.forEach { (pathAndQuery, expected) ->
        assertEquals("$HOST/$expected", obfuscatePath(Url("https://$HOST/$pathAndQuery")), pathAndQuery)
    }

    private companion object {
        const val HOST = "nginz-https.acme-corp.com"
        const val UUID = "9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"
    }
}
