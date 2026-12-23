// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.RingBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.iolink.protocol.IOLinkChannel;
import org.connectorio.pdk.iolink.protocol.IOLinkDeviceMessage;
import org.connectorio.pdk.iolink.protocol.IOLinkDirectParameters;
import org.connectorio.pdk.iolink.protocol.IOLinkEvent;
import org.connectorio.pdk.iolink.protocol.IOLinkEventMode;
import org.connectorio.pdk.iolink.protocol.IOLinkEventType;
import org.connectorio.pdk.iolink.protocol.IOLinkFlowControl;
import org.connectorio.pdk.iolink.protocol.IOLinkIsdu;
import org.connectorio.pdk.iolink.protocol.IOLinkIsduBody;
import org.connectorio.pdk.iolink.protocol.IOLinkMSequenceType;
import org.connectorio.pdk.iolink.protocol.IOLinkMasterCommand;
import org.connectorio.pdk.iolink.protocol.IOLinkMasterMessage;
import org.connectorio.pdk.iolink.protocol.IOLinkStatusCode;
import org.connectorio.pdk.iolink.transport.IOLinkTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Master of a single port. All calls block until the device answered and are done by the calling thread, calls of
 * several threads one after the other. There is no thread which keeps the cycle: process data is exchanged when
 * {@link #exchange()} is called, and by all other calls while the device operates.
 *
 * <p>Methods throw an exception only if the transport fails. A message is repeated twice if it is not answered properly.
 * The communication is considered lost after that, and {@link #connect()} is needed to continue.</p>
 */
public final class IOLinkMaster implements Closeable {

    private static final int MASTER_COMMAND = 0x00;
    private static final int MASTER_CYCLE_TIME = 0x01;
    private static final int FIRST_READABLE_PARAMETER = 0x02;
    private static final int LAST_READABLE_PARAMETER = 0x0D;
    private static final int PAGE_SIZE = 16;
    private static final int MAXIMUM_ADDRESS = 0x1F;

    private static final int STATUS_CODE = 0x00;
    private static final int MAXIMUM_EVENTS = 6;
    private static final int EVENT_SIZE = 3;

    // Events without details by bit of the status code
    private static final int[] LEGACY_EVENTS = {0xFF80, 0xFF80, 0x6320, 0xFF80, 0xFF10};
    private static final int INSTANCE_APPLICATION = 4;

    private static final int MAXIMUM_CYCLE_MICROS = 132_800;
    private static final int INTERLEAVED_DATA = 2;
    private static final int MAXIMUM_DATA = 32;
    private static final int MAXIMUM_ISDU = 238;
    private static final int LONGEST_SHORT_ISDU = 15;
    // Sent in place of an ISDU if there is none (yet)
    private static final int ISDU_NO_SERVICE = 0x00;
    private static final int ISDU_BUSY = 0x01;

    private static final int RETRIES = 2;
    private static final int WAKE_UP_ATTEMPTS = 3;
    private static final int WAKE_UP_DELAY_MILLIS = 50;
    // The device returns to standard IO mode 60 ms after the wake-up request at the earliest
    private static final long PROBE_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(30);
    private static final int FALLBACK_DELAY_MILLIS = 500;
    private static final IOLinkSpeed[] SPEEDS = {IOLinkSpeed.COM3, IOLinkSpeed.COM2, IOLinkSpeed.COM1};

    private final IOLinkTransport transport;
    private final Input input = new Input();

    private final byte[] received = new byte[2 * MAXIMUM_DATA + 1];
    private final ReadBuffer readBuffer = new ReadBuffer();
    private final WriteBuffer writeBuffer = new WriteBuffer(2 * MAXIMUM_DATA + 2);
    private final IOLinkMasterMessage request = new IOLinkMasterMessage();
    private final IOLinkDeviceMessage response = new IOLinkDeviceMessage();
    private int expectedOnRequestData;
    private int expectedProcessData;

    private final byte[] segment = new byte[MAXIMUM_DATA];
    private final byte[] isduData = new byte[MAXIMUM_ISDU + MAXIMUM_DATA];
    private final ReadBuffer isduInput = new ReadBuffer();
    private final WriteBuffer isduOutput = new WriteBuffer(MAXIMUM_ISDU);
    private final IOLinkIsdu isduRequest = new IOLinkIsdu();
    private final IOLinkIsdu isduResponse = new IOLinkIsdu();

    private final byte[] eventData = new byte[EVENT_SIZE];
    private final IOLinkEvent event = new IOLinkEvent();
    private final IOLinkStatusCode statusCode = new IOLinkStatusCode();

    private final byte[] page = new byte[PAGE_SIZE];
    private final IOLinkDirectParameters parameters = new IOLinkDirectParameters();

    private final byte[] inputData = new byte[MAXIMUM_DATA];
    private final ByteSlice inputSlice = new ByteSlice();
    private final byte[] outputData = new byte[MAXIMUM_DATA];
    private boolean inputValid;
    private boolean outputValid;
    private boolean outputAnnounced;
    private boolean eventPending;

    private volatile IOLinkState state = IOLinkState.DISCONNECTED;
    private volatile IOLinkSpeed speed = IOLinkSpeed.COM3;
    private MessageFormat format = MessageFormat.STARTUP;
    private int errorCode;
    private long lastMessage;
    private long cycleNanos;
    private int requestedCycleMicros;

    private volatile long responseTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(100);
    private volatile long parameterTimeoutNanos = TimeUnit.SECONDS.toNanos(5);

    public IOLinkMaster(IOLinkTransport transport) {
        this.transport = transport;
    }

    /**
     * @param milliseconds how long to wait for an answer, in addition to the time needed for the transmission. It covers
     *     delays of drivers and USB adapters, the device itself answers within 10 bit times. Default is 100 ms. At most
     *     30 ms are used while looking for the speed of the device.
     */
    public IOLinkMaster setResponseTimeout(long milliseconds) {
        responseTimeoutNanos = nanos(milliseconds);
        return this;
    }

    /**
     * @param milliseconds how long the device may take to process access to a parameter. Default is 5 seconds.
     */
    public IOLinkMaster setParameterTimeout(long milliseconds) {
        parameterTimeoutNanos = nanos(milliseconds);
        return this;
    }

    /**
     * Sets the cycle time which is announced to the device by {@link #operate()}, some devices use it to supervise the
     * communication. Choose one which is kept by the calls of {@link #exchange()} and by the port. The shortest one
     * possible for the device is used if it is longer, which is the default as well.
     *
     * @param microseconds at most 132800, rounded up to the next value which can be transmitted
     */
    public synchronized IOLinkMaster setCycleTime(int microseconds) {
        if (microseconds < 0 || microseconds > MAXIMUM_CYCLE_MICROS) {
            throw new IllegalArgumentException("Invalid cycle time " + microseconds);
        }
        requestedCycleMicros = microseconds;
        return this;
    }

    private static long nanos(long milliseconds) {
        if (milliseconds <= 0) {
            throw new IllegalArgumentException("Invalid timeout " + milliseconds);
        }
        return TimeUnit.MILLISECONDS.toNanos(milliseconds);
    }

    public void open() throws IOException {
        transport.open(input);
    }

    /**
     * Wakes the device up, finds out its speed and reads the direct parameters. The device is in state
     * {@link IOLinkState#PREOPERATE} afterwards, or {@link IOLinkState#STARTUP} if it has revision 1.0.
     */
    public synchronized IOLinkResult connect() throws IOException {
        if (state != IOLinkState.DISCONNECTED) {
            disconnect();
            sleep(FALLBACK_DELAY_MILLIS);
        }
        if (!establish()) {
            return IOLinkResult.TIMEOUT;
        }
        state = IOLinkState.STARTUP;
        for (int address = FIRST_READABLE_PARAMETER; address <= LAST_READABLE_PARAMETER; address++) {
            IOLinkResult result = transact(true, IOLinkChannel.PAGE, address);
            if (result != IOLinkResult.OK) {
                return result;
            }
            page[address] = response.getOnRequestData().get(0);
        }
        try {
            parameters.parse(readBuffer.wrap(page, 0, page.length));
        } catch (ParseException e) {
            state = IOLinkState.DISCONNECTED;
            return IOLinkResult.MALFORMED;
        }
        if (MessageFormat.isLegacy(parameters)) {
            return IOLinkResult.OK;
        }
        IOLinkResult result = sendCommand(IOLinkMasterCommand.MASTER_IDENT);
        if (result == IOLinkResult.OK) {
            result = sendCommand(IOLinkMasterCommand.DEVICE_PREOPERATE);
        }
        if (result == IOLinkResult.OK) {
            enter(IOLinkState.PREOPERATE, MessageFormat.preoperate(parameters));
        }
        return result;
    }

    private boolean establish() throws IOException {
        eventPending = false;
        inputValid = false;
        outputValid = false;
        outputAnnounced = false;
        Arrays.fill(outputData, (byte) 0);
        enter(IOLinkState.DISCONNECTED, MessageFormat.STARTUP);
        for (int attempt = 0; attempt < WAKE_UP_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                sleep(WAKE_UP_DELAY_MILLIS);
            }
            transport.setSpeed(SPEEDS[attempt]);
            transport.wakeUp();
            // Another one is the first each time, the device could stop listening before it is the turn of the last one
            for (int i = 0; i < SPEEDS.length; i++) {
                IOLinkSpeed candidate = SPEEDS[(attempt + i) % SPEEDS.length];
                transport.setSpeed(candidate);
                speed = candidate;
                cycleNanos = candidate.nanosOfBits(format.recoveryBits());
                prepare(true, IOLinkChannel.PAGE, FIRST_READABLE_PARAMETER);
                if (attempt(Math.min(responseTimeoutNanos, PROBE_TIMEOUT_NANOS)) == IOLinkResult.OK) {
                    return true;
                }
            }
        }
        return false;
    }

    private void enter(IOLinkState newState, MessageFormat newFormat) {
        state = newState;
        format = newFormat;
        cycleNanos = speed.nanosOfBits(newFormat.recoveryBits());
        inputSlice.set(inputData, 0, newFormat.processDataIn);
    }

    /**
     * Starts the exchange of process data. Outputs are not valid until {@link #setOutput} is called.
     *
     * @return UNSUPPORTED if the device asks for messages which are not defined by the standard
     */
    public synchronized IOLinkResult operate() throws IOException {
        if (state == IOLinkState.OPERATE) {
            return IOLinkResult.OK;
        }
        if (state == IOLinkState.DISCONNECTED) {
            return IOLinkResult.WRONG_STATE;
        }
        MessageFormat operate = MessageFormat.operate(parameters);
        if (operate == null) {
            return IOLinkResult.UNSUPPORTED;
        }
        int sequenceMicros = (int) (speed.nanosOfBits(operate.sequenceBits()) / 1000) + 1;
        int cycleTime = encodeCycleTime(Math.max(requestedCycleMicros,
            Math.max(parameters.getMinCycleTime().getMicroseconds(), sequenceMicros)));
        IOLinkResult result = MessageFormat.isLegacy(parameters) ? IOLinkResult.OK
            : writeOctet(IOLinkChannel.PAGE, MASTER_CYCLE_TIME, cycleTime);
        if (result == IOLinkResult.OK) {
            result = sendCommand(IOLinkMasterCommand.DEVICE_OPERATE);
        }
        if (result == IOLinkResult.OK) {
            enter(IOLinkState.OPERATE, operate);
            cycleNanos = TimeUnit.MICROSECONDS.toNanos(decodeCycleTime(cycleTime));
        }
        return result;
    }

    /**
     * @return value which stands for the same time or the next longer one
     */
    static int encodeCycleTime(int microseconds) {
        if (microseconds <= 6300) {
            return Math.max(4, (microseconds + 99) / 100);
        } else if (microseconds <= 31_600) {
            return 0x40 | Math.max(0, microseconds - 6400 + 399) / 400;
        }
        return 0x80 | Math.min(63, Math.max(0, microseconds - 32_000 + 1599) / 1600);
    }

    static int decodeCycleTime(int value) {
        int multiplier = value & 0x3F;
        return value < 0x40 ? multiplier * 100 : value < 0x80 ? 6400 + multiplier * 400 : 32_000 + multiplier * 1600;
    }

    /**
     * Runs one cycle: receives inputs and transmits outputs. Waits before if the last one is not long enough ago for the
     * device. It takes several messages, one per cycle time, if the process data is interleaved.
     */
    public synchronized IOLinkResult exchange() throws IOException {
        if (state != IOLinkState.OPERATE) {
            return IOLinkResult.WRONG_STATE;
        }
        if (format.interleaved) {
            IOLinkResult result = exchangeInterleaved();
            if (result != IOLinkResult.OK) {
                return result;
            }
        }
        return exchangeOnRequestData();
    }

    /**
     * Reads all inputs and writes all outputs afterwards, two octets each. There is a message for on-request data after
     * each of them, the last one is left to the caller.
     */
    private IOLinkResult exchangeInterleaved() throws IOException {
        int in = format.processDataIn;
        int out = format.processDataOut;
        boolean valid = in > 0;
        for (int address = 0; address < in; address += INTERLEAVED_DATA) {
            IOLinkResult result = transact(true, IOLinkChannel.PROCESS, address);
            if (result != IOLinkResult.OK) {
                return result;
            }
            valid &= !response.isProcessDataInvalid();
            response.getProcessData().copyTo(inputData, address);
            if (address + INTERLEAVED_DATA < in || out > 0) {
                result = idle();
                if (result != IOLinkResult.OK) {
                    return result;
                }
            }
        }
        inputValid = valid;
        for (int address = 0; address < out; address += INTERLEAVED_DATA) {
            IOLinkResult result = transact(false, IOLinkChannel.PROCESS, address);
            if (result == IOLinkResult.OK && address + INTERLEAVED_DATA < out) {
                result = idle();
            }
            if (result != IOLinkResult.OK) {
                return result;
            }
        }
        return IOLinkResult.OK;
    }

    private IOLinkResult exchangeOnRequestData() throws IOException {
        if (outputValid != outputAnnounced && format.processDataOut > 0) {
            IOLinkResult result = sendCommand(outputValid ? IOLinkMasterCommand.PROCESS_DATA_OUTPUT_OPERATE : IOLinkMasterCommand.DEVICE_OPERATE);
            outputAnnounced = result == IOLinkResult.OK ? outputValid : outputAnnounced;
            return result;
        }
        return idle();
    }

    private IOLinkResult idle() throws IOException {
        return transact(true, IOLinkChannel.ISDU, IOLinkFlowControl.IDLE_1.getValue());
    }

    /**
     * @return process data received last, it changes with the next message. The layout is defined by the device.
     */
    public synchronized ByteSlice getInput() {
        return inputSlice;
    }

    /**
     * @return false if the device marked its process data as invalid, or if there is none yet
     */
    public synchronized boolean isInputValid() {
        return inputValid;
    }

    /**
     * Sets process data to be transmitted from now on, the device is told that it is valid by the next
     * {@link #exchange()}. Requires state {@link IOLinkState#OPERATE}.
     */
    public synchronized void setOutput(byte[] data, int offset, int length) {
        if (state != IOLinkState.OPERATE) {
            throw new IllegalStateException("The device does not operate");
        }
        if (length != format.processDataOut) {
            throw new IllegalArgumentException("The device has " + format.processDataOut + " octets of output data instead of " + length);
        }
        System.arraycopy(data, offset, outputData, 0, length);
        outputValid = true;
    }

    /**
     * Tells the device with the next {@link #exchange()} that it must not use the outputs any longer.
     */
    public synchronized void invalidateOutput() {
        outputValid = false;
    }

    /**
     * Reads a parameter.
     *
     * @param index 2 to 65535, devices refuse 0 and 1. Use {@link #readDirectParameter} for them.
     * @param subindex 0 for the whole parameter
     * @param target set to the value, which is valid until the next parameter is read or written
     */
    public synchronized IOLinkResult readParameter(int index, int subindex, ByteSlice target) throws IOException {
        checkParameter(index, subindex);
        IOLinkResult result = checkIsdu();
        if (result != IOLinkResult.OK) {
            return result;
        }
        if (index <= 0xFF && subindex == 0) {
            isduRequest.getBody().selectReadIndex().setIndex(index);
        } else if (index <= 0xFF) {
            isduRequest.getBody().selectReadIndexSubindex().setIndex(index);
            isduRequest.getBody().getReadIndexSubindex().setSubindex(subindex);
        } else {
            isduRequest.getBody().selectReadIndex16Subindex().setIndex(index);
            isduRequest.getBody().getReadIndex16Subindex().setSubindex(subindex);
        }
        result = transferIsdu();
        if (result != IOLinkResult.OK) {
            return result;
        }
        if (isduResponse.getBody().getCase() == IOLinkIsduBody.Case.READ_SUCCESS) {
            target.set(isduResponse.getBody().getReadSuccess().getData());
            return IOLinkResult.OK;
        }
        if (isduResponse.getBody().getCase() == IOLinkIsduBody.Case.READ_FAILURE) {
            errorCode = isduResponse.getBody().getReadFailure().getErrorCode() << 8 | isduResponse.getBody().getReadFailure().getAdditionalCode();
            return IOLinkResult.REJECTED;
        }
        return IOLinkResult.MALFORMED;
    }

    /**
     * Writes a parameter. It is up to the device whether the value is kept without power.
     *
     * @param index 0 to 65535
     * @param subindex 0 for the whole parameter
     * @param length at most 232 octets
     */
    public synchronized IOLinkResult writeParameter(int index, int subindex, byte[] data, int offset, int length) throws IOException {
        checkParameter(index, subindex);
        if (length < 0 || length > MAXIMUM_ISDU - 6) {
            throw new IllegalArgumentException("Invalid length " + length);
        }
        IOLinkResult result = checkIsdu();
        if (result != IOLinkResult.OK) {
            return result;
        }
        if (index <= 0xFF && subindex == 0) {
            isduRequest.getBody().selectWriteIndex().setIndex(index);
            isduRequest.getBody().getWriteIndex().getData().set(data, offset, length);
        } else if (index <= 0xFF) {
            isduRequest.getBody().selectWriteIndexSubindex().setIndex(index);
            isduRequest.getBody().getWriteIndexSubindex().setSubindex(subindex);
            isduRequest.getBody().getWriteIndexSubindex().getData().set(data, offset, length);
        } else {
            isduRequest.getBody().selectWriteIndex16Subindex().setIndex(index);
            isduRequest.getBody().getWriteIndex16Subindex().setSubindex(subindex);
            isduRequest.getBody().getWriteIndex16Subindex().getData().set(data, offset, length);
        }
        result = transferIsdu();
        if (result != IOLinkResult.OK) {
            return result;
        }
        if (isduResponse.getBody().getCase() == IOLinkIsduBody.Case.WRITE_SUCCESS) {
            return IOLinkResult.OK;
        }
        if (isduResponse.getBody().getCase() == IOLinkIsduBody.Case.WRITE_FAILURE) {
            errorCode = isduResponse.getBody().getWriteFailure().getErrorCode() << 8 | isduResponse.getBody().getWriteFailure().getAdditionalCode();
            return IOLinkResult.REJECTED;
        }
        return IOLinkResult.MALFORMED;
    }

    private static void checkParameter(int index, int subindex) {
        if (index < 0 || index > 0xFFFF || subindex < 0 || subindex > 0xFF) {
            throw new IllegalArgumentException("Invalid parameter " + index + "." + subindex);
        }
    }

    private IOLinkResult checkIsdu() {
        if (state == IOLinkState.DISCONNECTED || state == IOLinkState.STARTUP) {
            return IOLinkResult.WRONG_STATE;
        }
        return parameters.getMSequenceCapability().isIsduSupported() ? IOLinkResult.OK : IOLinkResult.UNSUPPORTED;
    }

    /**
     * Sends the request in segments and collects the response, which is parsed only if the result is OK.
     */
    private IOLinkResult transferIsdu() throws IOException {
        isduRequest.getBody().clearExtendedLength();
        if (isduRequest.lengthInBytes() > LONGEST_SHORT_ISDU) {
            isduRequest.getBody().setExtendedLength(isduRequest.lengthInBytes() + 1);
        }
        isduRequest.serialize(isduOutput.clear());
        int length = isduOutput.bytePosition();
        int size = format.onRequestData;
        int count = 0;
        for (int offset = 0; offset < length; offset += size) {
            int used = Math.min(size, length - offset);
            System.arraycopy(isduOutput.array(), offset, segment, 0, used);
            clearSegment(used);
            IOLinkResult result = transact(false, IOLinkChannel.ISDU, flowControl(count++));
            if (result != IOLinkResult.OK) {
                return result;
            }
        }
        return receiveIsdu(size);
    }

    private static int flowControl(int segment) {
        return segment == 0 ? IOLinkFlowControl.START.getValue() : segment & 0x0F;
    }

    private IOLinkResult receiveIsdu(int size) throws IOException {
        long deadline = System.nanoTime() + parameterTimeoutNanos;
        while (true) {
            IOLinkResult result = transact(true, IOLinkChannel.ISDU, flowControl(0));
            if (result != IOLinkResult.OK) {
                return result;
            }
            int first = response.getOnRequestData().getUnsigned(0);
            if (first != ISDU_BUSY && first != ISDU_NO_SERVICE) {
                break;
            }
            if (System.nanoTime() - deadline >= 0) {
                return abortIsdu(IOLinkResult.TIMEOUT);
            }
        }
        response.getOnRequestData().copyTo(isduData, 0);
        int length = size;
        int count = 1;
        int total;
        while ((total = isduLength(length)) > length) {
            IOLinkResult result = transact(true, IOLinkChannel.ISDU, flowControl(count++));
            if (result != IOLinkResult.OK) {
                return result;
            }
            response.getOnRequestData().copyTo(isduData, length);
            length += size;
        }
        if (total < 0) {
            return abortIsdu(IOLinkResult.MALFORMED);
        }
        IOLinkResult result = idle();
        if (result != IOLinkResult.OK) {
            return result;
        }
        try {
            isduResponse.parse(isduInput.wrap(isduData, 0, total));
        } catch (ParseException e) {
            return IOLinkResult.MALFORMED;
        }
        return IOLinkResult.OK;
    }

    /**
     * @param available number of octets received so far
     * @return length of the whole ISDU, more than the available octets if they do not tell it yet, negative if invalid
     */
    private int isduLength(int available) {
        int length = isduData[0] & 0x0F;
        if (length != 1) {
            return length == 0 ? -1 : length;
        }
        if (available < 2) {
            return 2;
        }
        length = isduData[1] & 0xFF;
        return length <= LONGEST_SHORT_ISDU + 1 || length > MAXIMUM_ISDU ? -1 : length;
    }

    private IOLinkResult abortIsdu(IOLinkResult reason) throws IOException {
        IOLinkResult result = transact(true, IOLinkChannel.ISDU, IOLinkFlowControl.ABORT.getValue());
        return result == IOLinkResult.OK ? reason : result;
    }

    /**
     * @return reason of the last {@link IOLinkResult#REJECTED}, error code in the upper and additional code in the lower
     *     8 bits. For example 0x8011 if there is no such parameter.
     */
    public synchronized int getErrorCode() {
        return errorCode;
    }

    /**
     * Reads an octet of the direct parameters: 0x00 to 0x0F are defined by the standard, 0x10 to 0x1F by the vendor.
     *
     * @param target set to the value, which is valid until the next message
     */
    public synchronized IOLinkResult readDirectParameter(int address, ByteSlice target) throws IOException {
        checkAddress(address);
        if (state == IOLinkState.DISCONNECTED) {
            return IOLinkResult.WRONG_STATE;
        }
        IOLinkResult result = transact(true, IOLinkChannel.PAGE, address);
        if (result == IOLinkResult.OK) {
            ByteSlice data = response.getOnRequestData();
            target.set(data.array(), data.offset(), 1);
        }
        return result;
    }

    /**
     * Writes an octet of the direct parameters. Address 0 is refused because commands change the state.
     */
    public synchronized IOLinkResult writeDirectParameter(int address, int value) throws IOException {
        checkAddress(address);
        if (address == MASTER_COMMAND) {
            throw new IllegalArgumentException("Commands are sent by the master only");
        }
        return state == IOLinkState.DISCONNECTED ? IOLinkResult.WRONG_STATE : writeOctet(IOLinkChannel.PAGE, address, value);
    }

    private static void checkAddress(int address) {
        if (address < 0 || address > MAXIMUM_ADDRESS) {
            throw new IllegalArgumentException("Invalid address " + address);
        }
    }

    private IOLinkResult sendCommand(IOLinkMasterCommand command) throws IOException {
        return writeOctet(IOLinkChannel.PAGE, MASTER_COMMAND, command.getValue());
    }

    private IOLinkResult writeOctet(IOLinkChannel channel, int address, int value) throws IOException {
        segment[0] = (byte) value;
        clearSegment(1);
        return transact(false, channel, address);
    }

    private void clearSegment(int from) {
        for (int i = from; i < segment.length; i++) {
            segment[i] = 0;
        }
    }

    /**
     * @return true if the last answer of the device announced events, see {@link #readEvents}
     */
    public synchronized boolean isEventPending() {
        return eventPending;
    }

    /**
     * Reads and confirms all events. Does nothing if there are none.
     */
    public synchronized IOLinkResult readEvents(IOLinkEventHandler handler) throws IOException {
        if (state != IOLinkState.PREOPERATE && state != IOLinkState.OPERATE) {
            return IOLinkResult.WRONG_STATE;
        }
        if (!eventPending) {
            return IOLinkResult.OK;
        }
        IOLinkResult result = transact(true, IOLinkChannel.DIAGNOSIS, STATUS_CODE);
        if (result != IOLinkResult.OK) {
            return result;
        }
        try {
            statusCode.parse(readBuffer.wrap(response.getOnRequestData()));
        } catch (ParseException e) {
            return IOLinkResult.MALFORMED;
        }
        for (int bit = LEGACY_EVENTS.length - 1; !statusCode.isDetails() && bit >= 0; bit--) {
            if ((statusCode.getActivated() >> bit & 1) != 0) {
                event.setMode(IOLinkEventMode.SINGLE_SHOT);
                event.setEventType(IOLinkEventType.NOTIFICATION);
                event.setMaster(false);
                event.setInstance(INSTANCE_APPLICATION);
                event.setCode(LEGACY_EVENTS[bit]);
                handler.onEvent(event);
            }
        }
        for (int entry = 0; statusCode.isDetails() && entry < MAXIMUM_EVENTS; entry++) {
            if ((statusCode.getActivated() >> entry & 1) == 0) {
                continue;
            }
            for (int i = 0; i < EVENT_SIZE; i++) {
                result = transact(true, IOLinkChannel.DIAGNOSIS, STATUS_CODE + 1 + EVENT_SIZE * entry + i);
                if (result != IOLinkResult.OK) {
                    return result;
                }
                eventData[i] = response.getOnRequestData().get(0);
            }
            try {
                event.parse(readBuffer.wrap(eventData, 0, eventData.length));
            } catch (ParseException e) {
                // Has to be confirmed as well, there would be no other events otherwise
                result = IOLinkResult.MALFORMED;
                continue;
            }
            handler.onEvent(event);
        }
        IOLinkResult confirmation = writeOctet(IOLinkChannel.DIAGNOSIS, STATUS_CODE, 0);
        return confirmation == IOLinkResult.OK ? result : confirmation;
    }

    /**
     * Sends a message and receives the answer into {@link #response}. The on-request data of a write access has to be in
     * {@link #segment}.
     */
    private IOLinkResult transact(boolean read, IOLinkChannel channel, int address) throws IOException {
        prepare(read, channel, address);
        IOLinkResult result = IOLinkResult.TIMEOUT;
        for (int attempt = 0; attempt <= RETRIES; attempt++) {
            result = attempt(responseTimeoutNanos);
            if (result == IOLinkResult.OK) {
                return result;
            }
        }
        state = IOLinkState.DISCONNECTED;
        inputValid = false;
        return result;
    }

    private void prepare(boolean read, IOLinkChannel channel, int address) {
        request.getControl().setRead(read);
        request.getControl().setChannel(channel);
        request.getControl().setAddress(address);
        if (channel == IOLinkChannel.PROCESS) {
            request.setSequenceType(IOLinkMSequenceType.TYPE_1);
            request.getProcessData().set(outputData, read ? 0 : address, read ? 0 : INTERLEAVED_DATA);
            request.getOnRequestData().set(segment, 0, 0);
            expectedOnRequestData = 0;
            expectedProcessData = read ? INTERLEAVED_DATA : 0;
        } else {
            request.setSequenceType(format.type);
            request.getProcessData().set(outputData, 0, format.interleaved ? 0 : format.processDataOut);
            request.getOnRequestData().set(segment, 0, read ? 0 : format.onRequestData);
            expectedOnRequestData = read ? format.onRequestData : 0;
            expectedProcessData = format.interleaved ? 0 : format.processDataIn;
        }
        request.serialize(writeBuffer.clear());
    }

    private IOLinkResult attempt(long timeoutNanos) throws IOException {
        awaitCycle();
        int length = expectedOnRequestData + expectedProcessData + 1;
        RingBuffer data = input.buffer;
        // Late responses would be taken for the one of this request
        data.clear();
        transport.write(writeBuffer.array(), 0, writeBuffer.bytePosition());
        long deadline = lastMessage + timeoutNanos + speed.nanosOfOctets(writeBuffer.bytePosition() + length);
        if (!data.await(length, deadline)) {
            input.checkFailure();
            if (data.isClosed()) {
                throw new IOException("Closed");
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Interrupted while waiting for a response");
            }
            return data.available() == 0 ? IOLinkResult.TIMEOUT : IOLinkResult.MALFORMED;
        }
        data.copyTo(received, 0, length);
        try {
            response.parse(readBuffer.wrap(received, 0, length), expectedOnRequestData, expectedProcessData);
        } catch (ParseException e) {
            return IOLinkResult.MALFORMED;
        }
        eventPending = response.isEvent();
        if (state == IOLinkState.OPERATE && !format.interleaved) {
            response.getProcessData().copyTo(inputData, 0);
            inputValid = format.processDataIn > 0 && !response.isProcessDataInvalid();
        }
        return IOLinkResult.OK;
    }

    private void awaitCycle() throws IOException {
        while (true) {
            long now = System.nanoTime();
            long remaining = lastMessage + cycleNanos - now;
            if (lastMessage == 0 || remaining <= 0) {
                lastMessage = now;
                return;
            }
            LockSupport.parkNanos(this, remaining);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Interrupted while waiting for the next cycle");
            }
        }
    }

    private static void sleep(int milliseconds) throws IOException {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while connecting");
        }
    }

    public IOLinkState getState() {
        return state;
    }

    /**
     * @return speed of the device, meaningful only if it is connected
     */
    public IOLinkSpeed getSpeed() {
        return speed;
    }

    /**
     * @return identification and capabilities read by {@link #connect()}, reused by the next call of it
     */
    public IOLinkDirectParameters getParameters() {
        return parameters;
    }

    /**
     * Makes the device return to standard IO mode. Does nothing if it is not connected.
     */
    public synchronized void disconnect() throws IOException {
        if (state != IOLinkState.DISCONNECTED) {
            sendCommand(IOLinkMasterCommand.FALLBACK);
            state = IOLinkState.DISCONNECTED;
            inputValid = false;
        }
    }

    /**
     * Closes the transport without telling the device, see {@link #disconnect()}. Can be called by any thread to end a
     * call which is in progress.
     */
    @Override
    public void close() throws IOException {
        // The transport might be waiting for space in the buffer
        input.buffer.close();
        transport.close();
        state = IOLinkState.DISCONNECTED;
    }

    /** Hands received data over from the thread of the transport to the one of the caller. */
    private static final class Input implements TransportListener {
        private final RingBuffer buffer = new RingBuffer(256);
        private volatile IOException failure;

        @Override
        public void received(byte[] data, int offset, int length) {
            buffer.write(data, offset, length);
        }

        @Override
        public void failed(IOException cause) {
            failure = cause;
            buffer.close();
        }

        private void checkFailure() throws IOException {
            IOException cause = failure;
            if (cause != null) {
                throw new IOException("Transport failed: " + cause.getMessage(), cause);
            }
        }
    }

}
