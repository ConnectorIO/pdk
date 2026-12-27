// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.protocol;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;

/**
 * Functions called by generated classes, see STATIC_CALL in mspec files.
 */
public final class MBusFunctions {

    private static final int POLYNOMIAL = 0x3D65;
    private static final int[] CRC_TABLE = new int[256];

    static {
        for (int i = 0; i < CRC_TABLE.length; i++) {
            int crc = i << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x8000) != 0 ? crc << 1 ^ POLYNOMIAL : crc << 1;
            }
            CRC_TABLE[i] = crc & 0xFFFF;
        }
    }

    private MBusFunctions() {
    }

    /**
     * Tells whether a length and as many printable characters follow. A plain text unit can be located in front of or
     * behind the extensions (VIFE) of its VIF, and only the content allows to tell these cases apart.
     */
    static boolean startsWithText(ReadBuffer buffer) throws ParseException {
        if (buffer.remainingBytes() == 0) {
            return false;
        }
        int length = buffer.peek(0);
        if (length == 0 || length >= buffer.remainingBytes()) {
            return false;
        }
        for (int i = 1; i <= length; i++) {
            int character = buffer.peek(i);
            if (character < 0x20 || character >= 0x7F && character < 0xA0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checksum of the wired link layer.
     */
    static int checksum(byte[] data, int offset, int length) {
        int sum = 0;
        for (int i = offset; i < offset + length; i++) {
            sum += data[i];
        }
        return sum & 0xFF;
    }

    /**
     * CRC-16/EN-13757: polynomial 0x3D65, initial value 0, final value inverted.
     */
    public static int crc(byte[] data, int offset, int length) {
        return updateCrc(0, data, offset, length) ^ 0xFFFF;
    }

    /**
     * Part of the calculation for data which is not in one piece. The result of the last part has to be inverted.
     */
    public static int updateCrc(int crc, byte[] data, int offset, int length) {
        for (int i = offset; i < offset + length; i++) {
            crc = crc << 8 & 0xFF00 ^ CRC_TABLE[crc >> 8 ^ data[i] & 0xFF];
        }
        return crc;
    }

}
