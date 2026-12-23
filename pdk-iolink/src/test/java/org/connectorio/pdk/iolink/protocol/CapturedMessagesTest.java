// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.protocol;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.connectorio.pdk.iolink.SimulatedDevice.hex;
import static org.connectorio.pdk.iolink.SimulatedDevice.toHex;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Messages of real devices and of a working master, published with the uCANDevices IO-Link converter (MIT licence):
 * https://github.com/ucandevices/IO-LINK-Converter, IoLink_Data.txt and L6360_ReadStart/HAL_TIM_PeriodElapsedCallback
 * of the firmware. The answers were recorded from an ifm O8H222.
 */
class CapturedMessagesTest {

    private static String roundTrip(IOLinkMasterMessage message, String data, int processData, int onRequestData) throws ParseException {
        message.parse(new ReadBuffer(hex(data)), processData, onRequestData);
        WriteBuffer output = new WriteBuffer(64);
        message.copy().serialize(output);
        return toHex(output.array(), output.bytePosition());
    }

    private static String roundTrip(IOLinkDeviceMessage message, String data, int onRequestData, int processData) throws ParseException {
        message.parse(new ReadBuffer(hex(data)), onRequestData, processData);
        WriteBuffer output = new WriteBuffer(64);
        message.copy().serialize(output);
        return toHex(output.array(), output.bytePosition());
    }

    @ParameterizedTest
    @ValueSource(strings = {"A200", "A311", "A433", "A522", "A612", "A703", "A803", "A912", "AA22", "AB33", "AC11", "AD00", "AE30"})
    void readsOfDirectParameters(String data) throws ParseException {
        IOLinkMasterMessage message = new IOLinkMasterMessage();
        assertEquals(data, roundTrip(message, data, 0, 1));
        assertTrue(message.getControl().isRead());
        assertEquals(IOLinkChannel.PAGE, message.getControl().getChannel());
        assertEquals(hex(data)[0] & 0x1F, message.getControl().getAddress());
        assertEquals(IOLinkMSequenceType.TYPE_0, message.getSequenceType());
    }

    @ParameterizedTest
    @CsvSource({"203695, MASTER_IDENT", "20369A, DEVICE_PREOPERATE"})
    void commands(String data, IOLinkMasterCommand command) throws ParseException {
        IOLinkMasterMessage message = new IOLinkMasterMessage();
        assertEquals(data, roundTrip(message, data, 0, 1));
        assertFalse(message.getControl().isRead());
        assertEquals(command, IOLinkMasterCommand.of(message.getOnRequestData().getUnsigned(0)));
    }

    @Test
    void idleWhileOperating() throws ParseException {
        IOLinkMasterMessage message = new IOLinkMasterMessage();
        assertEquals("F194", roundTrip(message, "F194", 0, 1));
        assertEquals(IOLinkChannel.ISDU, message.getControl().getChannel());
        assertEquals(IOLinkMSequenceType.TYPE_2, message.getSequenceType());
        assertEquals(IOLinkFlowControl.IDLE_1.getValue(), message.getControl().getAddress());
    }

    @Test
    void answers() throws ParseException {
        IOLinkDeviceMessage message = new IOLinkDeviceMessage();
        assertEquals("75", roundTrip(message, "75", 0, 0));
        assertTrue(message.isProcessDataInvalid());
        assertFalse(message.isEvent());
        // The object was detected in the second one
        assertEquals("00002D", roundTrip(message, "00002D", 1, 1));
        assertFalse(message.isProcessDataInvalid());
        assertEquals(0, message.getProcessData().get(0));
        assertEquals("00013C", roundTrip(message, "00013C", 1, 1));
        assertEquals(1, message.getProcessData().get(0));
        // Busy
        assertEquals("010000000000000064", roundTrip(message, "010000000000000064", 8, 0));
    }

    @Test
    void vendorName() throws ParseException {
        String[] segments = {"D11669666D20656C6D", "656374726F6E696367", "20676D6268A700007F"};
        WriteBuffer collected = new WriteBuffer(24);
        IOLinkDeviceMessage message = new IOLinkDeviceMessage();
        for (String segment : segments) {
            assertEquals(segment, roundTrip(message, segment, 8, 0));
            for (int i = 0; i < 8; i++) {
                collected.writeUnsigned(8, message.getOnRequestData().getUnsigned(i));
            }
        }
        IOLinkIsdu isdu = new IOLinkIsdu();
        isdu.parse(new ReadBuffer().wrap(collected.array(), 0, 22));
        assertEquals(22, isdu.getBody().getExtendedLength());
        assertEquals("ifm electronic gmbh", isdu.getBody().getReadSuccess().getData().toString(StandardCharsets.US_ASCII));
    }

    @ParameterizedTest
    @CsvSource({"931083, 16", "931281, 18", "931380, 19", "931586, 21"})
    void requestsOfParameters(String data, int index) throws ParseException {
        IOLinkIsdu isdu = new IOLinkIsdu();
        isdu.parse(new ReadBuffer(hex(data)));
        assertEquals(index, isdu.getBody().getReadIndex().getIndex());
        WriteBuffer output = new WriteBuffer(8);
        isdu.serialize(output);
        assertEquals(data, toHex(output.array(), output.bytePosition()));
    }

    @Test
    void damagedMessages() {
        IOLinkMasterMessage request = new IOLinkMasterMessage();
        IOLinkDeviceMessage response = new IOLinkDeviceMessage();
        for (int bit = 0; bit < 24; bit++) {
            byte[] command = hex("20369A");
            byte[] answer = hex("00013C");
            command[bit / 8] ^= 1 << bit % 8;
            answer[bit / 8] ^= 1 << bit % 8;
            assertThrows(ParseException.class, () -> request.parse(new ReadBuffer(command), 0, 1), "bit " + bit);
            assertThrows(ParseException.class, () -> response.parse(new ReadBuffer(answer), 1, 1), "bit " + bit);
        }
        assertThrows(ParseException.class, () -> response.parse(new ReadBuffer(hex("0001")), 1, 1));
        // Extended length without a need for it, and lengths which are too small
        for (String data : new String[] {"D1", "D100D1", "D103D2", "D0D0", "5051", "5150"}) {
            assertThrows(ParseException.class, () -> new IOLinkIsdu().parse(new ReadBuffer(hex(data))), data);
        }
    }

}
