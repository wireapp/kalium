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

package com.wire.kalium.calling.notifications

import com.sun.jna.Library
import com.sun.jna.Platform

// glibc <dlfcn.h>
private const val RTLD_LAZY = 0x1
private const val RTLD_DEEPBIND = 0x8

/**
 * JNA options for loading libavs. On desktop Linux, libavs must resolve its own symbols first.
 *
 * The Linux libavs exports its internal `json_object_*` helpers (a shim over libre's odict) and calls them through its
 * PLT. json-glib, which a JVM on Linux loads through GIO, exports a `json_object_get_type` that returns a GType, and the
 * dynamic loader binds libavs to it. AVS then cannot parse its own call config ("ttl" is not an int, "ice_servers" is
 * not an array), `config_update` fails, the ready handler never fires, and every call blocks forever.
 * `RTLD_DEEPBIND` makes libavs prefer its own definitions.
 *
 * Android is excluded (`Platform.isLinux` is false there): its libavs exports only the calling API, and bionic's
 * `dlopen` rejects `RTLD_DEEPBIND`. macOS needs nothing: its two-level namespace already binds each library to its own
 * definitions.
 *
 * Whichever `Native.load("avs", ...)` runs first in a process decides the flags, so every loader must use these.
 */
internal fun avsLibraryOptions(isDesktopLinux: Boolean = Platform.isLinux()): Map<String, Any> =
    if (isDesktopLinux) mapOf(Library.OPTION_OPEN_FLAGS to (RTLD_LAZY or RTLD_DEEPBIND)) else emptyMap()
