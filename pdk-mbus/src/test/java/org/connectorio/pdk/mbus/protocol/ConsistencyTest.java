// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.protocol;

import org.connectorio.pdk.buffer.Message;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Messages whose fields contradict each other are neither written nor accepted.
 */
class ConsistencyTest {

    private final MBusDataRecord record = new MBusDataRecord();

    private static void assertRejected(String expected, Message message) {
        assertEquals(expected, assertThrows(IllegalStateException.class, message::toByteArray).getMessage());
    }

    private MBusDataRecordFixed fixed(MBusDataCoding coding, int size) {
        record.setFunctionField(MBusFunction.INSTANTANEOUS);
        record.setCoding(coding);
        MBusDataRecordFixed result = record.selectFixed();
        result.getVib().setCode(0x13);
        result.getVib().selectStandard();
        result.getData().set(new byte[size], 0, size);
        return result;
    }

    @Test
    void extensionsHaveToFollow() {
        MBusDataRecordFixed fixed = fixed(MBusDataCoding.INT32, 4);
        assertEquals(6, record.toByteArray().length);
        record.setExtension(true);
        assertRejected("MBusDataRecordFixed.dife: has to be present if, and only if, extension", record);
        fixed.createDife().setExtension(true);
        assertRejected("MBusDataInformationExtension.next: has to be present if, and only if, extension", record);
        fixed.getDife().createNext();
        fixed.getVib().getStandard().createVife();
        assertRejected("MBusValueInformationStandard.vife: has to be present if, and only if, extension", record);
        fixed.getVib().setExtension(true);
        assertEquals(9, record.toByteArray().length);
        record.setExtension(false);
        assertRejected("MBusDataRecordFixed.dife: has to be present if, and only if, extension", record);
    }

    @Test
    void sizeOfTheValueHasToMatch() {
        MBusDataRecordFixed fixed = fixed(MBusDataCoding.INT32, 3);
        assertRejected("MBusDataRecordFixed.data: has the wrong size, expected coding.numBytes", record);
        fixed.getData().set(new byte[4], 0, 4);
        record.setCoding(MBusDataCoding.VARIABLE_LENGTH);
        assertRejected("MBusDataRecord: FIXED does not match coding", record);

        MBusDataRecordVariable variable = record.selectVariable();
        variable.getVib().selectStandard();
        variable.getData().set(new byte[16], 0, 16);
        variable.getLvar().setValue(0xF1);
        assertRejected("MBusDataRecordVariable.data: has the wrong size, expected lvar.numBytes", record);
        variable.getLvar().setValue(0xF0);
        assertEquals(19, record.toByteArray().length);
        for (int reserved : new int[]{0xCA, 0xCF, 0xDA, 0xDF, 0xF7, 0xFF}) {
            variable.getLvar().setValue(reserved);
            assertTrue(assertThrows(IllegalStateException.class, record::toByteArray).getMessage().startsWith("MBusVariableLength: reserved length"));
        }
    }

    @Test
    void onlyManufacturerSpecificRecordsHaveData() {
        record.setFunctionField(MBusFunction.MINIMUM);
        record.setCoding(MBusDataCoding.SPECIAL_FUNCTION);
        record.selectSpecial().getData().set(new byte[2], 0, 2);
        assertTrue(assertThrows(IllegalStateException.class, record::toByteArray).getMessage().startsWith("MBusDataRecordSpecial.data: has the wrong size"));
        record.setFunctionField(MBusFunction.MAXIMUM);
        assertArrayEquals(new byte[]{0x1F, 0, 0}, record.toByteArray());
    }

    @Test
    void textNeedsAPlainTextUnit() {
        MBusValueInformation vib = new MBusValueInformation();
        vib.setCode(0x7C);
        assertRejected("MBusValueInformation: no case is selected", vib);
        vib.selectStandard();
        assertRejected("MBusValueInformation: STANDARD does not match code", vib);
        MBusValueInformationPlainText unit = vib.selectPlainText();
        assertRejected("MBusValueInformationPlainText.trailingText: has to be present if, and only if, leadingText == null", vib);
        unit.createLeadingText();
        assertEquals(2, vib.toByteArray().length);
        unit.createTrailingText();
        assertRejected("MBusValueInformationPlainText.trailingText: has to be present if, and only if, leadingText == null", vib);
        vib.setCode(0x13);
        assertRejected("MBusValueInformation: PLAIN_TEXT does not match code", vib);
    }

