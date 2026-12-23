// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import java.nio.charset.Charset;

/**
 * Part of a byte array. It refers to the data instead of copying it, so it is valid as long as the data is.
 */
public final class ByteSlice {

    private static final byte[] EMPTY = new byte[0];
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private byte[] data = EMPTY;
    private int offset;
    private int length;

    public ByteSlice() {
    }

    public ByteSlice(byte... data) {
        set(data, 0, data.length);
    }

    public ByteSlice set(byte[] data, int offset, int length) {
        if ((offset | length | data.length - offset - length) < 0) {
            throw new IndexOutOfBoundsException("offset " + offset + ", length " + length + " of " + data.length);
        }
        this.data = data;
        this.offset = offset;
        this.length = length;
        return this;
    }

    public ByteSlice set(ByteSlice other) {
        data = other.data;
        offset = other.offset;
        length = other.length;
        return this;
    }

    public void clear() {
        set(EMPTY, 0, 0);
    }

    /**
     * Copies content of the other slice, so this one does not depend on its data.
     */
    public void copyFrom(ByteSlice other) {
        set(other.toByteArray(), 0, other.length);
    }

    /**
     * @return array this slice refers to, the content starts at {@link #offset()}.
     */
    public byte[] array() {
        return data;
    }

    public int offset() {
        return offset;
    }

    public int length() {
        return length;
    }

    public byte get(int index) {
        if (index < 0 || index >= length) {
            throw new IndexOutOfBoundsException("index " + index + " of " + length);
        }
        return data[offset + index];
    }

    public int getUnsigned(int index) {
        return get(index) & 0xFF;
    }

    public void copyTo(byte[] target, int targetOffset) {
        System.arraycopy(data, offset, target, targetOffset, length);
    }

    public byte[] toByteArray() {
        byte[] result = new byte[length];
        copyTo(result, 0);
        return result;
    }

    public String toString(Charset charset) {
        return new String(data, offset, length, charset);
    }

    public String toHexString() {
        StringBuilder result = new StringBuilder(2 * length);
        for (int i = 0; i < length; i++) {
            int octet = data[offset + i];
            result.append(HEX[octet >> 4 & 0x0F]).append(HEX[octet & 0x0F]);
        }
        return result.toString();
    }

    @Override
    public String toString() {
        return toHexString();
    }

}
