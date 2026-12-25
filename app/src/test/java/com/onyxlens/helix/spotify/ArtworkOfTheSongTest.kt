package com.onyxlens.helix.spotify

import android.graphics.Bitmap
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtworkOfTheSongTest {
    private fun picture(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    @Test
    fun oneSong_keepsOnePicture() {
        val art = ArtworkOfTheSong()
        val first = picture()
        assertSame(first, art.of("Song", "Album") { first })
        assertSame(first, art.of("Song", "Album") { picture() })
    }

    @Test
    fun aPictureThatComesLater_isTaken() {
        val art = ArtworkOfTheSong()
        assertNull(art.of("Song", "Album") { null })
        val later = picture()
        assertSame(later, art.of("Song", "Album") { later })
    }

    @Test
    fun anotherSong_doesNotKeepTheOldPicture() {
        val art = ArtworkOfTheSong()
        art.of("Song", "Album") { picture() }
        assertNull(art.of("Next", "Album") { null })
    }
}
