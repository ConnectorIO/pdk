// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wired;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.RingBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusHandler;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.decoder.MBusTelegramDecoder;
import org.connectorio.pdk.mbus.protocol.MBusFrame;
import org.connectorio.pdk.mbus.protocol.MBusFrameLong;
import org.connectorio.pdk.mbus.protocol.MBusFrameShort;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.transport.MBusTransport;
import org.connectorio.pdk.mbus.transport.ReceiveBuffer;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.TimeUnit;

/**
 * Master of a wired M-Bus. All calls block until the meter answered, the handler is called by the same thread. There can
 * be only one conversation at a time, so calls of several threads are done one after the other.
 *
 * <p>Methods return {@link MBusResult#TIMEOUT} if the meter does not answer and throw an exception if the transport
 * fails.</p>
 */
public final class MBusMaster implements Closeable {

    private static final int SND_NKE = 0x40;
    private static final int SND_UD = 0x53;
    private static final int REQ_UD2 = 0x5B;
    private static final int FRAME_COUNT_BIT = 0x20;
    private static final int PRIMARY_MESSAGE = 0x40;
    private static final int FUNCTION_MASK = 0x0F;
    private static final int RSP_UD = 0x08;

    // Address used after a meter was selected by its secondary address
    private static final int SELECTED_DEVICE = 0xFD;
    // Every connected meter answers
    private static final int ANY_DEVICE = 0xFE;
    private static final int MAXIMUM_DEVICE = 250;

    private static final int CI_SELECTION = 0x52;
    // CI fields to change the baud rate
    private static final int CI_BAUD_RATE = 0xB8;
    private static final int[] BAUD_RATES = {300, 600, 1200, 2400, 4800, 9600, 19200, 38400};

    private static final int ACKNOWLEDGE = 0xE5;
    private static final int SHORT_FRAME = 0x10;
    private static final int LONG_FRAME = 0x68;
    private static final int STOP = 0x16;

    private static final int MAXIMUM_FRAME = 255 + 6;
    private static final int BUFFER_SIZE = 1024;
    private static final int MAXIMUM_TELEGRAMS = 64;

    private final MBusTransport transport;
    private final MBusTelegramDecoder decoder;
    private final ReceiveBuffer input = new ReceiveBuffer(BUFFER_SIZE);

    private final byte[] received = new byte[MAXIMUM_FRAME];
    private final ReadBuffer readBuffer = new ReadBuffer();
    private final WriteBuffer writeBuffer = new WriteBuffer(MAXIMUM_FRAME);
    private final MBusFrame request = new MBusFrame();
    private final MBusFrame response = new MBusFrame();
    private final MBusTelegram telegram = new MBusTelegram();
    private final byte[] selection = new byte[8];
    // Something was received which is not a valid frame, for example responses of several meters at once
    private boolean disturbed;

    // Next frame count bit by primary address, valid only for meters which had a link reset.
    private final boolean[] linkReady = new boolean[256];
    private final boolean[] frameCountBits = new boolean[256];

    private volatile long responseTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(500);
    private volatile int retries = 2;

    public MBusMaster(MBusTransport transport, MBusKeyStore keyStore) {
        this.transport = transport;
        decoder = new MBusTelegramDecoder(keyStore);
    }

    /**
     * @param milliseconds how long to wait for the response, or for the rest of it once it began. Default is 500 ms.
     */
    public MBusMaster setResponseTimeout(long milliseconds) {
        if (milliseconds <= 0) {
            throw new IllegalArgumentException("Invalid timeout " + milliseconds);
        }
        responseTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(milliseconds);
        return this;
    }

    /**
     * @param retries how often a request is repeated. Default is 2, as recommended by the standard.
     */
    public MBusMaster setRetries(int retries) {
        if (retries < 0) {
            throw new IllegalArgumentException("Invalid number of retries " + retries);
        }
        this.retries = retries;
        return this;
    }

    /**
     * Makes a format of compact frames known, see {@link MBusTelegramDecoder#learnFormat}.
     */
    public synchronized MBusMaster learnFormat(byte[] compactFrameFormat) {
        decoder.learnFormat(compactFrameFormat);
        return this;
    }

    public void open() throws IOException {
        transport.open(input);
    }

    /**
     * Resets the link (SND_NKE). It is done automatically before the first readout of a meter, and can be used to find
     * out if there is a meter.
     */
    public synchronized MBusResult reset(int primaryAddress) throws IOException {
        checkAddress(primaryAddress);
        linkReady[primaryAddress] = false;
        MBusFrameShort frame = request.selectShort();
        frame.setControl(SND_NKE);
        frame.setAddress(primaryAddress);
        MBusResult result = exchange(MBusFrame.Case.ACKNOWLEDGE, primaryAddress);
        if (result == MBusResult.OK) {
            linkReady[primaryAddress] = true;
            frameCountBits[primaryAddress] = true;
        }
        return result;
    }

