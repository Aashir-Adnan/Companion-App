package app.companion

import app.companion.launch.ItemState
import app.companion.ui.launchIcon
import app.companion.ui.launchStatus
import org.junit.Assert.*
import org.junit.Test

class LaunchPanelTest {
    @Test fun unknownIconKeysFallBackToApp() {
        assertEquals(launchIcon("app"), launchIcon("../../etc/passwd"))
        assertNotEquals(launchIcon("app"), launchIcon("spotify"))
    }
    @Test fun statusLines() {
        assertEquals("Starting…", launchStatus(ItemState.Launching, null))
        assertEquals("nope", launchStatus(ItemState.Failed, "nope"))
        assertEquals("Couldn't start", launchStatus(ItemState.Failed, null))
        assertEquals("", launchStatus(null, null))
    }
}
