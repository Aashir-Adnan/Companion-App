package app.companion

import app.companion.ui.HomePages
import app.companion.ui.enabledPages
import org.junit.Assert.*
import org.junit.Test

class PageRegistryTest {
    @Test fun idsAreUniqueAndGarageIsLastAndRequired() {
        assertEquals(HomePages.size, HomePages.map { it.id }.toSet().size)
        assertEquals("garage", HomePages.last().id)
        assertTrue(HomePages.last().required)
    }

    @Test fun disabledPagesLeaveThePagerButRequiredOnesStay() {
        val on = enabledPages(HomePages, setOf("living", "garage", "unknown"))
        assertEquals(HomePages.map { it.id } - "living", on.map { it.id }) // pages added later stay enabled
        assertEquals(listOf("garage"), enabledPages(HomePages, HomePages.map { it.id }.toSet()).map { it.id })
    }
}
