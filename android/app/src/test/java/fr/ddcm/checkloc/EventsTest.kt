package fr.ddcm.checkloc

import org.junit.Assert.*
import org.junit.Test

class EventsTest {
    private val events = Events(setOf("auto", "auto2"))
    @Test fun ignoresOtherDevices() = assertFalse(events.disconnected("casque", 1))
    @Test fun monitorsExistingConnections() = assertTrue(events.disconnected("auto", 1))
    @Test fun independentDevices() {
        assertTrue(events.disconnected("auto", 1))
        assertTrue(events.disconnected("auto2", 2))
    }
    @Test fun suppressesDuplicatesUntilReconnection() {
        assertTrue(events.disconnected("auto", 1))
        assertFalse(events.disconnected("auto", 100))
        events.connected("auto")
        assertTrue(events.disconnected("auto", 200))
    }
}
