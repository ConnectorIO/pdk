// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.reader;

import org.connectorio.pdk.mbus.transport.SerialMBusTransport;
import org.connectorio.pdk.transport.SerialSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OptionsTest {

    @Test
    void defaults() throws Exception {
        Options options = Options.parse("/dev/ttyUSB0", "5");
        assertEquals("/dev/ttyUSB0", options.port);
        assertNull(options.transmitPort);
        assertEquals(5, options.primaryAddress);
        assertNull(options.secondaryAddress);
        assertEquals(SerialMBusTransport.DEFAULT_SETTINGS, options.getSerialSettings());
        assertEquals(715, options.getTimeout());
        assertTrue(Options.parse("--list").list);
        assertTrue(Options.parse("a", "--scan").scan);
    }

    @Test
    void allOptions() throws Exception {
        Options options = Options.parse("rx", "00345678.KAM", "--tx", "tx", "--baud", "300", "--parity", "none", "--retries", "0", "--raw");
        assertEquals("00345678.KAM.FF.FF", options.secondaryAddress.toString());
        assertEquals("tx", options.transmitPort);
        assertEquals(new SerialSettings(300, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE), options.getSerialSettings());
        assertEquals(2223, options.getTimeout());
        assertEquals(0, options.retries);
        assertTrue(options.raw);
        assertEquals(40, Options.parse("rx", "254", "--timeout", "40").getTimeout());
    }

    @Test
    void invalid() {
        for (String[] invalid : new String[][]{{}, {"a"}, {"--scan"}, {"a", "5", "--scan"}, {"a", "251"}, {"a", "999"}, {"a", "345678"}, {"a", "x"}, {"a", "5", "6"}, {"a", "5", "--baud"},
            {"a", "5", "--baud", "0"}, {"a", "5", "--parity", "x"}, {"a", "5", "--retries", "-1"}, {"a", "5", "--other", "1"}}) {
            assertThrows(IllegalArgumentException.class, () -> Options.parse(invalid), String.join(" ", invalid));
        }
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Options.parse("a", "345678")).getMessage().contains("leading zeros"));
    }

}
