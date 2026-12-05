package com.wds.storage.rendezvous

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RendezvousConfigTest {
    private val fp = "ab".repeat(32)

    @Test fun parsesValid() {
        val c = RendezvousConfig.parse("wdsr://rdv.example.com:7443?fp=$fp")!!
        assertEquals("rdv.example.com", c.host)
        assertEquals(7443, c.port)
        assertEquals(fp, c.fingerprint)
        assertEquals(fp, RendezvousConfig.parse("  wdsr://1.2.3.4:1?fp=${fp.uppercase()}  ")!!.fingerprint)
    }

    @Test fun rejectsInvalid() {
        assertNull(RendezvousConfig.parse(""))
        assertNull(RendezvousConfig.parse("https://x.com:7443?fp=$fp"))
        assertNull(RendezvousConfig.parse("wdsr://x.com?fp=$fp")) // thiếu cổng
        assertNull(RendezvousConfig.parse("wdsr://x.com:7443"))   // thiếu dấu vân tay
        assertNull(RendezvousConfig.parse("wdsr://x.com:7443?fp=abc"))
        assertNull(RendezvousConfig.parse("wdsr://x.com:99999?fp=$fp"))
        assertNull(RendezvousConfig.parse("wdsr://:7443?fp=$fp"))
        assertNull(RendezvousConfig.parse("wdsr://x.com:7443?fp=${"zz".repeat(32)}"))
    }
}
