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
package com.wire.kalium.logic.feature.search

public class SearchScope internal constructor(private val account: SearchAccessors) {
    public val refreshContactStatuses: RefreshContactStatusesUseCase get() = account.refreshContactStatuses
    public val searchUsersByName: SearchUsersByNameUseCase get() = account.searchUsersByName
    public val searchUsersByHandle: SearchUsersByHandleUseCase get() = account.searchUsersByHandle
    public val federatedSearchParser: FederatedSearchParser get() = account.federatedSearchParser
    public val isFederationSearchAllowedUseCase: IsFederationSearchAllowedUseCase get() = account.isFederationSearchAllowedUseCase
}

/** What [SearchScope] reads from the account graph. */
internal interface SearchAccessors {
    val refreshContactStatuses: RefreshContactStatusesUseCase
    val searchUsersByName: SearchUsersByNameUseCase
    val searchUsersByHandle: SearchUsersByHandleUseCase
    val federatedSearchParser: FederatedSearchParser
    val isFederationSearchAllowedUseCase: IsFederationSearchAllowedUseCase
}
