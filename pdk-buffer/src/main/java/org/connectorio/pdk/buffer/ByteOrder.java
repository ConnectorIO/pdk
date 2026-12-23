// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

/**
 * Order of bytes of values which are longer than one byte.
 */
public enum ByteOrder {

    BIG_ENDIAN {
        @Override
        public long read(byte[] data, int offset, int length) {
            long value = 0;
            for (int i = 0; i < length; i++) {
                value = value << 8 | data[offset + i] & 0xFF;
            }
            return value;
        }

        @Override
        public void write(byte[] data, int offset, int length, long value) {
            for (int i = length - 1; i >= 0; i--) {
                data[offset + i] = (byte) value;
                value >>= 8;
            }
        }
    },

    LITTLE_ENDIAN {
        @Override
        public long read(byte[] data, int offset, int length) {
            long value = 0;
            for (int i = length - 1; i >= 0; i--) {
                value = value << 8 | data[offset + i] & 0xFF;
            }
            return value;
        }

        @Override
        public void write(byte[] data, int offset, int length, long value) {
            for (int i = 0; i < length; i++) {
                data[offset + i] = (byte) value;
                value >>= 8;
            }
        }
    };

    /**
     * @param length number of bytes, up to 8
     * @return bits of the value, not sign extended.
     */
    public abstract long read(byte[] data, int offset, int length);

    public abstract void write(byte[] data, int offset, int length, long value);

    /**
     * @param index position of a byte, zero is the most significant one
     * @return position of this byte in a value of given length
     */
    public final int indexOf(int index, int length) {
        return this == BIG_ENDIAN ? index : length - 1 - index;
    }

}
