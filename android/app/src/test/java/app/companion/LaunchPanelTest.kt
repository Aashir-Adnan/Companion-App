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
        assertEquals(R.string.launch_starting, launchStatus(ItemState.Launching))
        assertEquals(R.string.launch_failed, launchStatus(ItemState.Failed))
        assertNull(launchStatus(null))
    }
}