    @Test
    void headerHasToMatchControlInformation() {
        MBusUserData userData = new MBusUserData();
        userData.selectNoHeader();
        for (int value : new int[]{0x78, 0xA0, 0xFF}) {
            userData.setControlInformation(value);
            assertEquals(1, userData.toByteArray().length);
        }
        userData.setControlInformation(0x7A);
        assertRejected("MBusUserData: NO_HEADER does not match headerType", userData);
        userData.selectShortHeader();
        assertEquals(5, userData.toByteArray().length);
        userData.setControlInformation(0x72);
        assertRejected("MBusUserData: SHORT_HEADER does not match headerType", userData);
    }

    @Test
    void frameIsLimitedByItsLengthField() {
        WMBusFrame frame = new WMBusFrame();
        frame.getUserData().setControlInformation(0x78);
        frame.getUserData().selectNoHeader().getData().set(new byte[245], 0, 245);
        assertEquals(256, frame.toByteArray().length);
        frame.getUserData().getNoHeader().getData().set(new byte[246], 0, 246);
        assertRejected("WMBusFrame.frameLength: does not fit into 8 bits", frame);
    }

    @Test
    void blocksHaveToMatchTheLength() {
        WMBusFrameFormatA a = new WMBusFrameFormatA();
        a.getHeader().setFrameLength(30);
        a.getHeader().getData().set(new byte[9], 0, 9);
        a.getBlocks().add().getData().set(new byte[16], 0, 16);
        assertRejected("WMBusFrameFormatA.blocks: has the wrong size, expected numBlocks", a);
        a.getBlocks().add().getData().set(new byte[4], 0, 4);
        assertTrue(assertThrows(IllegalStateException.class, a::toByteArray).getMessage().startsWith("WMBusFrameFormatA: size of the blocks"));
        a.getBlocks().get(1).getData().set(new byte[5], 0, 5);
        assertEquals(37, a.toByteArray().length);

        WMBusFrameFormatB b = new WMBusFrameFormatB();
        b.setFrameLength(130);
        b.getData().set(new byte[125], 0, 125);
        assertRejected("WMBusFrameFormatB.block3: has to be present if, and only if, frameLength > 129", b);
        b.createBlock3();
        assertTrue(assertThrows(IllegalStateException.class, b::toByteArray).getMessage().startsWith("WMBusFrameFormatB: size of the blocks"));
        b.getBlock3().getData().set(new byte[1], 0, 1);
        assertEquals(131, b.toByteArray().length);
    }

    @Test
    void checksumsInFrontOfTheirDataAreVerified() throws Exception {
        byte[] session = {(byte) 0xF0, 0x6C, 0x78, 0x04, 0x13, 0x39, 0x30, 0, 0};
        byte[] format = {0x08, 0x68, 0x21, 0x02, (byte) 0xFF, 0x20, 0x04, 0x16, 0x44, 0x16};
        new MBusSessionPayload().parse(new ReadBuffer(session), session.length);
        new MBusFormatFrame().parse(new ReadBuffer(format), format.length);
        for (int i = 0; i < session.length; i++) {
            session[i] ^= 0x10;
            assertThrows(ParseException.class, () -> new MBusSessionPayload().parse(new ReadBuffer(session), session.length), "byte " + i);
            session[i] ^= 0x10;
        }
        for (int i = 1; i < format.length; i++) {
            format[i] ^= 0x10;
            ParseException error = assertThrows(ParseException.class, () -> new MBusFormatFrame().parse(new ReadBuffer(format), format.length), "byte " + i);
            assertEquals(ParseException.Reason.VALIDATION_FAILED, error.getReason());
            format[i] ^= 0x10;
        }
    }

}
