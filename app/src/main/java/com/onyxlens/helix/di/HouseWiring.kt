package com.onyxlens.helix.di

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import com.onyxlens.helix.house.DataStoreHouseRoomStore
import com.onyxlens.helix.house.HouseViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The House window of [activity]. Null without a house: there is nothing to show then, and nothing to ask. */
fun AppContainer.houseViewModel(activity: ComponentActivity): HouseViewModel? {
    val source = houseSource?.takeIf { houseEnabled } ?: return null
    val factory = HouseViewModel.provideFactory(
        source = source,
        signedIn = authManager.sessionState.map { it.isAuthenticated }.distinctUntilChanged(),
        roomStore = DataStoreHouseRoomStore(activity.applicationContext),
    )
    return ViewModelProvider(activity, factory)[HouseViewModel::class.java]
}