    /**
     * Reads all telegrams of a meter.
     *
     * @param primaryAddress 0 to 250, or 254 if there is only one meter.
     * @return OK if everything was received. Telegrams passed to the handler before a failure are valid.
     */
    public synchronized MBusResult read(int primaryAddress, MBusHandler handler) throws IOException {
        checkAddress(primaryAddress);
        if (!linkReady[primaryAddress]) {
            MBusResult result = reset(primaryAddress);
            if (result != MBusResult.OK) {
                return result;
            }
        }
        return readTelegrams(primaryAddress, handler);
    }

    /**
     * Selects a meter by its secondary address and reads all telegrams.
     *
     * @param secondaryAddress may contain wildcards, see {@link MBusAddress#parse}. It has to match a single meter.
     */
    public synchronized MBusResult read(MBusAddress secondaryAddress, MBusHandler handler) throws IOException {
        MBusResult result = select(secondaryAddress);
        return result == MBusResult.OK ? readTelegrams(SELECTED_DEVICE, handler) : result;
    }

    /**
     * Finds all meters which support secondary addresses. Meters are not changed, but the bus is busy for a while: up to
     * ten requests are needed for each digit in which identification numbers differ, and most of them time out.
     *
     * @param handler receives the first telegram of each meter. If there is a meter but its telegram is not available
     *     {@link MBusHandler#onRejected} is called, with {@link MBusResult#TIMEOUT} if several meters have the same
     *     identification number. Its address may contain wildcards then.
     */
    public synchronized void search(MBusHandler handler) throws IOException {
        search(0xFFFFFFFFL, 28, handler);
        // Nobody has to remain selected, there is no response if this is the case already
        MBusFrameShort frame = request.selectShort();
        frame.setControl(SND_NKE);
        frame.setAddress(SELECTED_DEVICE);
        request.serialize(writeBuffer.clear());
        transport.write(writeBuffer.array(), 0, writeBuffer.bytePosition());
    }

    /**
     * @param shift position of the first wildcard, negative if there is none
     */
    private void search(long identificationNumber, int shift, MBusHandler handler) throws IOException {
        MBusAddress address = new MBusAddress().set(identificationNumber, 0xFFFF, 0xFF, 0xFF);
        disturbed = false;
        MBusResult result = select(address);
        if (result == MBusResult.TIMEOUT && !disturbed) {
            return;
        }
        if (result == MBusResult.OK) {
            result = readTelegram(SELECTED_DEVICE);
            if (result == MBusResult.OK) {
                handler.onTelegram(telegram);
                return;
            }
            if (result != MBusResult.TIMEOUT) {
                // The frame was valid, so there is a single meter
                handler.onRejected(result, telegram.getAddress() == null ? address : telegram.getAddress());
                return;
            }
        }
        if (shift < 0) {
            handler.onRejected(MBusResult.TIMEOUT, address);
            return;
        }
        for (long digit = 0; digit < 10; digit++) {
            search(identificationNumber & ~(0x0FL << shift) | digit << shift, shift - 4, handler);
        }
    }

    private MBusResult select(MBusAddress secondaryAddress) throws IOException {
        long id = secondaryAddress.getIdentificationNumber();
        for (int i = 0; i < 4; i++) {
            selection[i] = (byte) (id >> 8 * i);
        }
        selection[4] = (byte) secondaryAddress.getManufacturerCode();
        selection[5] = (byte) (secondaryAddress.getManufacturerCode() >> 8);
        selection[6] = (byte) secondaryAddress.getVersion();
        selection[7] = (byte) secondaryAddress.getDeviceTypeCode();
        MBusResult result = sendUserData(SELECTED_DEVICE, CI_SELECTION, selection.length);
        frameCountBits[SELECTED_DEVICE] = true;
        return result;
    }

    /**
     * Tells a meter to use another baud rate and changes the one of the transport afterwards. Meters which are not
     * addressed keep theirs and can't be reached until it is changed back with {@link MBusTransport#setBaudRate}.
     */
    public synchronized MBusResult changeBaudRate(int primaryAddress, int baudRate) throws IOException {
        checkAddress(primaryAddress);
        for (int i = 0; i < BAUD_RATES.length; i++) {
            if (BAUD_RATES[i] == baudRate) {
                MBusResult result = sendUserData(primaryAddress, CI_BAUD_RATE + i, 0);
                if (result == MBusResult.OK) {
                    transport.setBaudRate(baudRate);
                }
                return result;
            }
        }
        throw new IllegalArgumentException("Baud rate " + baudRate + " is not a part of the standard");
    }

    private static void checkAddress(int primaryAddress) {
        if (primaryAddress < 0 || primaryAddress > MAXIMUM_DEVICE && primaryAddress != ANY_DEVICE) {
            throw new IllegalArgumentException("Primary address " + primaryAddress + " can't be assigned to a meter");
        }
    }

    /**
     * @param length number of bytes of the selection to be sent
     */
    private MBusResult sendUserData(int address, int controlInformation, int length) throws IOException {
        MBusFrameLong frame = request.selectLong();
        frame.setControl(SND_UD);
        frame.setAddress(address);
        frame.getUserData().setControlInformation(controlInformation);
        frame.getUserData().selectNoHeader().getData().set(selection, 0, length);
        return exchange(MBusFrame.Case.ACKNOWLEDGE, address);
    }

