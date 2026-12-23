// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReusableList;
import org.connectorio.pdk.mbus.protocol.MBusFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;

import static org.connectorio.pdk.mbus.TestFrames.hex;
import static org.junit.jupiter.api.Assertions.*;

class MBusRecordDecoderTest {

    private static ReusableList<MBusRecord> decode(String data) throws ParseException {
        ReusableList<MBusRecord> records = new ReusableList<>(MBusRecord::new);
        new MBusRecordDecoder().decode(new ByteSlice(hex(data)), records, new CompactFrameFormats());
        return records;
    }

    private static MBusRecord single(String data) throws ParseException {
        ReusableList<MBusRecord> records = decode(data);
        assertEquals(1, records.size());
        return records.get(0);
    }

    @ParameterizedTest
    @CsvSource({
        // record, name, unit, value
        "0413 39300000,           VOLUME,                      m³,   12.345",
        "4413 39300000,           VOLUME_S1,                   m³,   12.345",
        "0406 01000000,           ENERGY,                      Wh,   1000",
        "0403 01000000,           ENERGY,                      Wh,   1",
        "0C0E 78563412,           ENERGY_JOULE,                J,    12345678000000",
        "02FB00 0100,             ENERGY,                      Wh,   100000",
        "02FB08 0100,             ENERGY_JOULE,                J,    100000000",
        "022B 0A00,               POWER,                       W,    10",
        "123B 0A00,               VOLUME_FLOW_MAXIMUM,         m³/h, 0.01",
        "0241 0100,               VOLUME_FLOW,                 m³/h, 0.00006",
        "0259 F6FF,               FLOW_TEMPERATURE,            °C,   -0.1",
        "0A5A 5602,               FLOW_TEMPERATURE,            °C,   25.6",
        "0A5A 05F1,               FLOW_TEMPERATURE,            °C,   -10.5",
        "0522 0000C03F,           ON_TIME,                     s,    5400",
        "0223 0200,               ON_TIME,                     s,    172800",
        "02FD48 F708,             VOLTAGE,                     V,    229.5",
        "02FD59 0500,             CURRENT,                     A,    0.005",
        "01FD74 02,               REMAINING_BATTERY_LIFE,      s,    172800",
        "02FD17 FFFF,             ERROR_FLAGS,                 '',   65535",
        "841001 01000000,         ENERGY_T1,                   Wh,   0.01",
        "8440 01 01000000,        ENERGY_U1,                   Wh,   0.01",
        "848001 01 01000000,      ENERGY_S32,                  Wh,   0.01",
        "0D 13 C2 3412,           VOLUME,                      m³,   1.234",
        "0D 13 D2 3412,           VOLUME,                      m³,   -1.234",
        "0D 13 E2 FFFF,           VOLUME,                      m³,   -0.001",
    })
    void numbers(String data, String name, String unit, String value) throws Exception {
        MBusRecord record = single(data);
        assertEquals(name, record.getName());
        assertEquals(unit, record.getUnit());
        assertEquals(Double.parseDouble(value), record.doubleValue());
        assertEquals(0, new BigDecimal(value).compareTo(record.toBigDecimal()));
    }

    @Test
    void corrections() throws Exception {
        assertEquals(1.2345, single("0493 75 39300000").doubleValue());
        assertEquals(12345, single("0493 7D 39300000").doubleValue());
        // Offset 10^0 in units of the VIF
        assertEquals(12.346, single("0493 7B 39300000").doubleValue());
    }

    @Test
    void typeDoesNotDependOnValue() throws Exception {
        assertEquals(single("0406 00000000").isIntegral(), single("0406 01000000").isIntegral());
        assertEquals(single("0413 00000000").isIntegral(), single("0413 01000000").isIntegral());
    }

    @Test
    void time() throws Exception {
        assertEquals(LocalDate.of(2008, 5, 31), single("026C 1F15").toLocalDate());
        assertEquals(LocalDateTime.of(2008, 5, 31, 23, 50), single("046D 32371F15").toLocalDateTime());
        assertEquals(LocalDateTime.of(2008, 5, 31, 23, 50, 12), single("066D 0C32171F1500").toLocalDateTime());
        assertEquals(LocalTime.of(23, 50, 12), single("036D 0C3217").toLocalTime());
        // Marked as invalid by the meter, not set at all
        assertEquals(MBusValueType.NONE, single("046D B2371F15").getType());
        assertEquals(MBusValueType.NONE, single("026C 0000").getType());
        assertEquals(MBusValueType.NONE, single("026C FFFF").getType());
    }

    @Test
    void dateOfMaximumIsNotTheMaximum() throws Exception {
        // VIFE 0x6E, date and time of the begin of the last ...
        MBusRecord record = single("04BB6E 32371F15");
        assertEquals("VOLUME_FLOW_Q6E", record.getName());
        assertEquals("", record.getUnit());
        assertEquals(LocalDateTime.of(2008, 5, 31, 23, 50), record.toLocalDateTime());
    }

