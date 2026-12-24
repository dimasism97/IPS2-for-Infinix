package com.armsx2

import com.armsx2.BundledDriver.Failure
import com.armsx2.bugreport.CrashMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDriverTest {
    private val pack = "armsx2libmali-v0.7.3-x"

    @Test fun selectedOnceAndNotAgainstThePlayer() {
        assertTrue(BundledDriver.selects(pack, null, "", false, null))
        assertFalse(BundledDriver.selects(pack, pack, "", false, pack))
        assertFalse("left on the system driver", BundledDriver.selects(pack, "older", "", false, pack))
        assertFalse("another driver", BundledDriver.selects(pack, null, "mine", false, null))
        assertTrue("older malisx2", BundledDriver.selects(pack, "older", "older", true, pack))
        assertFalse("newer malisx2", BundledDriver.selects(pack, null, "newer", true, "newer"))
    }

    private fun marker(driver: String = pack, foreground: Boolean = true, boots: Int = 7) =
        CrashMarker.Marker(1, 100, "SLUS-20312", "Game", driver, "MaliSX2", foreground, boots)

    private fun failure(marker: CrashMarker.Marker?, trial: String? = pack, pid: Int = 200, boots: Int = 7, crashed: Boolean = true) =
        BundledDriver.failureOf(trial, marker, pid, boots) { crashed }

    @Test fun crashOrRestartFailsTheTrial() {
        assertEquals(Failure.CRASHED, failure(marker()))
        assertEquals(Failure.RESTARTED, failure(marker(), boots = 8, crashed = false))
    }

    @Test fun otherEndingsDoNot() {
        assertNull("closed", failure(marker(), crashed = false))
        assertNull("trial over", failure(marker(), trial = null))
        assertNull("no game ran", failure(null))
        assertNull("still this process", failure(marker(), pid = 100))
        assertNull("system driver", failure(marker(driver = "")))
        assertNull("in the background", failure(marker(foreground = false), boots = 8))
        assertNull("boot count unknown", failure(marker(boots = -1), boots = 8, crashed = false))
    }
}