    private MBusResult readTelegrams(int address, MBusHandler handler) throws IOException {
        // Start all over with a link reset unless everything went well
        linkReady[address] = false;
        for (int count = 0; count < MAXIMUM_TELEGRAMS; count++) {
            MBusResult result = readTelegram(address);
            if (result == MBusResult.OK) {
                handler.onTelegram(telegram);
                if (!telegram.isMoreRecordsFollow()) {
                    linkReady[address] = true;
                    return result;
                }
            } else if (result != MBusResult.INCOMPLETE) {
                return result;
            }
        }
        // There is no meter with that many telegrams, it does not respect the frame count bit
        return MBusResult.MALFORMED;
    }

    private MBusResult readTelegram(int address) throws IOException {
        MBusFrameShort frame = request.selectShort();
        frame.setControl(REQ_UD2 | (frameCountBits[address] ? FRAME_COUNT_BIT : 0));
        frame.setAddress(address);
        MBusResult result = exchange(MBusFrame.Case.LONG, address);
        if (result != MBusResult.OK) {
            return result;
        }
        // The meter repeats the last telegram unless this bit changes
        frameCountBits[address] = !frameCountBits[address];
        // User data starts after both start bytes, both lengths, control and address
        return decoder.decode(received, 6, response.getLong().getFrameLength() - 2, null, address, telegram);
    }

    private MBusResult exchange(MBusFrame.Case expected, int address) throws IOException {
        request.serialize(writeBuffer.clear());
        for (int attempt = 0; attempt <= retries; attempt++) {
            // Late responses would be taken for the one of this request
            input.getBuffer().clear();
            transport.write(writeBuffer.array(), 0, writeBuffer.bytePosition());
            MBusResult result = awaitResponse(expected, address);
            if (result != MBusResult.TIMEOUT) {
                return result;
            }
        }
        return MBusResult.TIMEOUT;
    }

    private MBusResult awaitResponse(MBusFrame.Case expected, int address) throws IOException {
        RingBuffer data = input.getBuffer();
        // Noise must not keep the bus busy forever
        int limit = BUFFER_SIZE;
        while (limit > 0) {
            int needed = findFrame(data);
            int available = data.available();
            if (needed > available) {
                if (!data.await(available + 1, System.nanoTime() + responseTimeoutNanos)) {
                    input.checkFailure();
                    if (data.isClosed()) {
                        throw new IOException("Closed");
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException("Interrupted while waiting for a response");
                    }
                    if (available == 0) {
                        return MBusResult.TIMEOUT;
                    }
                    // What looks like the beginning of a frame is none, the actual one might be behind
                    disturbed = true;
                    data.skip(1);
                    limit--;
                }
                continue;
            }
            data.copyTo(received, 0, needed);
            data.skip(needed);
            limit -= needed;
            try {
                response.parse(readBuffer.wrap(received, 0, needed));
            } catch (ParseException e) {
                // Checksums inside of the frame are verified first, a disturbed byte is noticed by them as well
                if (e.getReason() == ParseException.Reason.CHECKSUM_MISMATCH || e.getReason() == ParseException.Reason.VALIDATION_FAILED) {
                    disturbed = true;
                    continue;
                }
                return MBusResult.MALFORMED;
            }
            // Everything else is the echo of our own request, which depends on the level converter
            if (response.getCase() == expected && (expected != MBusFrame.Case.LONG || isResponse(response.getLong(), address))) {
                return MBusResult.OK;
            }
        }
        return MBusResult.TIMEOUT;
    }

    private static boolean isResponse(MBusFrameLong frame, int address) {
        return (frame.getControl() & PRIMARY_MESSAGE) == 0 && (frame.getControl() & FUNCTION_MASK) == RSP_UD
            && (address == SELECTED_DEVICE || address == ANY_DEVICE || frame.getAddress() == address);
    }

    /**
     * Drops everything which can't be the beginning of a frame.
     *
     * @return size of the frame at the beginning of the buffer, or a number of bytes needed to find it out.
     */
    private int findFrame(RingBuffer data) {
        for (int available = data.available(); available > 0; available--) {
            switch (data.peek(0)) {
                case ACKNOWLEDGE:
                    return 1;
                case SHORT_FRAME:
                    if (available < 5 || data.peek(4) == STOP) {
                        return 5;
                    }
                    break;
                case LONG_FRAME: {
                    if (available < 4) {
                        return 4;
                    }
                    int length = data.peek(1);
                    if (length >= 3 && data.peek(2) == length && data.peek(3) == LONG_FRAME) {
                        if (available < length + 6 || data.peek(length + 5) == STOP) {
                            return length + 6;
                        }
                    }
                    break;
                }
                default:
                    break;
            }
            disturbed = true;
            data.skip(1);
        }
        return 1;
    }

    @Override
    public void close() throws IOException {
        // The transport might be waiting for space in the buffer
        input.getBuffer().close();
        transport.close();
    }

}
