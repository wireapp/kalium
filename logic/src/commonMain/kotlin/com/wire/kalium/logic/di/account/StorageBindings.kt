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

import com.wire.kalium.logic.data.connection.AcceptedConnectionEventPersistence
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.receiving.persistAcceptedConnection
import com.wire.kalium.persistence.client.ClientRegistrationStorage
import com.wire.kalium.persistence.client.ClientRegistrationStorageImpl
import com.wire.kalium.persistence.config.UserConfigStorage
import com.wire.kalium.persistence.dao.AppDAO
import com.wire.kalium.persistence.dao.ConnectionDAO
import com.wire.kalium.persistence.dao.MetadataDAO
import com.wire.kalium.persistence.dao.ServiceDAO
import com.wire.kalium.persistence.dao.TeamDAO
import com.wire.kalium.persistence.dao.UserConfigDAO
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.client.ClientDAO
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationMetaDataDAO
import com.wire.kalium.persistence.dao.conversation.SubconversationDAO
import com.wire.kalium.persistence.dao.conversation.folder.ConversationFolderDAO
import com.wire.kalium.persistence.dao.member.MemberDAO
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.message.draft.MessageDraftDAO
import com.wire.kalium.persistence.dao.newclient.NewClientDAO
import com.wire.kalium.persistence.dao.pendingaction.PendingActionDAO
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.userstorage.di.UserStorageProvider
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal object StorageBindings {
    @Provides
    @SingleIn(AccountScope::class)
    fun userStorage(
        @SelfUserId selfUserId: UserId,
        provider: UserStorageProvider,
        platformProperties: PlatformUserStorageProperties,
        kaliumConfigs: KaliumConfigs,
    ): UserStorage = provider.getOrCreate(
        selfUserId,
        platformProperties,
        kaliumConfigs.shouldEncryptData(),
        kaliumConfigs.dbInvalidationControlEnabled,
    )

    @Provides fun userDAO(storage: UserStorage): UserDAO = storage.database.userDAO
    @Provides fun userConfigDAO(storage: UserStorage): UserConfigDAO = storage.database.userConfigDAO
    @Provides fun userPrefsDAO(storage: UserStorage): UserConfigStorage = storage.database.userPrefsDAO
    @Provides fun clientDAO(storage: UserStorage): ClientDAO = storage.database.clientDAO
    @Provides fun newClientDAO(storage: UserStorage): NewClientDAO = storage.database.newClientDAO
    @Provides fun conversationDAO(storage: UserStorage): ConversationDAO = storage.database.conversationDAO
    @Provides fun conversationMetaDataDAO(storage: UserStorage): ConversationMetaDataDAO = storage.database.conversationMetaDataDAO
    @Provides fun conversationFolderDAO(storage: UserStorage): ConversationFolderDAO = storage.database.conversationFolderDAO
    @Provides fun subconversationDAO(storage: UserStorage): SubconversationDAO = storage.database.subconversationDAO
    @Provides fun memberDAO(storage: UserStorage): MemberDAO = storage.database.memberDAO
    @Provides fun messageDAO(storage: UserStorage): MessageDAO = storage.database.messageDAO
    @Provides fun messageDraftDAO(storage: UserStorage): MessageDraftDAO = storage.database.messageDraftDAO
    @Provides fun connectionDAO(storage: UserStorage): ConnectionDAO = storage.database.connectionDAO
    @Provides fun teamDAO(storage: UserStorage): TeamDAO = storage.database.teamDAO
    @Provides fun serviceDAO(storage: UserStorage): ServiceDAO = storage.database.serviceDAO
    @Provides fun appDAO(storage: UserStorage): AppDAO = storage.database.appDAO
    @Provides fun pendingActionDAO(storage: UserStorage): PendingActionDAO = storage.database.pendingActionDAO
    @Provides fun metadataDAO(storage: UserStorage): MetadataDAO = storage.database.metadataDAO

    @Provides fun clientRegistrationStorage(metadataDAO: MetadataDAO): ClientRegistrationStorage =
        ClientRegistrationStorageImpl(metadataDAO)

    @Provides
    fun acceptedConnectionEventPersistence(storage: UserStorage): AcceptedConnectionEventPersistence =
        AcceptedConnectionEventPersistence { connection ->
            storage.database.writeMessageEffects { persistAcceptedConnection(connection) }
        }
}
