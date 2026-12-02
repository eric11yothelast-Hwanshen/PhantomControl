package pc.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MdnsAndNetworkTest {

    private class FakeMdnsBackend : MdnsBackend {
        data class Registered(
            val serviceType: String,
            val serviceName: String,
            val port: Int,
            val txtRecords: Map<String, String>,
        )

        val registered = mutableListOf<Registered>()
        var unregisterCount = 0
        var closeCount = 0

        override fun registerService(
            serviceType: String,
            serviceName: String,
            port: Int,
            txtRecords: Map<String, String>,
        ) {
            registered += Registered(serviceType, serviceName, port, txtRecords)
        }

        override fun unregisterAll() {
            unregisterCount += 1
        }

        override fun close() {
            closeCount += 1
        }
    }

    @Test
    fun mdnsAdvertiserRegistersAndUnregistersWithoutToken() {
        val backend = FakeMdnsBackend()
        val advertiser = MdnsAdvertiser(backendFactory = { backend })

        val started = advertiser.start(port = 48071, serverName = "MyDesktop")
        assertTrue(started)
        assertTrue(advertiser.isAdvertising)
        assertEquals(1, backend.registered.size)

        val reg = backend.registered.single()
        assertEquals("_phantomcontrol._tcp.local.", reg.serviceType)
        assertEquals("PhantomControl@MyDesktop", reg.serviceName)
        assertEquals(48071, reg.port)
        assertEquals(mapOf("v" to "1", "name" to "MyDesktop"), reg.txtRecords)
        assertTrue(reg.txtRecords.keys.none { it.contains("token", ignoreCase = true) })

        advertiser.stop()
        assertFalse(advertiser.isAdvertising)
        assertEquals(1, backend.unregisterCount)
        assertEquals(1, backend.closeCount)
    }

    @Test
    fun firewallCommandsContainExpectedRuleAndPort() {
        val addDefault = WindowsFirewallHelper.buildAddRuleCommand()
        assertEquals(
            """netsh advfirewall firewall add rule name="PhantomControl WS" dir=in action=allow protocol=TCP localport=48071""",
            addDefault,
        )

        val addCustom = WindowsFirewallHelper.buildAddRuleCommand(port = 51234)
        assertTrue(addCustom.contains("localport=51234"))
        assertTrue(addCustom.contains("""name="PhantomControl WS""""))

        val deleteCmd = WindowsFirewallHelper.buildDeleteRuleCommand()
        assertEquals(
            """netsh advfirewall firewall delete rule name="PhantomControl WS"""",
            deleteCmd,
        )

        assertFailsWith<IllegalArgumentException> {
            WindowsFirewallHelper.buildAddRuleCommand(port = 0)
        }
    }

    @Test
    fun pairingQrPayloadSerializesExpectedJsonFields() {
        val dummyHex = "a".repeat(64)
        val raw = PairingQrPayload(
            name = "Workstation-01",
            ip = "192.168.1.25",
            port = 48071,
            token = dummyHex,
        ).toJson()

        val obj = Json.parseToJsonElement(raw).jsonObject
        assertEquals(1, obj["v"]?.jsonPrimitive?.int)
        assertEquals("Workstation-01", obj["name"]?.jsonPrimitive?.content)
        assertEquals("192.168.1.25", obj["ip"]?.jsonPrimitive?.content)
        assertEquals(48071, obj["port"]?.jsonPrimitive?.int)
        assertEquals(dummyHex, obj["token"]?.jsonPrimitive?.content)
    }

    @Test
    fun lanAddressPriorityPrefersPrivateSubnets() {
        assertEquals(0, LocalNetworkInfo.addressPriority("192.168.0.10"))
        assertEquals(1, LocalNetworkInfo.addressPriority("10.0.0.5"))
        assertEquals(2, LocalNetworkInfo.addressPriority("172.20.10.2"))
        assertEquals(3, LocalNetworkInfo.addressPriority("100.64.0.1"))
    }
}
