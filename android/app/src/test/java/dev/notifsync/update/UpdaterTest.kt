package dev.notifsync.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun comparesNumerically() {
        assertTrue(Updater.compareVersions("1.10.0", "1.9.2") > 0)
        assertTrue(Updater.compareVersions("1.0.1", "1.0.0") > 0)
        assertTrue(Updater.compareVersions("1.0.0", "1.0.1") < 0)
        assertEquals(0, Updater.compareVersions("1.0", "1.0.0"))
        assertEquals(0, Updater.compareVersions("1.0.0-debug", "1.0.0"))
        assertTrue(Updater.compareVersions("2.0.0", "1.99.99") > 0)
    }
}
