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

    @Test
    fun picksNotesForLanguage() {
        val body = "İlk sürüm / First release\n\n**Türkçe**\n- Bir\n- İki\n\n**English**\n- One\n- Two"
        assertEquals("- Bir\n- İki", Updater.localizedNotes(body, "tr"))
        assertEquals("- One\n- Two", Updater.localizedNotes(body, "en"))
        assertEquals("Sadece **kalın** not".replace("**", ""), Updater.localizedNotes("Sadece **kalın** not", "en"))
    }
}
