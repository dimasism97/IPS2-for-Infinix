package com.armsx2.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

class BrandTest {
    @Test fun onlyTextsAboutThisAppAreRenamed() {
        assertEquals("Exit IPS2?", Brand.rename("games.exit.title", "Exit ARMSX2?", "IPS2"))
        assertEquals("ARMSX2 builds its own driver", Brand.rename("setup.step.driver.description", "ARMSX2 builds its own driver", "IPS2"))
        assertEquals("Exit ARMSX2?", Brand.rename("games.exit.title", "Exit ARMSX2?", "ARMSX2"))
        assertEquals(
            "IPS2 is a modified version of ARMSX2. ARMSX2 is built on PCSX2.",
            Brand.rename("about.pcsx2.description", "ARMSX2 is built on PCSX2.", "IPS2"),
        )
    }
}
