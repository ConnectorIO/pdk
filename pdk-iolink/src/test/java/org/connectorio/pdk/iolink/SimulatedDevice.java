// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import org.connectorio.pdk.iolink.transport.IOLinkTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Device which answers in the thread of the master. It does not use anything of the library on purpose, a mistake would
 * be made by both sides otherwise.
 */
public final class SimulatedDevice implements IOLinkTransport {

    public enum Mode {
        SIO, AWAKE, STARTUP, PREOPERATE, OPERATE
    }

    public final IOLinkSpeed speed;
    public final byte[] page = new byte[32];
    public final Map<Integer, byte[]> parameters = new HashMap<>();
    public final byte[] eventMemory = new byte[19];
    public final List<String> written = new ArrayList<>();
    public Mode mode = Mode.SIO;
    public byte[] input;
    public byte[] output;
    public boolean inputInvalid;
    public boolean outputsActive;
    public int busyAnswers = 2;
    public int wakeUps;
    /** Number of answers to be lost and to be damaged */
    public int losses;
    public int damages;

    private IOLinkSpeed lineSpeed;
    private TransportListener listener;
    private final ByteArrayOutputStream isduRequest = new ByteArrayOutputStream();
    private byte[] isduResponse;
    private int busy;

    /**
     * @param capability M-sequence capability as in the direct parameters
     */
    public SimulatedDevice(IOLinkSpeed speed, int revision, int capability, int processDataIn, int processDataOut) {
        this.speed = speed;
        page[2] = 0x17;
        page[3] = (byte) capability;
        page[4] = (byte) revision;
        page[5] = (byte) processDataIn;
        page[6] = (byte) processDataOut;
        // ifm, a made up device
        page[7] = 0x01;
        page[8] = 0x36;
        page[9] = 0x01;
        page[10] = 0x02;
        page[11] = 0x03;
        input = new byte[octets(processDataIn)];
        output = new byte[octets(processDataOut)];
    }

    private static int octets(int descriptor) {
        int length = descriptor & 0x1F;
        return (descriptor & 0x80) != 0 ? length + 1 : (length + 7) / 8;
    }

    public static byte[] hex(String text) {
        byte[] result = new byte[text.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

    public static String toHex(byte[] data, int length) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < length; i++) {
            result.append(String.format("%02X", data[i]));
        }
        return result.toString();
    }

    /** Bit by bit, as the standard writes it down. */
    private static int checksum(byte[] data, int length) {
        int value = 0x52;
        for (int i = 0; i < length; i++) {
            value ^= data[i] & 0xFF;
        }
        int[] d = new int[8];
        for (int i = 0; i < 8; i++) {
            d[i] = value >> i & 1;
        }
        return (d[7] ^ d[5] ^ d[3] ^ d[1]) << 5 | (d[6] ^ d[4] ^ d[2] ^ d[0]) << 4 | (d[7] ^ d[6]) << 3 | (d[5] ^ d[4]) << 2
            | (d[3] ^ d[2]) << 1 | d[1] ^ d[0];
    }

    private int onRequestLength() {
        if (mode == Mode.PREOPERATE) {
            return new int[] {1, 2, 8, 32}[page[3] >> 4 & 3];
        }
        if (mode == Mode.OPERATE && interleaved()) {
            return 2;
        }
        if (mode == Mode.OPERATE) {
            int code = page[3] >> 1 & 7;
            if (page[4] == 0x10) {
                return input.length + output.length > 0 || code == 0 ? 1 : 2;
            }
            return new int[] {1, 2, 0, 0, 1, 2, 8, 32}[code];
        }
        return 1;
    }

    private boolean interleaved() {
        int code = page[3] >> 1 & 7;
        return page[4] == 0x10 ? input.length + output.length > 2 : code == 0 && (input.length > 2 || output.length > 2);
    }

    private int expectedType() {
        if (mode == Mode.OPERATE && interleaved()) {
            return 1;
        }
        if (mode == Mode.OPERATE && input.length + output.length > 0) {
            return 2;
        }
        return onRequestLength() == 1 ? 0 : 1;
    }

    @Override
    public void open(TransportListener listener) {
        this.listener = listener;
    }

    @Override
    public void wakeUp() {
        wakeUps++;
        if (mode == Mode.SIO) {
            mode = Mode.AWAKE;
        }
    }

    @Override
    public void setSpeed(IOLinkSpeed speed) {
        lineSpeed = speed;
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        byte[] message = Arrays.copyOfRange(data, offset, offset + length);
        written.add(toHex(message, length));
        if (mode == Mode.SIO || lineSpeed != speed) {
            return;
        }
        if (mode == Mode.AWAKE) {
            mode = Mode.STARTUP;
        }
        boolean read = (message[0] & 0x80) != 0;
        int size = onRequestLength();
        int outputs = mode == Mode.OPERATE && !interleaved() ? output.length : 0;
        int check = message[1] & 0x3F;
        int type = message[1] >> 6 & 3;
        message[1] &= 0xC0;
        if (length != 2 + outputs + (read ? 0 : size) || checksum(message, length) != check || type != expectedType()) {
            return;
        }
        boolean operates = mode == Mode.OPERATE && !interleaved();
        System.arraycopy(message, 2, output, 0, outputs);
        byte[] onRequest = Arrays.copyOfRange(message, 2 + outputs, length);
        if (losses > 0) {
            // The request is not processed either, as if it was the one which got lost
            losses--;
            return;
        }
        byte[] answer = process(read, message[0] >> 5 & 3, message[0] & 0x1F, onRequest, size);
        int inputs = operates ? input.length : 0;
        byte[] response = Arrays.copyOf(answer, answer.length + inputs + 1);
        System.arraycopy(input, 0, response, answer.length, inputs);
        response[response.length - 1] = (byte) ((eventMemory[0] != 0 ? 0x80 : 0) | (inputInvalid ? 0x40 : 0));
        response[response.length - 1] |= checksum(response, response.length);
        if (damages > 0) {
            damages--;
            response[0] ^= 0x10;
        }
        // In pieces, as serial drivers do it
        for (int i = 0; i < response.length; i += 3) {
            listener.received(response, i, Math.min(3, response.length - i));
        }
    }

