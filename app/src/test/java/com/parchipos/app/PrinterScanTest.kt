package com.parchipos.app

import com.parchipos.app.printing.PrinterScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Find my printer" tries every other address of the phone's own /24. */
class PrinterScanTest {
    @Test fun triesEveryOtherAddressOfTheSubnet() {
        val c = PrinterScan.candidates("192.168.1.37")
        assertEquals(253, c.size)
        assertFalse("192.168.1.37" in c)
        assertTrue("192.168.1.200" in c)
        assertEquals("192.168.1.1", c.first())
        assertEquals("192.168.1.254", c.last())
    }

    @Test fun nothingToTryWithoutAnAddress() {
        assertTrue(PrinterScan.candidates("").isEmpty())
        assertTrue(PrinterScan.candidates("fe80::1").isEmpty())
    }
}
