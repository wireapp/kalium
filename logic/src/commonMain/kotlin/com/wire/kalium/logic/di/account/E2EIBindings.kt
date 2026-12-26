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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.e2ei.CertificateRevocationListRepository
import com.wire.kalium.logic.data.e2ei.CertificateRevocationListRepositoryDataSource
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.feature.client.FinalizeMLSClientAfterE2EIEnrollmentUseCase
import com.wire.kalium.logic.feature.client.FinalizeMLSClientAfterE2EIEnrollmentUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.CheckCrlRevocationListUseCase
import com.wire.kalium.logic.feature.e2ei.SyncCertificateRevocationListUseCase
import com.wire.kalium.logic.feature.e2ei.SyncCertificateRevocationListUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.EnrollE2EIUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.EnrollE2EIUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.FetchMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchMLSVerificationStatusUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.GetMLSClientIdentityUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetMLSClientIdentityUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.GetMembersE2EICertificateStatusesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetMembersE2EICertificateStatusesUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.GetUserMlsClientIdentitiesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetUserMlsClientIdentitiesUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.IsOtherUserE2EIVerifiedUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.IsOtherUserE2EIVerifiedUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveCertificateRevocationForSelfClientUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveCertificateRevocationForSelfClientUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCaseImpl
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.feature.user.MarkEnablingE2EIAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkEnablingE2EIAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveE2EIRequiredUseCase
import com.wire.kalium.logic.feature.user.ObserveE2EIRequiredUseCaseImpl
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCase
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** End-to-end identity: certificates, revocation lists and verification status. */
@BindingContainer
internal interface E2EIBindings {
    @Binds val EnrollE2EIUseCaseImpl.bind: EnrollE2EIUseCase
    @Binds val FinalizeMLSClientAfterE2EIEnrollmentUseCaseImpl.bind: FinalizeMLSClientAfterE2EIEnrollmentUseCase
    @Binds val GetMLSClientIdentityUseCaseImpl.bind: GetMLSClientIdentityUseCase
    @Binds val IsOtherUserE2EIVerifiedUseCaseImpl.bind: IsOtherUserE2EIVerifiedUseCase
    @Binds val GetUserMlsClientIdentitiesUseCaseImpl.bind: GetUserMlsClientIdentitiesUseCase
    @Binds val GetMembersE2EICertificateStatusesUseCaseImpl.bind: GetMembersE2EICertificateStatusesUseCase
    @Binds val ObserveCertificateRevocationForSelfClientUseCaseImpl.bind: ObserveCertificateRevocationForSelfClientUseCase
    @Binds val SyncCertificateRevocationListUseCaseImpl.bind: SyncCertificateRevocationListUseCase
    @Binds val CertificateRevocationListRepositoryDataSource.bind: CertificateRevocationListRepository
    @Binds val FetchMLSVerificationStatusUseCaseImpl.bind: FetchMLSVerificationStatusUseCase
    @Binds val FetchConversationMLSVerificationStatusUseCaseImpl.bind: FetchConversationMLSVerificationStatusUseCase
    @Binds val ObserveE2EIConversationsVerificationStatusesUseCaseImpl.bind: ObserveE2EIConversationsVerificationStatusesUseCase
    @Binds val ObserveE2EIRequiredUseCaseImpl.bind: ObserveE2EIRequiredUseCase
    @Binds val MarkEnablingE2EIAsNotifiedUseCaseImpl.bind: MarkEnablingE2EIAsNotifiedUseCase
    @Binds val ObserveShouldNotifyForRevokedCertificateUseCaseImpl.bind: ObserveShouldNotifyForRevokedCertificateUseCase
    @Binds val MarkNotifyForRevokedCertificateAsNotifiedUseCaseImpl.bind: MarkNotifyForRevokedCertificateAsNotifiedUseCase

    companion object {
        @Provides
        fun checkCrlRevocationList(
            e2eiRepository: E2EIRepository,
            isE2EIEnabledUseCase: IsE2EIEnabledUseCase,
            kaliumLogger: KaliumLogger,
        ): CheckCrlRevocationListUseCase = CheckCrlRevocationListUseCase(e2eiRepository, isE2EIEnabledUseCase, kaliumLogger)
    }
}
