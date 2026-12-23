// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.protocol;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;

/**
 * Functions called by generated classes, see STATIC_CALL in mspec files.
 */
public final class MBusFunctions {

    private static final int POLYNOMIAL = 0x3D65;
    private static final int[] CRC_TABLE = new int[256];

    // Large enough for everything that fits into a single frame
    private static final ThreadLocal<WriteBuffer> SCRATCH = ThreadLocal.withInitial(() -> new WriteBuffer(512));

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

    static boolean finished(ReadBuffer buffer) {
        return buffer.remainingBytes() == 0;
    }

    static MBusHeaderType headerType(int controlInformation) {
        MBusControlInformation known = MBusControlInformation.of(controlInformation);
        return known == null ? MBusHeaderType.NONE : known.getHeaderType();
    }

    /**
     * Only the "manufacturer specific" DIFs are followed by data, which reaches up to the end of the telegram.
     */
    static int specialLength(boolean extension, int storageNumber, MBusFunction function, ReadBuffer buffer) {
        if (extension || storageNumber != 0 || function != MBusFunction.INSTANTANEOUS && function != MBusFunction.MAXIMUM) {
            return 0;
        }
        return buffer.remainingBytes();
    }

    /**
     * Tells whether the text of a plain text VIF starts at the current position. If there are extensions (VIFE) the text
     * can be located in front of or behind them. It is assumed to be in front if it consists of printable characters.
     */
    static boolean textFollows(boolean extension, ReadBuffer buffer) throws ParseException {
        if (!extension) {
            return true;
        }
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
     * Number of bytes described by the LVAR field of variable length data.
     */
    public static int variableLength(int lvar) throws ParseException {
        if (lvar <= 0xBF) {
            // Text
            return lvar;
        } else if (lvar <= 0xC9) {
            // Positive BCD number
            return lvar - 0xC0;
        } else if (lvar >= 0xD0 && lvar <= 0xD9) {
            // Negative BCD number
            return lvar - 0xD0;
        } else if (lvar >= 0xE0 && lvar <= 0xEF) {
            // Binary number
            return lvar - 0xE0;
        } else if (lvar >= 0xF0 && lvar <= 0xF4) {
            return 4 * (lvar - 0xEC);
        } else if (lvar == 0xF5) {
            return 48;
        } else if (lvar == 0xF6) {
            return 64;
        }
        throw ParseException.Reason.UNKNOWN_VALUE.exception();
    }

    /**
     * Length of the block of frame format A which starts at the current position. The buffer has to start with the frame.
     */
    static int blockLength(int frameLength, ReadBuffer buffer) {
        int blocksRead = (buffer.bytePosition() - 12) / 18;
        return Math.min(16, frameLength - 9 - blocksRead * 16);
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

    static int payloadCrc(MBusUserData payload) {
        int length = payload.lengthInBytes();
        WriteBuffer buffer = length <= SCRATCH.get().array().length ? SCRATCH.get().clear() : new WriteBuffer(length);
        payload.serialize(buffer);
        return crc(buffer.array(), 0, length);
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
