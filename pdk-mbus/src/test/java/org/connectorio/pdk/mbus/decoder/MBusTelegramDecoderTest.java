// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.Message;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.protocol.*;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;

class MBusTelegramDecoderTest {

    private static final MBusAddress MULTICAL_21_ADDRESS = MBusAddress.parse("63714545.KAM.1B.16");
    private static final MBusAddress OTHER = new MBusAddress(1, "KAM", 1, 1);

    private final MBusTelegram telegram = new MBusTelegram();

    private static MBusTelegramDecoder decoder(String key) {
        return new MBusTelegramDecoder(key == null ? new MBusKeyStore() : new MBusKeyStore().setDefault(key));
    }

    /** Content of frame format A or B without CRC fields, starting with the control field. */
    private static byte[] content(String frame) throws ParseException {
        ReadBuffer buffer = new ReadBuffer(hex(frame));
        if (frame.equals(MULTICAL_21)) {
            WMBusFrameFormatB format = new WMBusFrameFormatB();
            format.parse(buffer);
            return format.getData().toByteArray();
        }
        WMBusFrameFormatA format = new WMBusFrameFormatA();
        format.parse(buffer);
        StringBuilder result = new StringBuilder(format.getHeader().getData().toHexString());
        for (int i = 0; i < format.getBlocks().size(); i++) {
            result.append(format.getBlocks().get(i).getData().toHexString());
        }
        return hex(result.toString());
    }

    private MBusResult decode(MBusTelegramDecoder decoder, byte[] content) throws ParseException {
        MBusLinkAddress link = new MBusLinkAddress();
        link.parse(new ReadBuffer().wrap(content, 1, 8));
        MBusAddress address = new MBusAddress().set(link);
        return decoder.decode(content, 9, content.length - 9, address, address.toLong(), telegram);
    }

    private MBusResult decode(MBusTelegramDecoder decoder, String frame) throws ParseException {
        return decode(decoder, content(frame));
    }

    private MBusResult decodeMessage(MBusTelegramDecoder decoder, String message, MBusAddress address) {
        byte[] data = hex(message);
        return decoder.decode(data, 0, data.length, address, 0, telegram);
    }

    private void assertGasMeter() {
        assertEquals("12345678.ELS.33.03", telegram.getAddress().toString());
        assertEquals(MBusDeviceType.GAS, telegram.getAddress().getDeviceType());
        MBusRecord volume = telegram.getRecords().get(0);
        assertEquals(MBusQuantity.VOLUME, volume.getQuantity());
        assertEquals("0C14", volume.getHeader().toHexString());
        assertEquals(28504.27, volume.doubleValue());
        assertEquals(LocalDateTime.of(2008, 5, 31, 23, 50), telegram.getRecords().get(1).toLocalDateTime());
    }

    @Test
    void multical21CompactFrame() throws Exception {
        MBusTelegramDecoder decoder = decoder(MULTICAL_21_KEY);
        // Decryption works, but nothing is known about the content
        assertEquals(MBusResult.UNKNOWN_FORMAT, decode(decoder, MULTICAL_21));

        decoder.learnFormat(hex(MULTICAL_21_FORMAT));
        assertEquals(MBusResult.OK, decode(decoder, MULTICAL_21));
        assertEquals(MULTICAL_21_ADDRESS, telegram.getAddress());
        assertEquals(MBusDeviceType.COLD_WATER, telegram.getAddress().getDeviceType());
        List<String> names = new ArrayList<>();
        for (int i = 0; i < telegram.getRecords().size(); i++) {
            names.add(telegram.getRecords().get(i).getName());
        }
        assertEquals(List.of("MANUFACTURER_SPECIFIC_Q20", "VOLUME", "VOLUME_S1"), names);
        assertEquals(1, telegram.getRecords().get(0).longValue());
        assertEquals(0, telegram.find(MBusQuantity.VOLUME).longValue());
    }

    @Test
    void multical21FormatIsLearnedFromFullFrame() throws Exception {
        MBusTelegramDecoder decoder = decoder(MULTICAL_21_KEY);
        assertEquals(MBusResult.OK, decodeMessage(decoder, "78" + "02FF202000" + "041639300000" + "441631300000", MULTICAL_21_ADDRESS));
        assertEquals(12345, telegram.getRecords().get(1).longValue());
        assertEquals(MBusResult.OK, decode(decoder, MULTICAL_21));
    }

