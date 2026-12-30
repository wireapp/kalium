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

package com.wire.kalium.logic.data.properties

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.isLeft
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.api.authenticated.properties.PropertyKey
import com.wire.kalium.network.api.base.authenticated.properties.PropertiesApi
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserPropertyRepositoryTest {

    @Test
    fun whenUserEnablingReadReceipts_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withUpdateReadReceiptsSuccess()
            .withUpdateReadReceiptsLocallySuccess()
            .arrange()

        val result = repository.setReadReceiptsEnabled()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.setProperty(any(), any())
        }

        verifySuspend {
            arrangement.userConfigRepository.setReadReceiptsStatus(true)
        }
    }

    @Test
    fun whenUserDisablingReadReceipts_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withDeleteReadReceiptsSuccess()
            .withUpdateReadReceiptsLocallySuccess()
            .arrange()

        val result = repository.deleteReadReceiptsProperty()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.deleteProperty(any())
        }

        verifySuspend {
            arrangement.userConfigRepository.setReadReceiptsStatus(false)
        }
    }

    @Test
    fun whenUserReadReceiptsNotPresent_thenShouldReturnsReceiptsAsDefaultFalse() = runTest {
        val (arrangement, repository) = Arrangement()
            .withNullReadReceiptsStatus()
            .arrange()

        val result = repository.getReadReceiptsStatus()

        assertFalse(result)
        verifySuspend {
            arrangement.userConfigRepository.isReadReceiptsEnabled()
        }
    }

    @Test
    fun whenSyncingPropertiesStatusesAndValuesExist_thenShouldPersistAllValues() = runTest {
        assertSyncPersists(
            PropertyKey.WIRE_RECEIPT_MODE to JsonPrimitive(1),
            PropertyKey.WIRE_TYPING_INDICATOR_MODE to JsonPrimitive(0),
            PropertyKey.WIRE_LINK_PREVIEWS to JsonPrimitive(1),
            PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE to JsonPrimitive(1),
            readReceipts = true, typingIndicator = false, linkPreviews = true, screenshotCensoring = true
        )
        assertSyncPersists(
            PropertyKey.WIRE_RECEIPT_MODE to JsonPrimitive("1"),
            PropertyKey.WIRE_TYPING_INDICATOR_MODE to JsonPrimitive("0"),
            PropertyKey.WIRE_LINK_PREVIEWS to JsonPrimitive("1"),
            PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE to JsonPrimitive("1"),
            readReceipts = true, typingIndicator = false, linkPreviews = true, screenshotCensoring = true
        )
    }

    @Test
    fun whenSyncingPropertiesStatusesAndSomeValuesMissing_thenShouldPersistTheirDefaults() = runTest {
        assertSyncPersists(readReceipts = true, typingIndicator = true, linkPreviews = false, screenshotCensoring = false)
        assertSyncPersists(
            PropertyKey.WIRE_RECEIPT_MODE to JsonPrimitive(1),
            readReceipts = true, typingIndicator = true, linkPreviews = false, screenshotCensoring = false
        )
        assertSyncPersists(
            PropertyKey.WIRE_RECEIPT_MODE to JsonPrimitive(0),
            readReceipts = false, typingIndicator = true, linkPreviews = false, screenshotCensoring = false
        )
        assertSyncPersists(
            PropertyKey.WIRE_TYPING_INDICATOR_MODE to JsonPrimitive(0),
            readReceipts = true, typingIndicator = false, linkPreviews = false, screenshotCensoring = false
        )
        assertSyncPersists(
            PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE to JsonPrimitive(1),
            readReceipts = true, typingIndicator = true, linkPreviews = false, screenshotCensoring = true
        )
        assertSyncPersists(
            PropertyKey.WIRE_TYPING_INDICATOR_MODE to JsonPrimitive(1),
            PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE to JsonPrimitive(0),
            readReceipts = true, typingIndicator = true, linkPreviews = false, screenshotCensoring = false
        )
    }

    private suspend fun assertSyncPersists(
        vararg properties: Pair<PropertyKey, JsonPrimitive>,
        readReceipts: Boolean,
        typingIndicator: Boolean,
        linkPreviews: Boolean,
        screenshotCensoring: Boolean
    ) {
        val (arrangement, repository) = Arrangement()
            .withGetPropertiesValuesReturning(JsonObject(properties.associate { (property, value) -> property.key to value }))
            .withUpdateReadReceiptsLocallySuccess()
            .withUpdateTypingIndicatorLocallySuccess()
            .withUpdateLinkPreviewsLocallySuccess()
            .withUpdateScreenshotCensoringLocallySuccess()
            .arrange()

        val result = repository.syncPropertiesStatuses()

        result.shouldSucceed()
        verifySuspend { arrangement.propertiesApi.getPropertiesValues() }
        verifySuspend { arrangement.userConfigRepository.setReadReceiptsStatus(readReceipts) }
        verifySuspend { arrangement.userConfigRepository.setTypingIndicatorStatus(typingIndicator) }
        verifySuspend { arrangement.userConfigRepository.setLinkPreviewsStatus(linkPreviews) }
        verifySuspend { arrangement.userConfigRepository.setScreenshotCensoringConfig(screenshotCensoring) }
    }

    @Test
    fun whenSyncingPropertiesStatusesAndBulkEndpointFails_thenShouldReturnFailureAndPersistNothing() = runTest {
        listOf(HttpStatusCode.BadRequest, HttpStatusCode.NotFound).forEach { statusCode ->
            val (arrangement, repository) = Arrangement()
                .withGetPropertiesValuesFailing(statusCode)
                .arrange()

            val result = repository.syncPropertiesStatuses()

            assertTrue(result.isLeft(), "$statusCode")
            verifySuspend { arrangement.propertiesApi.getPropertiesValues() }
            verifySuspend(VerifyMode.not) { arrangement.userConfigRepository.setReadReceiptsStatus(any()) }
            verifySuspend(VerifyMode.not) { arrangement.userConfigRepository.setTypingIndicatorStatus(any()) }
            verifySuspend(VerifyMode.not) { arrangement.userConfigRepository.setLinkPreviewsStatus(any()) }
            verifySuspend(VerifyMode.not) { arrangement.userConfigRepository.setScreenshotCensoringConfig(any()) }
        }
    }

    @Test
    fun whenUserEnablingLinkPreviews_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withSetLinkPreviewsEnabledSuccess()
            .withUpdateLinkPreviewsLocallySuccess()
            .arrange()

        val result = repository.setLinkPreviewsEnabled()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.setProperty(PropertyKey.WIRE_LINK_PREVIEWS, 1)
        }
        verifySuspend {
            arrangement.userConfigRepository.setLinkPreviewsStatus(true)
        }
    }

    @Test
    fun whenUserDisablingLinkPreviews_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withDeleteLinkPreviewsSuccess()
            .withUpdateLinkPreviewsLocallySuccess()
            .arrange()

        val result = repository.deleteLinkPreviewsProperty()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.deleteProperty(PropertyKey.WIRE_LINK_PREVIEWS)
        }
        verifySuspend {
            arrangement.userConfigRepository.setLinkPreviewsStatus(false)
        }
    }

    @Test
    fun whenUserEnablingScreenshotCensoring_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withSetScreenshotCensoringEnabledSuccess()
            .withUpdateScreenshotCensoringLocallySuccess()
            .arrange()

        val result = repository.setScreenshotCensoringEnabled()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.setProperty(PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE, 1)
        }
        verifySuspend {
            arrangement.userConfigRepository.setScreenshotCensoringConfig(true)
        }
    }

    @Test
    fun whenUserDisablingScreenshotCensoring_thenShouldCallApiAndLocalStorageWithCorrectArgs() = runTest {
        val (arrangement, repository) = Arrangement()
            .withDeleteScreenshotCensoringSuccess()
            .withUpdateScreenshotCensoringLocallySuccess()
            .arrange()

        val result = repository.deleteScreenshotCensoringProperty()

        result.shouldSucceed()
        verifySuspend {
            arrangement.propertiesApi.deleteProperty(PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE)
        }
        verifySuspend {
            arrangement.userConfigRepository.setScreenshotCensoringConfig(false)
        }
    }

    private class Arrangement {
        val propertiesApi = mock<PropertiesApi>()
        val userConfigRepository = mock<UserConfigRepository>()

        private val userPropertyRepository = UserPropertyDataSource(
            readReceipts = ReadReceiptsPropertyDataSource(propertiesApi, userConfigRepository),
            typingIndicator = TypingIndicatorPropertyDataSource(propertiesApi, userConfigRepository),
            linkPreviews = LinkPreviewsPropertyDataSource(propertiesApi, userConfigRepository),
            screenshotCensoring = ScreenshotCensoringPropertyDataSource(propertiesApi, userConfigRepository),
            userPropertiesSync = UserPropertiesSyncDataSource(propertiesApi, userConfigRepository),
        )

        suspend fun withUpdateReadReceiptsSuccess() = apply {
            everySuspend {
                propertiesApi.setProperty(PropertyKey.WIRE_RECEIPT_MODE, 1)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withGetPropertiesValuesReturning(value: JsonObject) = apply {
            everySuspend {
                propertiesApi.getPropertiesValues()
            } returns NetworkResponse.Success(value, mapOf(), 200)
        }

        suspend fun withGetPropertiesValuesFailing(statusCode: HttpStatusCode) = apply {
            everySuspend {
                propertiesApi.getPropertiesValues()
            } returns NetworkResponse.Error(
                KaliumException.InvalidRequestError(
                    GenericAPIErrorResponse(
                        code = statusCode.value,
                        label = "error",
                        message = statusCode.description
                    )
                )
            )
        }

        suspend fun withDeleteReadReceiptsSuccess() = apply {
            everySuspend {
                propertiesApi.deleteProperty(PropertyKey.WIRE_RECEIPT_MODE)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withSetLinkPreviewsEnabledSuccess() = apply {
            everySuspend {
                propertiesApi.setProperty(PropertyKey.WIRE_LINK_PREVIEWS, 1)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withDeleteLinkPreviewsSuccess() = apply {
            everySuspend {
                propertiesApi.deleteProperty(PropertyKey.WIRE_LINK_PREVIEWS)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withSetScreenshotCensoringEnabledSuccess() = apply {
            everySuspend {
                propertiesApi.setProperty(PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE, 1)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withDeleteScreenshotCensoringSuccess() = apply {
            everySuspend {
                propertiesApi.deleteProperty(PropertyKey.WIRE_SCREENSHOT_CENSORING_MODE)
            } returns NetworkResponse.Success(Unit, mapOf(), 200)
        }

        suspend fun withUpdateReadReceiptsLocallySuccess() = apply {
            everySuspend {
                userConfigRepository.setReadReceiptsStatus(any())
            } returns Either.Right(Unit)
        }

        suspend fun withUpdateTypingIndicatorLocallySuccess() = apply {
            everySuspend {
                userConfigRepository.setTypingIndicatorStatus(any())
            } returns Either.Right(Unit)
        }

        suspend fun withUpdateLinkPreviewsLocallySuccess() = apply {
            everySuspend {
                userConfigRepository.setLinkPreviewsStatus(any())
            } returns Either.Right(Unit)
        }

        suspend fun withUpdateScreenshotCensoringLocallySuccess() = apply {
            everySuspend {
                userConfigRepository.setScreenshotCensoringConfig(any())
            } returns Either.Right(Unit)
        }

        suspend fun withNullReadReceiptsStatus() = apply {
            everySuspend {
                userConfigRepository.isReadReceiptsEnabled()
            } returns flowOf(Either.Left(StorageFailure.DataNotFound))
        }

        fun arrange() = this to userPropertyRepository
    }
}
