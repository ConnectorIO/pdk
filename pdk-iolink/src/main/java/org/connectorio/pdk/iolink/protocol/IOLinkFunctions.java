// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.protocol;

/**
 * Functions called by generated classes, see STATIC_CALL in mspec files.
 */
public final class IOLinkFunctions {

    private static final int SEED = 0x52;

    private IOLinkFunctions() {
    }

    /**
     * @param control MC octet
     * @param data result of {@link #xor} for process data and on-request data
     */
    static int masterChecksum(IOLinkMSequenceType type, int control, int data) {
        return compress(control ^ data ^ type.getValue() << 6 ^ SEED);
    }

    /**
     * @param data result of {@link #xor} for on-request data and process data
     */
    static int deviceChecksum(boolean event, boolean processDataInvalid, int data) {
        return compress(data ^ (event ? 0x80 : 0) ^ (processDataInvalid ? 0x40 : 0) ^ SEED);
    }

    static int xor(byte[] data, int offset, int length) {
        int result = 0;
        for (int i = offset; i < offset + length; i++) {
            result ^= data[i];
        }
        return result & 0xFF;
    }

    /**
     * Compresses 8 to 6 bits. Bits 5 and 4 are the parity of all odd and all even bits, the others the one of each pair.
     */
    private static int compress(int value) {
        int pairs = value ^ value >> 1;
        int halves = value ^ value >> 4;
        int parity = halves ^ halves >> 2;
        return (parity & 0x03) << 4 | (pairs >> 6 & 1) << 3 | (pairs >> 4 & 1) << 2 | (pairs >> 2 & 1) << 1 | pairs & 1;
    }

}
