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
package com.wire.kalium.cells.domain.usecase.create

import com.wire.kalium.cells.domain.CellsRepository
import com.wire.kalium.cells.domain.model.CellNode
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CreateOfficeFileUseCasesTest {

    @Test
    fun givenPath_whenCreatingOfficeFile_thenRepositoryIsCalledWithExtensionContentTypeAndTemplateOfThatKind() = runTest {
        OFFICE_FILES.forEach { file ->
            val repository = repositoryReturning(Either.Right(emptyList()))

            file.create(repository, "some/path")

            verifySuspend {
                repository.createFile(
                    folderName = "some/path${file.extension}",
                    contentType = file.contentType,
                    templateUuid = file.templateUuid
                )
            }
        }
    }

    @Test
    fun givenRepositoryFails_whenCreatingOfficeFile_thenFailureIsReturned() = runTest {
        OFFICE_FILES.forEach { file ->
            val failure = Either.Left(NetworkFailure.FeatureNotSupported)

            val result = file.create(repositoryReturning(failure), "some/path")

            assertEquals(failure, result, "Wrong result for ${file.extension}")
        }
    }

    private fun repositoryReturning(result: Either<NetworkFailure, List<CellNode>>): CellsRepository {
        val repository = mock<CellsRepository>(mode = MockMode.autoUnit)
        everySuspend { repository.createFile(any(), any(), any()) } returns result
        return repository
    }

    private class OfficeFile(
        val extension: String,
        val contentType: String,
        val templateUuid: String,
        val create: suspend (CellsRepository, String) -> Either<CoreFailure, Unit>,
    )

    private companion object {
        val OFFICE_FILES = listOf(
            OfficeFile(
                extension = ".docx",
                contentType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                templateUuid = "01-Microsoft Word.docx",
                create = { repository, path -> CreateDocumentFileUseCaseImpl(repository)(path) },
            ),
            OfficeFile(
                extension = ".xlsx",
                contentType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                templateUuid = "02-Microsoft Excel.xlsx",
                create = { repository, path -> CreateSpreadsheetFileUseCaseImpl(repository)(path) },
            ),
            OfficeFile(
                extension = ".pptx",
                contentType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                templateUuid = "03-Microsoft PowerPoint.pptx",
                create = { repository, path -> CreatePresentationFileUseCaseImpl(repository)(path) },
            ),
        )
    }
}
