// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

/**
 * Reads fields of any size in bits from a byte array. The position can be moved freely and the buffer can be reused
 * for other data. All positions and limits are relative to the start of the data given to {@link #wrap}.
 */
public final class ReadBuffer {

    // Malicious data must not be able to exhaust the stack
    private static final int MAXIMUM_DEPTH = 32;

    private byte[] data;
    private int start;
    private int limit;
    private int position;
    private int depth;
    private ByteOrder byteOrder = ByteOrder.BIG_ENDIAN;

    public ReadBuffer() {
        this(new byte[0]);
    }

    public ReadBuffer(byte[] data) {
        wrap(data, 0, data.length);
    }

    public ReadBuffer wrap(byte[] data, int offset, int length) {
        if ((offset | length | data.length - offset - length) < 0) {
            throw new IndexOutOfBoundsException("offset " + offset + ", length " + length + " of " + data.length);
        }
        this.data = data;
        this.start = offset;
        this.limit = length * 8;
        this.position = 0;
        this.depth = 0;
        this.byteOrder = ByteOrder.BIG_ENDIAN;
        return this;
    }

    public ReadBuffer wrap(ByteSlice slice) {
        return wrap(slice.array(), slice.offset(), slice.length());
    }

    public byte[] array() {
        return data;
    }

    /**
     * @return index of the current byte within {@link #array()}
     */
    public int arrayPosition() {
        return start + position / 8;
    }

    public int bitPosition() {
        return position;
    }

    public void bitPosition(int position) {
        if (position < 0 || position > limit) {
            throw new IndexOutOfBoundsException("position " + position + " of " + limit);
        }
        this.position = position;
    }

    public int bytePosition() {
        return position / 8;
    }

    public void bytePosition(int position) {
        bitPosition(position * 8);
    }

    public int remainingBits() {
        return limit - position;
    }

    public int remainingBytes() {
        return remainingBits() / 8;
    }

    /**
     * @return number of bytes of the data
     */
    public int length() {
        return limit / 8;
    }

    public ByteOrder byteOrder() {
        return byteOrder;
    }

    public void byteOrder(ByteOrder byteOrder) {
        this.byteOrder = byteOrder;
    }

    /**
     * @param index index relative to the current byte, the position does not change.
     */
    public int peek(int index) throws ParseException {
        if (index < 0 || index >= remainingBytes()) {
            throw ParseException.Reason.TRUNCATED.exception();
        }
        return data[arrayPosition() + index] & 0xFF;
    }

    public boolean readBit() throws ParseException {
        return readUnsigned(1) != 0;
    }

    /**
     * The byte order applies to values made of whole bytes.
     *
     * @param bits 1 to 64
     */
    public long readUnsigned(int bits) throws ParseException {
        require(bits);
        int index = start + (position >> 3);
        int shift = position & 7;
        position += bits;
        if (shift == 0 && (bits & 7) == 0) {
            return bits == 8 ? data[index] & 0xFF : byteOrder.read(data, index, bits >> 3);
        }
        if (shift + bits <= 8) {
            return (data[index] & 0xFF) >> 8 - shift - bits & (1 << bits) - 1;
        }
        long value = 0;
        int remaining = bits;
        while (remaining > 0) {
            int count = Math.min(remaining, 8 - shift);
            value = value << count | (data[index++] & 0xFF) >> 8 - shift - count & (1 << count) - 1;
            remaining -= count;
            shift = 0;
        }
        return (bits & 7) == 0 && byteOrder == ByteOrder.LITTLE_ENDIAN ? Long.reverseBytes(value) >>> 64 - bits : value;
    }

    public long readSigned(int bits) throws ParseException {
        int unused = 64 - bits;
        return readUnsigned(bits) << unused >> unused;
    }

    public float readFloat() throws ParseException {
        return Float.intBitsToFloat((int) readUnsigned(32));
    }

    public double readDouble() throws ParseException {
        return Double.longBitsToDouble(readUnsigned(64));
    }

    /**
     * Refers to the following bytes without copying them.
     */
    public void readBytes(int length, ByteSlice target) throws ParseException {
        if (length < 0 || length > remainingBytes()) {
            throw ParseException.Reason.TRUNCATED.exception();
        }
        if ((position & 7) != 0) {
            throw new IllegalStateException("Byte arrays have to start at a byte boundary");
        }
        target.set(data, arrayPosition(), length);
        position += 8 * length;
    }

    /**
     * Called by types which can contain themselves before they are parsed.
     */
    public void enter() throws ParseException {
        if (++depth > MAXIMUM_DEPTH) {
            throw ParseException.Reason.NESTED_TOO_DEEP.exception();
        }
    }

    public void leave() {
        depth--;
    }

    public void skip(int bits) throws ParseException {
        require(bits);
        position += bits;
    }

    private void require(int bits) throws ParseException {
        if (bits < 0 || bits > limit - position) {
            throw ParseException.Reason.TRUNCATED.exception();
        }
    }

}
