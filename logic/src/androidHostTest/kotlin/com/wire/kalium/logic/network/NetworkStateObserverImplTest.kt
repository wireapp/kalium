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
package com.wire.kalium.logic.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.network.CurrentNetwork
import com.wire.kalium.network.NetworkState
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import kotlin.test.Test
import kotlin.test.assertEquals

@Suppress("MaxLineLength")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class NetworkStateObserverImplTest {

    private val dispatcher = TestKaliumDispatcher

    @Test
    fun givenNoNetworkConnected_thenStateIsNotConnected() = runTest(dispatcher.default) {
        val (_, observer) = Arrangement().arrange()

        assertEquals(NetworkState.NotConnected, observer.observeNetworkState().value)
        assertEquals(null, observer.observeCurrentNetwork().value)
    }

    @Test
    fun givenOneNetworkConnectedWithoutInternetValidated_thenStateIsConnectedWithoutInternet() = runTest(dispatcher.default) {
        val (_, observer) = Arrangement()
            .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = false)
            .arrange()

        assertEquals(NetworkState.ConnectedWithoutInternet, observer.observeNetworkState().value)
        assertEquals(NetworkType.MOBILE.toCurrentNetwork(false), observer.observeCurrentNetwork().value)
    }

    @Test
    fun givenOneNetworkConnectedWithInternetValidated_thenStateIsConnectedWithInternet() = runTest(dispatcher.default) {
        val (_, observer) = Arrangement()
            .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
            .arrange()

        assertEquals(NetworkState.ConnectedWithInternet, observer.observeNetworkState().value)
        assertEquals(NetworkType.MOBILE.toCurrentNetwork(true), observer.observeCurrentNetwork().value)
    }

    @Test
    fun givenNoNetworkConnected_whenOneConnectsWithoutInternetValidated_thenStateChangesToConnectedWithoutInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement().arrange()

            observer.assertBothFlows(
                before = NetworkState.NotConnected to null,
                after = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false)
            ) {
                arrangement.connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = false)
            }
        }

    @Test
    fun givenNoNetworkConnected_whenOneConnectsWithInternetValidated_thenStateChangesToConnectedWithInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement().arrange()

            observer.assertBothFlows(
                before = NetworkState.NotConnected to null,
                after = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true)
            ) {
                arrangement.connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
            }
        }

    @Test
    fun givenOneNetworkConnectedWithInternetValidated_whenItLosesInternetValidation_thenStateChangesToConnectedWithoutInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .arrange()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
                after = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false)
            ) {
                arrangement.changeNetworkCapabilities(networkType = NetworkType.MOBILE, withInternetValidated = false)
            }
        }

    @Test
    fun givenOneNetworkConnectedWithInternetValidated_whenItDisconnects_thenStateChangesToNotConnected() = runTest(dispatcher.default) {
        val (arrangement, observer) = Arrangement()
            .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
            .arrange()

        observer.assertBothFlows(
            before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
            after = NetworkState.NotConnected to null
        ) {
            arrangement.disconnectNetwork(networkType = NetworkType.MOBILE)
        }
    }

    @Test
    fun givenOneNetworkConnectedWithInternetValidated_whenOtherConnectsWithInternetValidated_thenOnlyCurrentNetworkChanges() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .arrange()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
                after = NetworkState.ConnectedWithInternet to NetworkType.WIFI.toCurrentNetwork(true)
            ) {
                arrangement.connectNetwork(networkType = NetworkType.WIFI, setAsDefault = true, withInternetValidated = true)
            }
        }

    @Test
    fun givenBothNetworksConnectedWithInternetValidated_whenDefaultDisconnectsAndDefaultIsChanged_thenOnlyCurrentNetworkChanges() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .connectNetwork(networkType = NetworkType.WIFI, setAsDefault = false, withInternetValidated = true)
                .arrange()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
                after = NetworkState.ConnectedWithInternet to NetworkType.WIFI.toCurrentNetwork(true)
            ) {
                arrangement.disconnectNetwork(networkType = NetworkType.MOBILE)
            }
        }

    @Test
    fun givenBothNetworksConnectedWithInternetValidated_whenOtherDisconnects_thenStateDoesNotChange() = runTest(dispatcher.default) {
        val (arrangement, observer) = Arrangement()
            .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
            .connectNetwork(networkType = NetworkType.WIFI, setAsDefault = false, withInternetValidated = true)
            .arrange()

        observer.assertBothFlows(
            before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
            after = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true)
        ) {
            arrangement.disconnectNetwork(networkType = NetworkType.WIFI)
        }
    }

    @Test
    fun givenBothNetworksConnectedWithInternetValidated_whenDefaultNetworkChanges_thenOnlyCurrentNetworkChanges() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .connectNetwork(networkType = NetworkType.WIFI, setAsDefault = false, withInternetValidated = true)
                .changeDefaultNetwork(NetworkType.MOBILE)
                .arrange()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
                after = NetworkState.ConnectedWithInternet to NetworkType.WIFI.toCurrentNetwork(true)
            ) {
                arrangement.changeDefaultNetwork(NetworkType.WIFI)
            }
        }

    @Test
    fun givenOneNetworkConnectedWithInternetValidated_whenItChangesToBlocked_thenStateChangesToConnectedWithoutInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .arrange()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true),
                after = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false)
            ) {
                arrangement.changeNetworkBlocked(NetworkType.MOBILE, true)
            }
        }

    @Test
    fun givenOneNetworkConnectedWithInternetValidatedButBlocked_whenItChangesToNotBlocked_thenStateChangesToConnectedWithInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                .arrange()
            // needs to be done after the observer is created to be handled by the callback as it's not a network state but just a network event
            arrangement.changeNetworkBlocked(NetworkType.MOBILE, true)
            advanceUntilIdle()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false),
                after = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true)
            ) {
                arrangement.changeNetworkBlocked(NetworkType.MOBILE, false)
            }
        }

    @Test
    fun givenNetworkNotConnectedAndButBlocked_whenItChangesToNotBlocked_thenStateChangesToConnectedWithInternet() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement().arrange()

            observer.assertBothFlows(
                before = NetworkState.NotConnected to null,
                after = NetworkState.ConnectedWithInternet to NetworkType.MOBILE.toCurrentNetwork(true)
            ) {
                arrangement.connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = true)
                arrangement.changeNetworkBlocked(NetworkType.MOBILE, false)
            }
        }

    @Test
    fun givenOneNetworkConnectedWithoutInternetValidated_whenItChangesToBlocked_thenStateDoesNotChange() = runTest(dispatcher.default) {
        val (arrangement, observer) = Arrangement()
            .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = false)
            .arrange()

        observer.assertBothFlows(
            before = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false),
            after = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false)
        ) {
            arrangement.changeNetworkBlocked(NetworkType.MOBILE, true)
        }
    }

    @Test
    fun givenOneNetworkConnectedWithoutInternetValidatedButBlocked_whenItChangesToNotBlocked_thenStateDoesNotChange() =
        runTest(dispatcher.default) {
            val (arrangement, observer) = Arrangement()
                .connectNetwork(networkType = NetworkType.MOBILE, setAsDefault = true, withInternetValidated = false)
                .arrange()
            // needs to be done after the observer is created to be handled by the callback as it's not a network state but just a network event
            arrangement.changeNetworkBlocked(NetworkType.MOBILE, true)
            advanceUntilIdle()

            observer.assertBothFlows(
                before = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false),
                after = NetworkState.ConnectedWithoutInternet to NetworkType.MOBILE.toCurrentNetwork(false)
            ) {
                arrangement.changeNetworkBlocked(NetworkType.MOBILE, false)
            }
        }

    /** Runs [event] while both flows are collected. A flow whose value is the same [before] and [after] must not emit again. */
    private suspend fun NetworkStateObserverImpl.assertBothFlows(
        before: Pair<NetworkState, CurrentNetwork?>,
        after: Pair<NetworkState, CurrentNetwork?>,
        event: () -> Unit
    ) = observeNetworkState().test {
        val states = this
        observeCurrentNetwork().test {
            val networks = this
            assertEquals(before.first, states.awaitItem())
            assertEquals(before.second, networks.awaitItem())

            event()

            if (after.first != before.first) assertEquals(after.first, states.awaitItem())
            if (after.second != before.second) assertEquals(after.second, networks.awaitItem())
            states.expectNoEvents()
            networks.expectNoEvents()
        }
    }

    /*
     * All the network logic and changes emulated by functions in this class are following Android network state documentation and examples
     * https://developer.android.com/training/basics/network-ops/reading-network-state
     */
    inner class Arrangement {
        private val context: Context = ApplicationProvider.getApplicationContext()
        private val connectivityManager: ConnectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        private val networkStateObserverImpl: NetworkStateObserverImpl by lazy { NetworkStateObserverImpl(context, dispatcher) }

        init {
            shadowOf(connectivityManager).apply {
                clearAllNetworks()
                setActiveNetworkInfo(null)
                setDefaultNetworkActive(false)
            }
        }

        fun changeDefaultNetwork(networkType: NetworkType) = apply {
            connectivityManager.getNetworkByType(networkType)?.let { network ->
                changeDefaultNetwork(network)
            }
        }

        private fun changeDefaultNetwork(network: Network) = apply {
            connectivityManager.getNetworkInfo(network)?.let { networkInfo ->
                shadowOf(connectivityManager).apply {
                    setActiveNetworkInfo(networkInfo)
                    setDefaultNetworkActive(true)
                }
            }
            (connectivityManager.getNetworkCapabilities(network) ?: ShadowNetworkCapabilities.newInstance()).let { capabilities ->
                shadowOf(connectivityManager).apply {
                    networkCallbacks.forEach {
                        // when registerDefaultNetworkCallback is used and default network changes, onAvailable is called for that one
                        it.onAvailable(network)
                        // when network becomes available, onCapabilitiesChanged is also called right after
                        it.onCapabilitiesChanged(network, capabilities)
                    }
                }
            }
        }

        fun changeNetworkCapabilities(networkType: NetworkType, withInternetValidated: Boolean) = apply {
            connectivityManager.getNetworkByType(networkType)
                ?.let { network ->
                    connectivityManager.getNetworkCapabilities(network)?.apply {
                        shadowOf(this)
                            .apply {
                                if (withInternetValidated) addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                else removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                if (withInternetValidated) addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                                else removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                            }
                    }?.let { newCapabilities ->
                        shadowOf(connectivityManager).apply {
                            setNetworkCapabilities(network, newCapabilities)
                            // when registerDefaultNetworkCallback is used, onCapabilitiesChanged is called only for the default network
                            if (connectivityManager.activeNetwork == network) {
                                networkCallbacks.forEach {
                                    it.onCapabilitiesChanged(network, newCapabilities)
                                }
                            }
                        }
                    }
                }
        }

        fun connectNetwork(networkType: NetworkType, setAsDefault: Boolean, withInternetValidated: Boolean) = apply {
            val network = networkType.mock
            val networkInfo = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, networkType.type, 0, true, true)
            shadowOf(connectivityManager).apply {
                addNetwork(network, networkInfo)
            }
            changeNetworkCapabilities(networkType, withInternetValidated)
            if (setAsDefault) {
                changeDefaultNetwork(networkType)
            }
        }

        fun disconnectNetwork(networkType: NetworkType) = apply {
            connectivityManager.getNetworkByType(networkType)?.let { network ->
                (connectivityManager.activeNetwork == network).let { isDefaultNetwork ->
                    shadowOf(connectivityManager).apply {
                        removeNetwork(network)
                        // when registerDefaultNetworkCallback is used, when default network is lost, changes to another available network
                        // and if there is no other network available, onLost is called for the default network
                        if (isDefaultNetwork) {
                            connectivityManager.allNetworks.firstOrNull { it != network }.let { otherNetwork ->
                                if (otherNetwork != null) { // switched automatically to another available network
                                    changeDefaultNetwork(otherNetwork)
                                } else { // no other network available, clear default network
                                    setActiveNetworkInfo(null)
                                    setDefaultNetworkActive(false)
                                    networkCallbacks.forEach {
                                        it.onLost(network)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun changeNetworkBlocked(networkType: NetworkType, isBlocked: Boolean) = apply {
            connectivityManager.getNetworkByType(networkType)?.let { network ->
                shadowOf(connectivityManager).networkCallbacks.forEach {
                    it.onBlockedStatusChanged(network, isBlocked)
                }
            }
        }

        private fun ConnectivityManager.getNetworkByType(networkType: NetworkType): Network? = allNetworks.firstOrNull {
            getNetworkInfo(it)?.type == networkType.type
        }

        internal fun arrange() = this to networkStateObserverImpl
    }

    enum class NetworkType(val type: Int, val mock: Network) {
        WIFI(ConnectivityManager.TYPE_WIFI, ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI)),
        MOBILE(ConnectivityManager.TYPE_MOBILE, ShadowNetwork.newInstance(ConnectivityManager.TYPE_MOBILE)),
    }

    fun NetworkType.toCurrentNetworkType() = when (this) {
        NetworkType.WIFI -> CurrentNetwork.Type.WIFI
        NetworkType.MOBILE -> CurrentNetwork.Type.CELLULAR
    }

    fun NetworkType.toCurrentNetwork(hasInternetAccess: Boolean) =
        CurrentNetwork(this.mock.networkHandle.toString(), this.toCurrentNetworkType(), hasInternetAccess)
}
