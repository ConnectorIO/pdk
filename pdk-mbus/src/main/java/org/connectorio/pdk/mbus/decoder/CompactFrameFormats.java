// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.protocol.MBusDataCoding;
import org.connectorio.pdk.mbus.protocol.MBusDataInformationExtension;
import org.connectorio.pdk.mbus.protocol.MBusFunctions;
import org.connectorio.pdk.mbus.protocol.MBusValueInformation;
import org.connectorio.pdk.mbus.protocol.MBusVariableLength;

import java.util.Arrays;

/**
 * Formats of compact frames. These frames consist of values only, their DIF and VIF are known from an earlier full
 * frame, from a format frame, or they are given by the application.
 */
final class CompactFrameFormats {

    // Every telegram can introduce a new format, do not let foreign or broken devices fill up the memory.
    private static final int MAXIMUM_FORMATS = 256;

    private final Format[] formats = new Format[MAXIMUM_FORMATS];
    private int count;
    private long clock;

    private final ReadBuffer buffer = new ReadBuffer();
    private final MBusDataInformationExtension dife = new MBusDataInformationExtension();
    private final MBusValueInformation vib = new MBusValueInformation();
    private final MBusVariableLength variableLength = new MBusVariableLength();

    // The format which is being learned
    private byte[] headers = new byte[256];
    private int headersLength;
    private int[] ends = new int[64];
    private int endCount;

    void begin() {
        headersLength = 0;
        endCount = 0;
    }

    /**
     * @param data DIF, DIFE, VIF and VIFE of a single record
     */
    void add(byte[] data, int offset, int length) {
        if (headersLength + length > headers.length) {
            headers = Arrays.copyOf(headers, 2 * (headersLength + length));
        }
        if (endCount == ends.length) {
            ends = Arrays.copyOf(ends, 2 * endCount);
        }
        System.arraycopy(data, offset, headers, headersLength, length);
        headersLength += length;
        ends[endCount++] = headersLength;
    }

    void commit() {
        if (endCount == 0) {
            return;
        }
        int signature = MBusFunctions.crc(headers, 0, headersLength);
        Format format = find(signature);
        if (format == null) {
            format = count < formats.length ? formats[count++] = new Format() : leastRecentlyUsed();
        } else if (format.isSame(headers, headersLength)) {
            format.lastUse = ++clock;
            return;
        }
        format.signature = signature;
        format.headers = Arrays.copyOf(headers, headersLength);
        format.ends = Arrays.copyOf(ends, endCount);
        format.lastUse = ++clock;
    }

    /**
     * @param format DIB and VIB of all records
     */
    void learn(ByteSlice format) throws ParseException {
        begin();
        buffer.wrap(format);
        while (buffer.remainingBytes() > 0) {
            int start = buffer.arrayPosition();
            int dif = (int) buffer.readUnsigned(8);
            if ((dif & 0x0F) == 0x0F) {
                // Special functions are not allowed here
                throw ParseException.Reason.VALIDATION_FAILED.exception();
            }
            if ((dif & 0x80) != 0) {
                dife.parse(buffer);
            }
            vib.parse(buffer);
            add(buffer.array(), start, buffer.arrayPosition() - start);
        }
        commit();
    }

    /**
     * Creates data records as they would have been transmitted in a full frame.
     */
    MBusResult expand(int formatSignature, int fullFrameCrc, ByteSlice data, WorkBuffer target) throws ParseException {
        Format format = find(formatSignature);
        if (format == null) {
            return MBusResult.UNKNOWN_FORMAT;
        }
        format.lastUse = ++clock;
        byte[] result = target.ensure(format.headers.length + data.length());
        int length = 0;
        int position = 0;
        int start = 0;
        for (int end : format.ends) {
            MBusDataCoding coding = MBusDataCoding.of(format.headers[start] & 0x0F);
            int valueLength = coding.getNumBytes();
            if (coding == MBusDataCoding.VARIABLE_LENGTH) {
                if (position >= data.length()) {
                    return MBusResult.MALFORMED;
                }
                variableLength.parse(buffer.wrap(data.array(), data.offset() + position, 1));
                valueLength = 1 + variableLength.getNumBytes();
            }
            if (valueLength > data.length() - position) {
                return MBusResult.MALFORMED;
            }
            System.arraycopy(format.headers, start, result, length, end - start);
            length += end - start;
            System.arraycopy(data.array(), data.offset() + position, result, length, valueLength);
            length += valueLength;
            position += valueLength;
            start = end;
        }
        // Whatever follows the last known record is sent the same way in the full frame
        System.arraycopy(data.array(), data.offset() + position, result, length, data.length() - position);
        length += data.length() - position;
        if (MBusFunctions.crc(result, 0, length) != fullFrameCrc) {
            return MBusResult.MALFORMED;
        }
        target.slice(length);
        return MBusResult.OK;
    }

    private Format find(int signature) {
        for (int i = 0; i < count; i++) {
            if (formats[i].signature == signature) {
                return formats[i];
            }
        }
        return null;
    }

    private Format leastRecentlyUsed() {
        Format result = formats[0];
        for (Format format : formats) {
            if (format.lastUse < result.lastUse) {
                result = format;
            }
        }
        return result;
    }

    private static final class Format {
        private int signature;
        private byte[] headers;
        private int[] ends;
        private long lastUse;

        private boolean isSame(byte[] other, int length) {
            return Arrays.equals(headers, 0, headers.length, other, 0, length);
        }
    }

}
