// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.ReusableList;
import org.connectorio.pdk.buffer.RingBuffer;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusHandler;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.decoder.MBusTelegramDecoder;
import org.connectorio.pdk.mbus.protocol.MBusLinkAddress;
import org.connectorio.pdk.mbus.protocol.WMBusBlock;
import org.connectorio.pdk.mbus.protocol.WMBusFrameFormatA;
import org.connectorio.pdk.mbus.protocol.WMBusFrameFormatB;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.transport.ReceiveBuffer;
import org.connectorio.pdk.transport.Transport;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Receives telegrams of wireless meters. It has no thread on its own: the application calls {@link #poll} or
 * {@link #run} from a thread of its choice, the handler is called by the same one.
 */
public final class WMBusReceiver implements Closeable {

    // The longest frame has 255 bytes, its CRC fields and what the receiver adds
    private static final int MAXIMUM_TRAILING_BYTES = 64;
    private static final int MAXIMUM_FRAME = 256 + 2 * 17 + MAXIMUM_TRAILING_BYTES;
    private static final int BUFFER_SIZE = 4096;

    // The bytes of a frame are handed over at once. A frame which does not get complete was none.
    private static final long STALE_NANOS = TimeUnit.MILLISECONDS.toNanos(200);

    // Messages of meters: RSP-UD (including ACD and DFC), SND-NR, SND-IR, ACC-NR and ACC-DMD
    private static final boolean[] METER_CONTROL_FIELDS = flags(0x08, 0x18, 0x28, 0x38, 0x44, 0x46, 0x47, 0x48);
    // The others: ACK, SND-NKE, SND-UD, SND-UD2, REQ-UD1 and REQ-UD2
    private static final boolean[] OTHER_CONTROL_FIELDS = flags(0x00, 0x10, 0x20, 0x30, 0x40, 0x43, 0x53, 0x73, 0x5A, 0x7A, 0x5B, 0x7B);

    private final Transport transport;
    private final WMBusFrameFormat format;
    private final int trailingBytes;
    private final MBusHandler handler;
    private final MBusTelegramDecoder decoder;

    private final ReceiveBuffer input = new ReceiveBuffer(BUFFER_SIZE);
    private final byte[] frame = new byte[MAXIMUM_FRAME];
    private final byte[] content = new byte[256];
    private final ReadBuffer buffer = new ReadBuffer();
    private final WMBusFrameFormatA formatA = new WMBusFrameFormatA();
    private final WMBusFrameFormatB formatB = new WMBusFrameFormatB();
    private final MBusLinkAddress linkAddress = new MBusLinkAddress();
    private final MBusAddress sender = new MBusAddress();
    private final MBusTelegram telegram = new MBusTelegram();
    private int contentLength;

    private int lastAvailable;
    private long lastProgress;
    private volatile long checksumErrors;

    public WMBusReceiver(WMBusTransport transport, MBusKeyStore keyStore, MBusHandler handler) {
        this(transport, transport.getFrameFormat(), transport.getTrailingBytes(), keyStore, handler);
    }

    /**
     * For any other source of frames.
     *
     * @param trailingBytes number of bytes the receiver adds to each frame, for example the signal strength.
     */
    public WMBusReceiver(Transport transport, WMBusFrameFormat format, int trailingBytes, MBusKeyStore keyStore, MBusHandler handler) {
        if (trailingBytes < 0 || trailingBytes > MAXIMUM_TRAILING_BYTES) {
            throw new IllegalArgumentException("Invalid number of trailing bytes " + trailingBytes);
        }
        this.transport = transport;
        this.format = format;
        this.trailingBytes = trailingBytes;
        this.handler = handler;
        decoder = new MBusTelegramDecoder(keyStore);
    }

    /**
     * Makes a format of compact frames known, see {@link MBusTelegramDecoder#learnFormat}. To be called before the first
     * telegram is received.
     */
    public WMBusReceiver learnFormat(byte[] compactFrameFormat) {
        decoder.learnFormat(compactFrameFormat);
        return this;
    }

    public void open() throws IOException {
        transport.open(input);
    }

    /**
     * Receives until the receiver is closed or the thread is interrupted.
     */
    public void run() throws IOException {
        while (!Thread.currentThread().isInterrupted()) {
            if (poll(1000) == MBusResult.DISCONNECTED) {
                return;
            }
        }
    }

    /**
     * Waits for a frame of a meter and calls the handler.
     *
     * @return what happened to the frame, {@link MBusResult#TIMEOUT} if there was none or
     * {@link MBusResult#DISCONNECTED} after {@link #close()}.
     * @throws IOException if the transport failed
     */
    public MBusResult poll(long timeoutMillis) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        RingBuffer data = input.getBuffer();
        while (true) {
            int size = findFrame(data);
            if (size < 0 || size > data.available()) {
                if (!awaitData(data, size, deadline)) {
                    input.checkFailure();
                    return data.isClosed() ? MBusResult.DISCONNECTED : MBusResult.TIMEOUT;
                }
                continue;
            }
            data.copyTo(frame, 0, size);
            if (!readContent(size - trailingBytes)) {
                checksumErrors = checksumErrors + 1;
                data.skip(1);
                continue;
            }
            data.skip(size);
            if (METER_CONTROL_FIELDS[content[0] & 0xFF]) {
                return handle(size);
            }
        }
    }

    /**
     * There is no start delimiter, the control field is used to verify that the length field is really one.
     *
     * @return size of the frame at the beginning of the buffer including trailing bytes, -1 if there are not enough data.
     */
    private int findFrame(RingBuffer data) {
        while (data.available() >= 2) {
            int size = format.getSize(data.peek(0));
            int control = data.peek(1);
            if (size > 0 && (METER_CONTROL_FIELDS[control] || OTHER_CONTROL_FIELDS[control])) {
                return size + trailingBytes;
            }
            data.skip(1);
        }
        return -1;
    }

    /**
     * Waits until there are more data. Gives up on a frame which remains incomplete.
     *
     * @return false if there is no reason to continue
     */
    private boolean awaitData(RingBuffer data, int size, long deadline) {
        int available = data.available();
        long now = System.nanoTime();
        if (available != lastAvailable) {
            lastAvailable = available;
            lastProgress = now;
        }
        long limit = deadline;
        if (size > 0) {
            long staleAt = lastProgress + STALE_NANOS;
            if (now - staleAt >= 0) {
                data.skip(1);
                return true;
            }
            if (staleAt - deadline < 0) {
                limit = staleAt;
            }
        }
        if (data.await(available + 1, limit)) {
            return true;
        }
        return !data.isClosed() && !Thread.currentThread().isInterrupted() && System.nanoTime() - deadline < 0;
    }

    /**
     * Verifies and removes the CRC fields.
     */
    private boolean readContent(int size) {
        contentLength = 0;
        try {
            switch (format) {
                case A:
                    formatA.parse(buffer.wrap(frame, 0, size));
                    append(formatA.getHeader().getData());
                    ReusableList<WMBusBlock> blocks = formatA.getBlocks();
                    for (int i = 0; i < blocks.size(); i++) {
                        append(blocks.get(i).getData());
                    }
                    break;
                case B:
                    formatB.parse(buffer.wrap(frame, 0, size));
                    append(formatB.getData());
                    if (formatB.hasBlock3()) {
                        append(formatB.getBlock3().getData());
                    }
                    break;
                default:
                    contentLength = size - 1;
                    System.arraycopy(frame, 1, content, 0, contentLength);
                    break;
            }
            linkAddress.parse(buffer.wrap(content, 1, 8));
            return true;
        } catch (ParseException e) {
            return false;
        }
    }

    private void append(ByteSlice data) {
        data.copyTo(content, contentLength);
        contentLength += data.length();
    }

    private MBusResult handle(int size) {
        sender.set(linkAddress);
        MBusResult result = decoder.decode(content, 9, contentLength - 9, sender, sender.toLong(), telegram);
        if (result == MBusResult.OK) {
            telegram.getTrailer().set(frame, size - trailingBytes, trailingBytes);
            handler.onTelegram(telegram);
        } else {
            handler.onRejected(result, sender);
        }
        return result;
    }

    /**
     * @return number of candidates which turned out to be damaged, or not to be a frame at all.
     */
    public long getChecksumErrors() {
        return checksumErrors;
    }

    /**
     * Can be called by any thread.
     */
    @Override
    public void close() throws IOException {
        // The transport might be waiting for space in the buffer
        input.getBuffer().close();
        transport.close();
    }

    private static boolean[] flags(int... values) {
        boolean[] result = new boolean[256];
        for (int value : values) {
            result[value] = true;
        }
        return result;
    }

}
