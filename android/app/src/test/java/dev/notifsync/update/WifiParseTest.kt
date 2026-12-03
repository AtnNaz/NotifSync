package dev.notifsync.update

import dev.notifsync.wifi.WifiShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WifiParseTest {
    private val xml = """
        <WifiConfigStoreData>
        <NetworkList>
        <Network>
        <WifiConfiguration>
        <string name="ConfigKey">&quot;Ev &amp; Ofis&quot;WPA_PSK</string>
        <string name="SSID">&quot;Ev &amp; Ofis&quot;</string>
        <string name="PreSharedKey">&quot;gizli&quot;sifre&lt;1&gt;&quot;</string>
        </WifiConfiguration>
        </Network>
        <Network>
        <WifiConfiguration>
        <string name="SSID">&quot;Kafe&quot;</string>
        <null name="PreSharedKey" />
        </WifiConfiguration>
        </Network>
        </NetworkList>
        </WifiConfigStoreData>
    """.trimIndent()

    @Test
    fun findsPasswordForSsid() {
        assertEquals("gizli\"sifre<1>", WifiShare.passwordFor(xml, "Ev & Ofis"))
    }

    @Test
    fun openNetworkHasNoPassword() {
        assertNull(WifiShare.passwordFor(xml, "Kafe"))
        assertNull(WifiShare.passwordFor(xml, "Yok"))
    }
}
