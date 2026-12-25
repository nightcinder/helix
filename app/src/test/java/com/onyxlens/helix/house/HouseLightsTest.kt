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
        val switch = HouseTile.Level("s", "Switch", 100, dimmable = false)
        val silent = HouseTile.Level("q", "Quiet", 0, answers = false)
        val curtain = lamp("curtain", 100, LevelKind.CURTAIN)
        fun bar(vararg tiles: HouseTile): AllLights? {
            val room = HouseRoom("r", "R", tiles.toList())
            return HouseUiState().withReport(listOf(room)).allLights(room)
        }
        assertNull(bar(lamp("a", 20), switch, silent, curtain))
        assertEquals(AllLights(percent = 50, tick = null), bar(lamp("a", 20), lamp("b", 50), curtain))
    }

    @Test
    fun theBar_isNotOff_whileALampThatCannotDimIsOn() {
        val off = listOf(lamp("a", 0), lamp("b", 0))
        fun bar(vararg more: HouseTile): AllLights? {
            val room = HouseRoom("r", "R", off + more)
            return HouseUiState().withReport(listOf(room)).allLights(room)
        }
        assertEquals(AllLights(percent = 0, tick = null, on = false), bar())
        val switch = lamp("s", 100).copy(dimmable = false)
        assertEquals(AllLights(percent = 0, tick = null, on = true), bar(switch))
        // Nobody knows about this one, and its own tile says so.
        assertEquals(AllLights(percent = 0, tick = null, on = false), bar(switch.copy(answers = false)))
    }
}
