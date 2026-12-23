// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BufferTest {

    @Test
    void byteOrder() throws Exception {
        ReadBuffer buffer = new ReadBuffer(new byte[]{0x12, 0x34, 0x56, 0x78});
        assertEquals(0x12345678L, buffer.readUnsigned(32));
        buffer.bitPosition(0);
        buffer.byteOrder(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0x78563412L, buffer.readUnsigned(32));
        assertEquals(0, buffer.remainingBits());
    }

    @Test
    void anyMixtureOfFieldsSurvivesRoundTrip() throws Exception {
        Random random = new Random(42);
        for (int round = 0; round < 20_000; round++) {
            ByteOrder order = random.nextBoolean() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
            int[] sizes = new int[1 + random.nextInt(6)];
            long[] values = new long[sizes.length];
            boolean[] signed = new boolean[sizes.length];
            WriteBuffer output = new WriteBuffer(64);
            output.byteOrder(order);
            int offset = random.nextInt(8);
            for (int i = 0; i < offset; i++) {
                output.writeBit(random.nextBoolean());
            }
            for (int i = 0; i < sizes.length; i++) {
                // Byte order is defined for whole bytes only
                sizes[i] = order == ByteOrder.BIG_ENDIAN ? 1 + random.nextInt(64) : 8 * (1 + random.nextInt(8));
                signed[i] = random.nextBoolean();
                long value = random.nextLong();
                values[i] = signed[i] ? value >> 64 - sizes[i] : value >>> 64 - sizes[i];
                if (signed[i]) {
                    output.writeSigned(sizes[i], values[i]);
                } else {
                    output.writeUnsigned(sizes[i], values[i]);
                }
            }
            ReadBuffer input = new ReadBuffer(output.toByteArray());
            input.byteOrder(order);
            input.skip(offset);
            for (int i = 0; i < sizes.length; i++) {
                assertEquals(values[i], signed[i] ? input.readSigned(sizes[i]) : input.readUnsigned(sizes[i]), order + " " + sizes[i]);
            }
        }
    }

    @Test
    void floatingPoint() throws Exception {
        WriteBuffer output = new WriteBuffer(12);
        output.writeFloat(1.5f);
        output.writeDouble(-2.25);
        ReadBuffer input = new ReadBuffer(output.toByteArray());
        assertEquals(1.5f, input.readFloat());
        assertEquals(-2.25, input.readDouble());
    }

    @Test
    void endOfDataIsReported() throws Exception {
        ReadBuffer buffer = new ReadBuffer().wrap(new byte[]{1, 2, 3, 4}, 1, 2);
        assertEquals(2, buffer.readUnsigned(8));
        ParseException error = assertThrows(ParseException.class, () -> buffer.readUnsigned(16));
        assertEquals(ParseException.Reason.TRUNCATED, error.getReason());
        assertThrows(ParseException.class, () -> buffer.readBytes(2, new ByteSlice()));
        assertThrows(ParseException.class, () -> buffer.readBytes(-1, new ByteSlice()));
        assertThrows(ParseException.class, () -> buffer.readBytes(Integer.MAX_VALUE, new ByteSlice()));
        assertEquals(3, buffer.readUnsigned(8));
    }

    @Test
    void numbers() {
        byte[] data = {(byte) 0xF6, (byte) 0xFF};
        assertEquals(-10, NumberType.SIGNED.read(data, 0, 2, ByteOrder.LITTLE_ENDIAN));
        assertEquals(0xFFF6, NumberType.UNSIGNED.read(data, 0, 2, ByteOrder.LITTLE_ENDIAN));
        assertEquals(0xF6FF, NumberType.UNSIGNED.read(data, 0, 2, ByteOrder.BIG_ENDIAN));
        assertEquals(3412, NumberType.BCD.read(new byte[]{0x12, 0x34}, 0, 2, ByteOrder.LITTLE_ENDIAN));
        assertEquals(1234, NumberType.BCD.read(new byte[]{0x12, 0x34}, 0, 2, ByteOrder.BIG_ENDIAN));
        assertEquals(-105, NumberType.SIGNED_BCD.read(new byte[]{0x05, (byte) 0xF1}, 0, 2, ByteOrder.LITTLE_ENDIAN));
        assertEquals(NumberType.INVALID, NumberType.BCD.read(new byte[]{0x1A}, 0, 1, ByteOrder.LITTLE_ENDIAN));
    }

}
