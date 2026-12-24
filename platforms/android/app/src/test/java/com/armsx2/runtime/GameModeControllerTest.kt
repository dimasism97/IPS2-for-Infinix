package com.armsx2.runtime

import com.armsx2.runtime.GameModeController.Choice
import com.armsx2.runtime.GameModeController.Mode
import com.armsx2.runtime.GameModeController.Profile
import org.junit.Assert.assertEquals
import org.junit.Test

class GameModeControllerTest {
    @Test fun phoneModesByNumber() = assertEquals(
        listOf(Mode.UNAVAILABLE, Mode.STANDARD, Mode.PERFORMANCE, Mode.BATTERY, Mode.CUSTOM, Mode.UNAVAILABLE),
        (0..5).map(GameModeController::modeOf),
    )

    @Test fun ownChoiceStandsInForThePhones() {
        assertEquals(Mode.BATTERY, GameModeController.effective(Choice.FOLLOW, Mode.BATTERY))
        assertEquals(Mode.PERFORMANCE, GameModeController.effective(Choice.PERFORMANCE, Mode.BATTERY))
        assertEquals(Mode.STANDARD, GameModeController.effective(Choice.OFF, Mode.PERFORMANCE))
        assertEquals(Choice.FOLLOW, Choice.fromKey("nonsense"))
    }

    @Test fun profiles() {
        assertEquals(Profile(true, false), GameModeController.profile(Mode.PERFORMANCE, false, true))
        assertEquals(Profile(false, true, 1f), GameModeController.profile(Mode.BATTERY, true, false))
        assertEquals(Profile(true, true), GameModeController.profile(Mode.STANDARD, true, true))
        assertEquals(1f, GameModeController.capped(2f, 1f))
        assertEquals(0.75f, GameModeController.capped(0.75f, 1f))
        assertEquals(3f, GameModeController.capped(3f, null))
    }
}
