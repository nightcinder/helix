package com.onyxlens.helix.house

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseRoomStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var file: File

    @Before
    fun setUp() {
        file = File(folder.root, "house.preferences_pb")
    }

    /** One run of the app. The file can be open only once at a time. */
    private fun run(block: suspend (HouseRoomStore) -> Unit) = runBlocking {
        val job = Job()
        val preferences = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
        block(DataStoreHouseRoomStore(preferences))
        job.cancelAndJoin()
    }

    @Test
    fun theLastRoom_isThereInTheNextRun() {
        run { store ->
            assertNull(store.read())
            store.write("studio")
            store.write("entry")
            assertEquals("entry", store.read())
        }
        run { store -> assertEquals("entry", store.read()) }
    }

    @Test
    fun aFileThatCannotBeRead_isNoRoom_andNoCrash() {
        // Says that 127 bytes follow, and ends.
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01))
        run { store ->
            assertNull(store.read())
            store.write("entry")
        }
    }
}
