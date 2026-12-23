// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

/**
 * Parsers of integer numbers which take whole bytes. They work directly on the data and never allocate.
 */
public enum NumberType {

    UNSIGNED(8) {
        @Override
        public long read(byte[] data, int offset, int length, ByteOrder order) {
            return order.read(data, offset, length);
        }
    },

    /** Two's complement */
    SIGNED(8) {
        @Override
        public long read(byte[] data, int offset, int length, ByteOrder order) {
            if (length == 0) {
                return 0;
            }
            int unused = 64 - 8 * length;
            return order.read(data, offset, length) << unused >> unused;
        }
    },

    /** Two digits per byte */
    BCD(9) {
        @Override
        public long read(byte[] data, int offset, int length, ByteOrder order) {
            return readDigits(data, offset, length, order, false);
        }
    },

    /** Two digits per byte, the number is negative if F takes the place of the most significant digit. */
    SIGNED_BCD(9) {
        @Override
        public long read(byte[] data, int offset, int length, ByteOrder order) {
            boolean negative = length > 0 && (data[offset + order.indexOf(0, length)] & 0xF0) == 0xF0;
            long value = readDigits(data, offset, length, order, negative);
            return negative && value != INVALID ? -value : value;
        }
    };

    /** Returned by BCD types when the data does not consist of digits. */
    public static final long INVALID = Long.MIN_VALUE;

    private final int maximumLength;

    NumberType(int maximumLength) {
        this.maximumLength = maximumLength;
    }

    /**
     * @return longest number (in bytes) which fits into the result
     */
    public int getMaximumLength() {
        return maximumLength;
    }

    public abstract long read(byte[] data, int offset, int length, ByteOrder order);

    private static long readDigits(byte[] data, int offset, int length, ByteOrder order, boolean skipFirst) {
        long value = 0;
        for (int i = 0; i < length; i++) {
            int octet = data[offset + order.indexOf(i, length)] & 0xFF;
            int high = i == 0 && skipFirst ? 0 : octet >> 4;
            int low = octet & 0x0F;
            if (high > 9 || low > 9) {
                return INVALID;
            }
            value = value * 100 + high * 10 + low;
        }
        return value;
    }

}