    @Test
    void compactFrameWithWrongCrcIsRejected() throws Exception {
        CompactFrameFormats formats = new CompactFrameFormats();
        formats.learn(new ByteSlice(hex(MULTICAL_21_FORMAT)));
        WorkBuffer target = new WorkBuffer();
        assertEquals(MBusResult.OK, formats.expand(0x2168, 0x8E7E, new ByteSlice(new byte[]{1, 0, 0, 0, 0, 0, 0, 0, 0, 0}), target));
        assertEquals(MBusResult.MALFORMED, formats.expand(0x2168, 0x8E7E, new ByteSlice(new byte[]{1, 0, 1, 0, 0, 0, 0, 0, 0, 0}), target));
        assertEquals(MBusResult.MALFORMED, formats.expand(0x2168, 0x8E7E, new ByteSlice(new byte[]{1, 0, 1}), target));
        assertEquals(MBusResult.UNKNOWN_FORMAT, formats.expand(1, 0x8E7E, new ByteSlice(new byte[]{1, 0, 1}), target));
    }

    @Test
    void foreignFormatsDoNotReplaceTheOneInUse() throws Exception {
        CompactFrameFormats formats = new CompactFrameFormats();
        formats.learn(new ByteSlice(hex(MULTICAL_21_FORMAT)));
        for (int i = 0; i < 2000; i++) {
            formats.begin();
            formats.add(new byte[]{4, (byte) (i & 0x7F), (byte) (i >> 7)}, 0, 3);
            formats.commit();
            if (i % 100 == 0) {
                assertEquals(MBusResult.OK, formats.expand(0x2168, 0x8E7E, new ByteSlice(new byte[]{1, 0, 0, 0, 0, 0, 0, 0, 0, 0}), new WorkBuffer()));
            }
        }
    }

    @Test
    void repeatedFrameIsDecrypted() throws Exception {
        // A repeater sets the hop count bit of the communication control field
        byte[] content = content(MULTICAL_21);
        content[10] |= 0x10;
        assertEquals(MBusResult.UNKNOWN_FORMAT, decode(decoder(MULTICAL_21_KEY), content));
    }

    @Test
    void extendedLinkLayerNeedsCorrectKey() throws Exception {
        assertEquals(MBusResult.WRONG_KEY, decode(decoder(OMS_MASTER_KEY), MULTICAL_21));
        assertEquals(MBusResult.KEY_MISSING, decode(decoder(null), MULTICAL_21));
        MBusKeyStore keys = new MBusKeyStore().setDefault(OMS_MASTER_KEY).add("63714545", MULTICAL_21_KEY);
        assertEquals(MBusResult.UNKNOWN_FORMAT, decode(new MBusTelegramDecoder(keys), MULTICAL_21));
    }

    @Test
    void securityProfileA() throws Exception {
        assertEquals(MBusResult.OK, decode(decoder(OMS_PROFILE_A_KEY), OMS_PROFILE_A));
        assertGasMeter();
        assertFalse(telegram.isAuthenticated());
        assertEquals(3, telegram.getRecords().size());
        assertEquals(MBusQuantity.ERROR_FLAGS, telegram.getRecords().get(2).getQuantity());
        assertEquals(MBusResult.WRONG_KEY, decode(decoder(OMS_MASTER_KEY), OMS_PROFILE_A));
        assertEquals(MBusResult.KEY_MISSING, decode(decoder(null), OMS_PROFILE_A));
    }

    @Test
    void securityProfileB() throws Exception {
        assertEquals(MBusResult.OK, decode(decoder(OMS_MASTER_KEY), OMS_PROFILE_B));
        assertGasMeter();
        assertTrue(telegram.isAuthenticated());
        assertEquals(MBusResult.WRONG_KEY, decode(decoder(OMS_PROFILE_A_KEY), OMS_PROFILE_B));
    }

    @Test
    void securityProfileBWired() throws Exception {
        byte[] frame = hex(OMS_PROFILE_B_WIRED);
        assertEquals(MBusResult.OK, decoder(OMS_MASTER_KEY).decode(frame, 6, frame.length - 8, null, 3, telegram));
        assertGasMeter();
        assertTrue(telegram.isAuthenticated());
    }

