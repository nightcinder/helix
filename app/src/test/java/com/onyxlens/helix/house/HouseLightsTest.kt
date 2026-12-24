package com.onyxlens.helix.house

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HouseLightsTest {

    @Test
    fun aClick_setsStepsOfFive() {
        assertEquals(0, levelStep(2f))
        assertEquals(5, levelStep(3f))
        assertEquals(100, levelStep(99.9f))
        assertEquals(100, levelStep(140f))
        assertEquals(0, levelStep(-3f))
    }

    @Test
    fun theBalance_staysTheSame() {
        val levels = mapOf("a" to 80, "b" to 40, "c" to 0)
        assertEquals(mapOf("a" to 40, "b" to 20, "c" to 0), balancedLevels(levels, 40))
        assertEquals(mapOf("a" to 100, "b" to 50, "c" to 0), balancedLevels(levels, 100))
        assertEquals(mapOf("a" to 0, "b" to 0, "c" to 0), balancedLevels(levels, 0))
    }

    @Test
    fun aDimLamp_doesNotGoOutBeforeTheOthers() {
        assertEquals(mapOf("a" to 10, "b" to 5), balancedLevels(mapOf("a" to 100, "b" to 10), 10))
    }

    @Test
    fun fromDark_allLampsGoToTheSameLevel() {
        assertEquals(mapOf("a" to 30, "b" to 30), balancedLevels(mapOf("a" to 0, "b" to 0), 30))
    }

    @Test
    fun oneBarForAll_needsTwoLampsThatCanDim() {
        val state = HouseUiState()
        val switch = HouseTile.Level("s", "Switch", 100, dimmable = false)
        val silent = HouseTile.Level("q", "Quiet", 0, answers = false)
        val curtain = lamp("curtain", 100, LevelKind.CURTAIN)
        assertNull(state.allLights(HouseRoom("r", "R", listOf(lamp("a", 20), switch, silent, curtain))))
        val two = HouseRoom("r", "R", listOf(lamp("a", 20), lamp("b", 50), curtain))
        assertEquals(AllLights(percent = 50, tick = null), state.allLights(two))
    }

    @Test
    fun aLampThatStopsAnswering_endsWhatWasPendingOnIt() {
        val lamp = lamp("a", 20)
        fun rooms(tile: HouseTile) = listOf(HouseRoom("r", "R", listOf(tile)))
        val waiting = HouseUiState().withReport(rooms(lamp)).withCommand("a", HouseValue.Level(60), attempt = 1)
        val gone = waiting.withReport(rooms(lamp.copy(answers = false)))
        assertEquals(emptyMap<String, PendingChange>(), gone.pending)
        assertNull(gone.shown("a"))
        assertEquals(gone, gone.withoutAnswer("a", attempt = 1))
    }
}
