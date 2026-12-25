package app.companion

import app.companion.proto.B64
import app.companion.transport.BluetoothTransport
import app.companion.transport.BtErrors
import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException

class BtErrorsTest {
    @Test fun macNormalised() {
        assertEquals("AA:BB:CC:DD:EE:0F", BtErrors.normalizeMac("aa:bb:cc:dd:ee:0f"))
        assertEquals("AA:BB:CC:DD:EE:0F", BtErrors.normalizeMac("AA-BB-CC-DD-EE-0F"))
        assertEquals("AA:BB:CC:DD:EE:0F", BtErrors.normalizeMac(" {aabbccddee0f} "))
        assertNull(BtErrors.normalizeMac("AA:BB:CC:DD:EE")); assertNull(BtErrors.normalizeMac("GG:BB:CC:DD:EE:FF"))
    }

    @Test fun qrMacParsedAndNormalised() {
        val s = B64.enc(ByteArray(32))
        assertEquals("AA:BB:CC:DD:EE:FF", Pairing.parse("""{"v":1,"name":"PC","bt":"aa-bb-cc-dd-ee-ff","secret":"$s"}""")!!.bt)
        assertNull(Pairing.parse("""{"v":1,"name":"PC","bt":"zz","secret":"$s"}"""))
    }

    @Test fun uuidIsTheProtocolOne() = assertEquals("8f1d2a40-5c3b-4e7a-9a10-0c0a11ab0001", BluetoothTransport.SERVICE_UUID.toString())

    @Test fun errorMapping() {
        assertEquals("connect timed out", BtErrors.describe(IOException("connect timed out")))
        assertEquals("connect timed out", BtErrors.describe(SocketTimeoutException()))
        assertEquals("service not found (SDP)", BtErrors.describe(IOException("Service discovery failed")))
        assertEquals("refused", BtErrors.describe(IOException("Connection refused")))
        assertEquals("no Bluetooth permission", BtErrors.describe(SecurityException("x")))
        assertEquals("connection closed (is the PC app listening?)", BtErrors.describe(IOException("read failed, socket might closed or timeout, read ret: -1")))
        assertTrue(BtErrors.describe(EOFException()).startsWith("closed by PC"))
        assertEquals("Bluetooth off", BtErrors.describe(IOException("Bluetooth off")))
    }
}