    private byte[] process(boolean read, int channel, int address, byte[] data, int size) {
        byte[] answer = new byte[read ? size : 0];
        switch (channel) {
            case 0:
                if (mode != Mode.OPERATE || !interleaved()) {
                    throw new AssertionError("No process data expected");
                }
                for (int i = 0; i < 2; i++) {
                    if (read && address + i < input.length) {
                        answer[i] = input[address + i];
                    } else if (!read && address + i < output.length) {
                        output[address + i] = data[i];
                    } else if (!read && data[i] != 0) {
                        throw new AssertionError("Padding");
                    }
                }
                break;
            case 1:
                if (read) {
                    answer[0] = page[address];
                } else if (address == 0) {
                    command(data[0] & 0xFF);
                } else {
                    page[address] = data[0];
                }
                break;
            case 2:
                if (read) {
                    answer[0] = eventMemory[address];
                } else {
                    eventMemory[0] = 0;
                }
                break;
            case 3:
                if (read) {
                    readIsdu(address, answer);
                } else {
                    writeIsdu(address, data);
                }
                break;
            default:
                break;
        }
        return answer;
    }

    private void command(int command) {
        switch (command) {
            case 0x5A:
                mode = Mode.SIO;
                break;
            case 0x98:
                outputsActive = true;
                break;
            case 0x99:
                mode = Mode.OPERATE;
                outputsActive = false;
                break;
            case 0x9A:
                mode = Mode.PREOPERATE;
                break;
            default:
                break;
        }
    }

    private void writeIsdu(int flowControl, byte[] data) {
        if (flowControl == 0x10) {
            isduRequest.reset();
        } else if (flowControl != (isduRequest.size() / data.length & 0x0F)) {
            throw new AssertionError("Segment " + flowControl + " after " + isduRequest.size() + " octets");
        }
        isduRequest.write(data, 0, data.length);
        byte[] request = isduRequest.toByteArray();
        int length = request[0] & 0x0F;
        if (length == 1) {
            length = request.length < 2 ? Integer.MAX_VALUE : request[1] & 0xFF;
        }
        if (request.length >= length) {
            busy = busyAnswers;
            isduResponse = answer(Arrays.copyOf(request, length));
        }
    }

    private void readIsdu(int flowControl, byte[] answer) {
        if (flowControl == 0x11 || flowControl == 0x1F || isduResponse == null) {
            isduResponse = null;
            segment = 0;
            return;
        }
        if (flowControl == 0x10) {
            segment = 0;
            if (busy > 0) {
                busy--;
                answer[0] = 1;
                return;
            }
        } else if (flowControl != (segment + 1 & 0x0F)) {
            throw new AssertionError("Segment " + flowControl + " after " + segment);
        } else {
            segment++;
        }
        int offset = segment * answer.length;
        System.arraycopy(isduResponse, offset, answer, 0, Math.min(answer.length, isduResponse.length - offset));
    }

    private int segment;

    private byte[] answer(byte[] request) {
        int parity = 0;
        for (byte octet : request) {
            parity ^= octet;
        }
        if (parity != 0) {
            throw new AssertionError("Checksum of " + toHex(request, request.length));
        }
        int service = request[0] >> 4 & 0x0F;
        int start = (request[0] & 0x0F) == 1 ? 2 : 1;
        int format = service & 7;
        int index = request[start] & 0xFF;
        int subindex = format >= 2 ? request[start + 1] & 0xFF : 0;
        if (format == 3) {
            index = index << 8 | subindex;
            subindex = request[start + 2] & 0xFF;
        }
        int key = index << 8 | subindex;
        boolean read = service >= 8;
        if (!parameters.containsKey(key)) {
            return isdu(read ? 0x0C : 0x04, new byte[] {(byte) 0x80, 0x11});
        }
        if (read) {
            return isdu(0x0D, parameters.get(key));
        }
        parameters.put(key, Arrays.copyOfRange(request, start + format, request.length - 1));
        return isdu(0x05, new byte[0]);
    }

    private static byte[] isdu(int service, byte[] data) {
        boolean extended = data.length > 13;
        int header = extended ? 2 : 1;
        byte[] result = new byte[header + data.length + 1];
        result[0] = (byte) (service << 4 | (extended ? 1 : result.length));
        if (extended) {
            result[1] = (byte) result.length;
        }
        System.arraycopy(data, 0, result, header, data.length);
        for (int i = 0; i < result.length - 1; i++) {
            result[result.length - 1] ^= result[i];
        }
        return result;
    }

    @Override
    public boolean isOpen() {
        return listener != null;
    }

    @Override
    public void close() {
        listener = null;
    }

}
