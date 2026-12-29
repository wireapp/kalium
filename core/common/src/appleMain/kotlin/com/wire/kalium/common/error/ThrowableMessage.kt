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
package com.wire.kalium.common.error

import co.touchlab.sqliter.interop.SQLiteException
import com.wire.crypto.CoreCryptoException
import com.wire.crypto.E2eiException
import com.wire.crypto.EpochChangedReportingException
import com.wire.crypto.InternalException
import com.wire.crypto.LoggingException
import com.wire.crypto.MlsException
import com.wire.crypto.MlsTransportException
import com.wire.crypto.NewHistoryClientReportingException
import com.wire.crypto.PkiEnvironmentHooksException
import com.wire.crypto.ProteusException as CoreCryptoProteusException

internal actual fun Throwable.messageForLog(): String? = when (this) {
    is SQLiteException,
    is CoreCryptoException,
    is MlsException,
    is E2eiException,
    is CoreCryptoProteusException,
    is MlsTransportException,
    is PkiEnvironmentHooksException,
    is EpochChangedReportingException,
    is LoggingException,
    is NewHistoryClientReportingException,
    is InternalException -> message
    else -> null
}