    @Test
    void securityProfileBFragmented() throws Exception {
        MBusTelegramDecoder decoder = decoder(OMS_MASTER_KEY);
        assertEquals(MBusResult.INCOMPLETE, decode(decoder, OMS_PROFILE_B_FRAGMENTS[0]));
        assertEquals(MBusResult.INCOMPLETE, decode(decoder, OMS_PROFILE_B_FRAGMENTS[1]));
        assertEquals(MBusResult.OK, decode(decoder, OMS_PROFILE_B_FRAGMENTS[2]));
        assertTrue(telegram.isAuthenticated());
        assertEquals(MBusDeviceType.WATER, telegram.getAddress().getDeviceType());
        assertNotNull(telegram.find(MBusQuantity.VOLUME));
    }

    @Test
    void lostFragmentIsDetected() throws Exception {
        MBusTelegramDecoder decoder = decoder(OMS_MASTER_KEY);
        assertEquals(MBusResult.MALFORMED, decode(decoder, OMS_PROFILE_B_FRAGMENTS[1]));
        assertEquals(MBusResult.INCOMPLETE, decode(decoder, OMS_PROFILE_B_FRAGMENTS[0]));
        assertEquals(MBusResult.MALFORMED, decode(decoder, OMS_PROFILE_B_FRAGMENTS[2]));
    }

    @Test
    void securityProfileD() throws Exception {
        assertEquals(MBusResult.OK, decode(decoder(OMS_MASTER_KEY), OMS_PROFILE_D));
        assertGasMeter();
        assertTrue(telegram.isAuthenticated());
        assertEquals(MBusResult.WRONG_KEY, decode(decoder(OMS_PROFILE_A_KEY), OMS_PROFILE_D));
    }

    @Test
    void unsupportedSecurityModeIsReported() {
        assertEquals(MBusResult.UNSUPPORTED, decodeMessage(decoder(OMS_MASTER_KEY), "7A01001008" + "00".repeat(16), OTHER));
    }

    @Test
    void signatureOfOldWiredMeterIsNotSecurityMode() {
        String message = "72" + "78563412" + "2D2C" + "03" + "04" + "01" + "00" + "FFFF" + "041339300000";
        assertEquals(MBusResult.OK, decodeMessage(decoder(null), message, null));
        assertEquals(12.345, telegram.getRecords().get(0).doubleValue());
        // There are no such meters on the radio
        assertEquals(MBusResult.UNSUPPORTED, decodeMessage(decoder(null), message, OTHER));
    }

    @Test
    void fixedDataStructure() {
        // Example of EN 1434-3: 1 l and 135 l, BCD
        assertEquals(MBusResult.OK, decodeMessage(decoder(null), "73" + "78563412" + "0A" + "00" + "E97E" + "01000000" + "35010000", null));
        assertEquals(0x12345678, telegram.getAddress().getIdentificationNumber());
        assertEquals(1, telegram.getRecords().get(0).longValue());
        assertEquals(135, telegram.getRecords().get(1).longValue());
        assertEquals("35010000", telegram.getRecords().get(1).getData().toHexString());
    }

    @Test
    void applicationErrorHasNoRecords() {
        assertEquals(MBusResult.OK, decodeMessage(decoder(null), "7008", null));
        assertTrue(telegram.isApplicationError());
        assertEquals(0, telegram.getRecords().size());
        assertEquals("08", telegram.getData().toHexString());
        assertNull(telegram.getAddress());
    }

    @Test
    void copySurvivesNextTelegram() throws Exception {
        MBusTelegramDecoder decoder = decoder(OMS_MASTER_KEY);
        decode(decoder, OMS_PROFILE_D);
        String expected = telegram.toString();
        MBusTelegram copy = telegram.copy();
        decodeMessage(decoder, "7A01000000" + "0C13" + "11111111", OTHER);
        assertNotEquals(expected, telegram.toString());
        assertEquals(expected, copy.toString());
    }

