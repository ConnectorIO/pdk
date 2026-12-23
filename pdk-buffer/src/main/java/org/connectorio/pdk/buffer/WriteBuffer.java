// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import java.util.Arrays;

/**
 * Counterpart of the {@link ReadBuffer}, writes into an array of fixed size.
 */
public final class WriteBuffer {

    private final byte[] data;
    private int position;
    private ByteOrder byteOrder = ByteOrder.BIG_ENDIAN;

    public WriteBuffer(int capacity) {
        data = new byte[capacity];
    }

    /**
     * Makes the buffer ready for the next message.
     */
    public WriteBuffer clear() {
        position = 0;
        byteOrder = ByteOrder.BIG_ENDIAN;
        return this;
    }

    public byte[] array() {
        return data;
    }

    public int bitPosition() {
        return position;
    }

    /**
     * Moves the position, for example to fill in a length field later on.
     */
    public void bitPosition(int position) {
        if (position < 0 || position > data.length * 8) {
            throw new IndexOutOfBoundsException("position " + position + " of " + data.length * 8);
        }
        this.position = position;
    }

    /**
     * @return number of bytes which are at least partially written
     */
    public int bytePosition() {
        return (position + 7) / 8;
    }

    public ByteOrder byteOrder() {
        return byteOrder;
    }

    public void byteOrder(ByteOrder byteOrder) {
        this.byteOrder = byteOrder;
    }

    public void writeBit(boolean value) {
        writeUnsigned(1, value ? 1 : 0);
    }

    /**
     * Writes the lowest bits of the value. The byte order applies to values made of whole bytes.
     */
    public void writeUnsigned(int bits, long value) {
        require(bits);
        int shift = position & 7;
        int index = position >> 3;
        position += bits;
        if (shift == 0 && (bits & 7) == 0) {
            byteOrder.write(data, index, bits >> 3, value);
            return;
        }
        if ((bits & 7) == 0 && byteOrder == ByteOrder.LITTLE_ENDIAN) {
            value = Long.reverseBytes(value) >>> 64 - bits;
        }
        int remaining = bits;
        while (remaining > 0) {
            int count = Math.min(remaining, 8 - shift);
            int free = 8 - shift - count;
            int mask = (1 << count) - 1 << free;
            data[index] = (byte) (data[index] & ~mask | (int) (value >> remaining - count) << free & mask);
            index++;
            remaining -= count;
            shift = 0;
        }
    }

    public void writeSigned(int bits, long value) {
        writeUnsigned(bits, value);
    }

    public void writeFloat(float value) {
        writeUnsigned(32, Float.floatToRawIntBits(value));
    }

    public void writeDouble(double value) {
        writeUnsigned(64, Double.doubleToRawLongBits(value));
    }

    public void writeBytes(ByteSlice slice) {
        writeBytes(slice.array(), slice.offset(), slice.length());
    }

    public void writeBytes(byte[] source, int offset, int length) {
        require(8 * length);
        if ((position & 7) != 0) {
            throw new IllegalStateException("Byte arrays have to start at a byte boundary");
        }
        System.arraycopy(source, offset, data, position / 8, length);
        position += 8 * length;
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(data, bytePosition());
    }

    private void require(int bits) {
        if (bits < 0 || bits > data.length * 8 - position) {
            throw new IndexOutOfBoundsException("Unable to write " + bits + " bits at " + position + " of " + data.length * 8);
        }
    }

}
