// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.console;

import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.decoder.MBusTelegramDecoder;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;

import static org.connectorio.pdk.mbus.TestFrames.hex;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RecordFormatTest {

    @ParameterizedTest
    @CsvSource({
        "030F014E00, ENERGY_JOULE=199.69 GJ,       ENERGY_JOULE=199.69 GJ",
        "0406B1220000, ENERGY=8881 kWh,            ENERGY=8881 kWh",
        "0314074000, VOLUME=163.91 m\u00b3,       VOLUME=163.91 m3",
        "02595A17,   FLOW_TEMPERATURE=59.78 \u00b0C, FLOW_TEMPERATURE=59.78 C",
        "426C7E2B,   DATE_S1=2019-11-30,           DATE_S1=2019-11-30",
    })
    void values(String record, String expected, String ascii) {
        byte[] data = hex("78" + record);
        MBusTelegram telegram = new MBusTelegram();
        assertEquals(MBusResult.OK, new MBusTelegramDecoder(new MBusKeyStore()).decode(data, 0, data.length, new MBusAddress(), 0, telegram));
        assertEquals(expected, new RecordFormat(StandardCharsets.UTF_8, false).format(telegram.getRecords().get(0)));
        assertEquals(ascii, new RecordFormat(StandardCharsets.US_ASCII, false).format(telegram.getRecords().get(0)));
    }

}