    @Test
    void framesSerializeToTheirOriginalForm() throws Exception {
        for (String text : new String[]{OMS_PROFILE_A, OMS_PROFILE_B, OMS_PROFILE_D}) {
            WMBusFrameFormatA frame = new WMBusFrameFormatA();
            frame.parse(new ReadBuffer(hex(text)));
            assertSerialized(text, frame);
            assertSerialized(text, frame.copy());

            byte[] content = content(text);
            byte[] plain = new byte[content.length + 1];
            plain[0] = (byte) content.length;
            System.arraycopy(content, 0, plain, 1, content.length);
            WMBusFrame link = new WMBusFrame();
            link.parse(new ReadBuffer(plain));
            assertSerialized(new ByteSlice(plain).toHexString(), link);
            assertSerialized(new ByteSlice(plain).toHexString(), link.copy());
        }
        WMBusFrameFormatB frameB = new WMBusFrameFormatB();
        frameB.parse(new ReadBuffer(hex(MULTICAL_21)));
        assertSerialized(MULTICAL_21, frameB);
        MBusFrame wired = new MBusFrame();
        wired.parse(new ReadBuffer(hex(OMS_PROFILE_B_WIRED)));
        assertSerialized(OMS_PROFILE_B_WIRED, wired);
        assertSerialized(OMS_PROFILE_B_WIRED, wired.copy());
    }

    private static void assertSerialized(String expected, Message message) {
        WriteBuffer buffer = new WriteBuffer(message.lengthInBytes());
        message.serialize(buffer);
        assertEquals(expected, new ByteSlice(buffer.toByteArray()).toHexString());
        assertEquals(expected.length() / 2, message.lengthInBytes());
    }

    @Test
    void recordsSerializeToTheirOriginalForm() throws Exception {
        String text = "2F2F" + "0C1427048502" + "848001012A000000" + "046D32371F15" + "0DFD0C05312E322E33" + "027C03485225" + "D411" + "0F0102";
        MBusVariableData data = new MBusVariableData();
        data.parse(new ReadBuffer(hex(text)), text.length() / 2);
        assertSerialized(text, data);
        assertSerialized(text, data.copy());
    }

    @Test
    void corruptedFramesAreRejected() {
        for (int i = 0; i < 36; i++) {
            byte[] data = hex(MULTICAL_21);
            data[i] ^= 0x01;
            assertThrows(ParseException.class, () -> new WMBusFrameFormatB().parse(new ReadBuffer(data)), "byte " + i);
        }
    }

    @Test
    void damagedMessagesNeverEscalate() throws Exception {
        List<byte[]> messages = new ArrayList<>(List.of(
            hex("7A2A000000" + "0C1427048502" + "046D32371F15" + "0DFD0C05312E322E33" + "8C1004" + "00000000"),
            hex("72785634122D2C1B0401000000" + "04FF2039300000" + "02FC03485225D411" + "1F"),
            hex("73785634120A00E97E0100000035010000"),
            hex("69FF" + "0406" + "0413"), hex("7968217E8E01000000000000000000")));
        for (String frame : new String[]{MULTICAL_21, OMS_PROFILE_A, OMS_PROFILE_B, OMS_PROFILE_D, OMS_PROFILE_B_FRAGMENTS[0], OMS_PROFILE_B_FRAGMENTS[2]}) {
            byte[] content = content(frame);
            messages.add(Arrays.copyOfRange(content, 9, content.length));
        }
        MBusTelegramDecoder decoder = new MBusTelegramDecoder(new MBusKeyStore().setDefault(OMS_MASTER_KEY).add("63714545", MULTICAL_21_KEY));
        Random random = new Random(4711);
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            for (byte[] message : messages) {
                for (int length = 0; length <= message.length; length++) {
                    check(decoder, Arrays.copyOf(message, length));
                }
            }
            for (int i = 0; i < 300_000; i++) {
                byte[] data = messages.get(random.nextInt(messages.size())).clone();
                for (int changes = random.nextInt(4); changes >= 0; changes--) {
                    data[random.nextInt(data.length)] = (byte) random.nextInt();
                }
                check(decoder, data);
                byte[] noise = new byte[1 + random.nextInt(255)];
                random.nextBytes(noise);
                noise[0] = (byte) (random.nextBoolean() ? 0x78 : 0x68 + random.nextInt(0x30));
                check(decoder, noise);
            }
        });
    }

    private void check(MBusTelegramDecoder decoder, byte[] data) {
        MBusAddress address = data.length % 3 == 0 ? null : MULTICAL_21_ADDRESS;
        MBusResult result = decoder.decode(data, 0, data.length, address, 1, telegram);
        if (result == MBusResult.OK) {
            // Values have to be accessible as well
            assertNotNull(telegram.toString());
        }
    }

}