    @Test
    void text() throws Exception {
        MBusRecord version = single("0DFD0F 05 302E302E34");
        assertEquals(MBusQuantity.SOFTWARE_VERSION, version.getQuantity());
        assertEquals("4.0.0", version.getText());

        MBusRecord humidity = single("02FC 03 485225 74 D411");
        assertEquals(MBusQuantity.PLAIN_TEXT, humidity.getQuantity());
        assertEquals("%RH", humidity.getUnit());
        assertEquals(45.64, humidity.doubleValue());

        // The same with the text behind the extension
        humidity = single("02FC 74 03 485225 D411");
        assertEquals("%RH", humidity.getUnit());
        assertEquals(45.64, humidity.doubleValue());
    }

    @Test
    void valuesReportedAsNotAvailable() throws Exception {
        MBusRecord record = single("0493 15 00000000");
        assertTrue(record.isFaulty());
        assertEquals(MBusValueType.NONE, record.getType());
        // Not a BCD number
        assertEquals(MBusValueType.NONE, single("0C13 EEEEEEEE").getType());
        // NaN
        assertEquals(MBusValueType.NONE, single("0513 0000C07F").getType());
    }

    @Test
    void fillerAndManufacturerSpecificData() throws Exception {
        ReusableList<MBusRecord> records = decode("2F2F 0413 01000000 2F 0F 010203");
        assertEquals(2, records.size());
        assertEquals(MBusQuantity.VOLUME, records.get(0).getQuantity());
        assertEquals(MBusQuantity.MANUFACTURER_SPECIFIC, records.get(1).getQuantity());
        assertEquals(MBusValueType.BYTES, records.get(1).getType());
        assertArrayEquals(new byte[]{1, 2, 3}, records.get(1).getData().toByteArray());
        assertEquals(MBusFunction.INSTANTANEOUS, records.get(1).getFunction());
    }

    @Test
    void endlessExtensionsAreRejected() {
        assertThrows(ParseException.class, () -> decode("84" + "80".repeat(12) + "00" + "13" + "00000000"));
    }

    @Test
    void exactValues() throws Exception {
        MBusRecord record = single("0413 39300000");
        assertEquals(12345, record.getMantissa());
        assertEquals(-3, record.getExponent());
        assertEquals(12, record.longValue());
        assertEquals("VOLUME=12.345 m³", record.toString());
        // A counter of 64 bits which does not fit after its conversion
        MBusRecord huge = single("0702 FFFFFFFFFFFFFF7F");
        assertEquals(new BigDecimal("922337203685477580.7"), huge.toBigDecimal());
        MBusRecord days = single("0723 FFFFFFFFFFFFFF7F");
        assertEquals(MBusValueType.FLOAT, days.getType());
        assertEquals(Long.MAX_VALUE * 86400.0, days.doubleValue());
    }

    @Test
    void unsignedFlagsOf64Bits() throws Exception {
        MBusRecord flags = single("07FD17 FFFFFFFFFFFFFFFF");
        assertTrue(flags.isUnsignedMantissa());
        assertEquals("18446744073709551615", flags.toBigDecimal().toPlainString());
        assertEquals(18446744073709551615.0, flags.doubleValue());
    }

    @Test
    void floatHasNoMeaninglessDigits() throws Exception {
        // 0.1 as float, unit 10^-3 m³ and m³
        assertEquals("VOLUME=0.0001 m³", single("0513 CDCCCC3D").toString());
        assertEquals("VOLUME=0.1 m³", single("0516 CDCCCC3D").toString());
    }

    @Test
    void valuesHaveToBeOfTheRequestedType() throws Exception {
        assertThrows(IllegalStateException.class, () -> single("0C13 EEEEEEEE").doubleValue());
        assertThrows(IllegalStateException.class, () -> single("0413 39300000").toLocalDate());
    }

    @Test
    void copyIsIndependent() throws Exception {
        byte[] data = hex("0DFD0F 05 302E302E34");
        ReusableList<MBusRecord> records = new ReusableList<>(MBusRecord::new);
        MBusRecordDecoder decoder = new MBusRecordDecoder();
        decoder.decode(new ByteSlice(data), records, new CompactFrameFormats());
        MBusRecord copy = records.get(0).copy();
        Arrays.fill(data, (byte) 0);
        records.clear();
        decoder.decode(new ByteSlice(hex("0413 39300000")), records, new CompactFrameFormats());
        assertEquals("SOFTWARE_VERSION=4.0.0", copy.toString());
        assertEquals("0DFD0F", copy.getHeader().toHexString());
    }

}
