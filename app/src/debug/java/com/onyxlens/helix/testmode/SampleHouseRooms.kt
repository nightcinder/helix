package com.onyxlens.helix.testmode

import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.SceneOption

/** Invented rooms with plain names. */
internal fun sampleRooms(): List<HouseRoom> =
    listOf(wholeHouse(), studio(), workshop(), readingRoom(), pantry(), testCorner())

private fun wholeHouse() = HouseRoom(
    id = "whole-house",
    name = "Whole house",
    wholeHouse = true,
    tiles = listOf(
        HouseTile.Door(
            id = "side-gate",
            name = "Side gate",
            kind = DoorKind.DOOR,
            shut = false,
            note = "for 2 hours",
            warning = true,
        ),
        HouseTile.Door("back-door", "Back door", DoorKind.LOCK, shut = true),
        HouseTile.Page("cameras", "Cameras", cameras = listOf("Camera 1", "Camera 2", "Camera 3")),
        HouseTile.Page("energy", "Energy"),
        HouseTile.Page("music", "Music", note = "Nothing is playing"),
        HouseTile.Status("windows", "All windows are closed"),
    ),
)

private fun studio() = HouseRoom(
    id = "studio",
    name = "Studio",
    control = RoomControl.Held(by = "the wall switch", until = "11:00 PM"),
    tiles = listOf(
        HouseTile.Level("studio-ceiling", "Ceiling", percent = 80),
        HouseTile.Level("studio-wall", "Wall", percent = 40),
        HouseTile.Level("studio-corner", "Corner", percent = 0, kind = LevelKind.NEUTRAL_LAMP),
        HouseTile.Level("studio-curtain", "Curtain", percent = 100, kind = LevelKind.CURTAIN),
        HouseTile.Stepper("studio-heating", "Heating", number = 21, range = 15..26, unit = "°", note = "Now 20°"),
        HouseTile.Scene(
            id = "studio-scene",
            name = "Scenes",
            options = listOf(
                SceneOption("bright", "Bright"),
                SceneOption("calm", "Calm"),
                SceneOption("film", "Film"),
                SceneOption("night", "Night"),
            ),
        ),
    ),
)

private fun workshop() = HouseRoom(
    id = "workshop",
    name = "Workshop",
    note = "Someone is here",
    control = RoomControl.Automatic,
    tiles = listOf(
        HouseTile.Level("workshop-ceiling", "Ceiling", percent = 100, kind = LevelKind.NEUTRAL_LAMP),
        HouseTile.Level("workshop-shelf", "Shelf", percent = 40),
        HouseTile.Level("workshop-fan-light", "Fan light", percent = 0, dimmable = false),
    ),
)

private fun readingRoom() = HouseRoom(
    id = "reading-room",
    name = "Reading room",
    control = RoomControl.Automatic,
    tiles = listOf(
        HouseTile.Level("reading-lamp", "Reading lamp", percent = 45),
        HouseTile.Level("reading-blind", "Blind", percent = 0, kind = LevelKind.CURTAIN),
    ),
)

/** Nothing to switch, only things to read. */
private fun pantry() = HouseRoom(
    id = "pantry",
    name = "Pantry",
    tiles = listOf(
        HouseTile.Status("pantry-cold", "The fridge is at 4°"),
        HouseTile.Status("pantry-freezer", "Freezer door is open", warning = true),
    ),
)

private fun testCorner() = HouseRoom(
    id = "test-corner",
    name = "Test corner",
    tiles = listOf(
        HouseTile.Level("quick-lamp", "Quick lamp", percent = 60),
        HouseTile.Level(SampleHouse.LATE_LAMP, "Late lamp", percent = 30),
        HouseTile.Level(SampleHouse.SILENT_LAMP, "Silent lamp", percent = 50),
        HouseTile.Level("lost-lamp", "Lost lamp", percent = 0, answers = false),
        HouseTile.Scene(
            id = SampleHouse.CONNECTION,
            name = "Connection to the house",
            options = listOf(SceneOption("normal", "Normal"), SceneOption(SampleHouse.LOST, "Lost")),
            activeId = "normal",
        ),
    ),
)
