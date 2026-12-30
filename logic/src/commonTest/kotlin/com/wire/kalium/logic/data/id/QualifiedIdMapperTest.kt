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

package com.wire.kalium.logic.data.id

import com.wire.kalium.logic.framework.TestUser
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class QualifiedIdMapperTest {

    private val selfUserId = TestUser.USER_ID

    private fun createMapper(selfUserId: QualifiedID = this.selfUserId): QualifiedIdMapper = QualifiedIdMapper(selfUserId)

    @Test
    fun givenAValidString_whenMappingToQualifiedId_thenValueAndDomainAreSplitAtTheLastInnerAtSign() {
        val fallbackDomain = selfUserId.domain
        val qualifiedIdMapper = createMapper()

        listOf(
            "mocked-value@mocked.domain" to QualifiedID("mocked-value", "mocked.domain"),
            "conversationId" to QualifiedID("conversationId", fallbackDomain),
            "conversationId@" to QualifiedID("conversationId", fallbackDomain),
            "@conversationId" to QualifiedID("conversationId", fallbackDomain),
            "@conversationId@" to QualifiedID("conversationId", fallbackDomain),
            "@conversationId@dom" to QualifiedID("conversationId", "dom"),
            "convers@ationId@dom" to QualifiedID("convers@ationId", "dom"),
            "@convers@ationId@dom" to QualifiedID("convers@ationId", "dom"),
            "conversationId@@dom" to QualifiedID("conversationId@", "dom"),
        ).forEach { (input, expected) ->
            assertEquals(expected, qualifiedIdMapper.fromStringToQualifiedID(input), "input: $input")
        }
    }

    @Test
    fun givenAnEmptyString_whenMappingToQualifiedId_thenThrowsIllegalArgumentException() = runTest {
        // Given
        val conversationId = ""
        val qualifiedIdMapper = createMapper()

        // When
        assertFailsWith<IllegalArgumentException> {
            qualifiedIdMapper.fromStringToQualifiedID(conversationId)
        }
    }

    @Test
    fun givenAStringWithOnlyAtSign_whenMappingToQualifiedId_thenThrowsIllegalArgumentException() = runTest {
        // Given
        val conversationId = "@"
        val qualifiedIdMapper = createMapper()

        // When
        assertFailsWith<IllegalArgumentException> {
            qualifiedIdMapper.fromStringToQualifiedID(conversationId)
        }
    }

    @Test
    fun givenBlankSelfDomain_whenMappingToQualifiedId_thenReturnsEmptyDomainAndDoesNotCrash() = runTest {
        val mapper = QualifiedIdMapper(selfUserId = QualifiedID("self-id", ""))
        val result = mapper.fromStringToQualifiedID("conversationId")

        assertEquals(
            QualifiedID(value = "conversationId", domain = ""),
            result
        )
    }

}
