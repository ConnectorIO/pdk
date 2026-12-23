// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport.purejavacomm;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;
import purejavacomm.CommPort;
import purejavacomm.CommPortIdentifier;
import purejavacomm.NoSuchPortException;
import purejavacomm.PortInUseException;
import purejavacomm.SerialPort;
import purejavacomm.UnsupportedCommOperationException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Serial port accessed with purejavacomm. A single thread reads the port and calls the listener.
 */
public final class PureJavaCommTransport implements SerialTransport {

    private static final int OPEN_TIMEOUT = 2000;
    // The reader notices within this time that the port is about to be closed
    private static final int READ_TIMEOUT = 100;
    private static final int CLOSE_TIMEOUT = 2000;

    // The port of a removed adapter returns immediately without any data. This many times in a row can't be a coincidence.
    private static final int MAXIMUM_EMPTY_READS = 50;
    private static final long EMPTY_READ_NANOS = TimeUnit.MILLISECONDS.toNanos(READ_TIMEOUT) / 10;

    private final String portName;
    private final ThreadFactory threadFactory;

    private SerialSettings settings = new SerialSettings(9600, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);
    private SerialPort port;
    private OutputStream output;
    private Thread reader;
    private volatile boolean open;

    /**
     * @param portName for example /dev/ttyUSB0 or COM3
     */
    public PureJavaCommTransport(String portName) {
        this(portName, runnable -> {
            Thread thread = new Thread(runnable, "serial-" + portName);
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * @param threadFactory creates the thread which reads the port
     */
    public PureJavaCommTransport(String portName, ThreadFactory threadFactory) {
        this.portName = Objects.requireNonNull(portName, "portName");
        this.threadFactory = Objects.requireNonNull(threadFactory, "threadFactory");
    }

    @Override
    public synchronized void open(TransportListener listener) throws IOException {
        if (port != null) {
            throw new IOException("Port " + portName + " is already open");
        }
        port = openPort();
        try {
            apply(settings);
            port.enableReceiveTimeout(READ_TIMEOUT);
            InputStream input = port.getInputStream();
            output = port.getOutputStream();
            open = true;
            reader = threadFactory.newThread(() -> read(input, listener));
            reader.start();
        } catch (UnsupportedCommOperationException e) {
            release();
            throw new IOException("Port " + portName + " does not support timeouts", e);
        } catch (IOException | RuntimeException e) {
            release();
            throw e;
        }
    }

    private SerialPort openPort() throws IOException {
        CommPort result;
        try {
            result = CommPortIdentifier.getPortIdentifier(portName).open("pdk", OPEN_TIMEOUT);
        } catch (NoSuchPortException e) {
            throw new IOException("There is no port " + portName, e);
        } catch (PortInUseException e) {
            throw new IOException("Port " + portName + " is used by another application", e);
        }
        if (!(result instanceof SerialPort)) {
            result.close();
            throw new IOException(portName + " is not a serial port");
        }
        return (SerialPort) result;
    }

    private void read(InputStream input, TransportListener listener) {
        byte[] data = new byte[256];
        int emptyReads = 0;
        try {
            while (open) {
                long start = System.nanoTime();
                int length = input.read(data, 0, data.length);
                if (length > 0) {
                    emptyReads = 0;
                    listener.received(data, 0, length);
                } else if (length < 0) {
                    throw new IOException("Port " + portName + " was disconnected");
                } else if (System.nanoTime() - start >= EMPTY_READ_NANOS) {
                    emptyReads = 0;
                } else if (++emptyReads >= MAXIMUM_EMPTY_READS) {
                    throw new IOException("Port " + portName + " was disconnected");
                }
            }
        } catch (IOException | RuntimeException e) {
            // Closing the port could interrupt the read as well
            if (open) {
                open = false;
                listener.failed(e instanceof IOException ? (IOException) e : new IOException("Unable to read port " + portName, e));
            }
        }
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        OutputStream target;
        synchronized (this) {
            if (!open) {
                throw new IOException("Port " + portName + " is not open");
            }
            target = output;
        }
        target.write(data, offset, length);
    }

    /**
     * Waits until all data is transmitted if the port is already open.
     */
    @Override
    public synchronized void configure(SerialSettings settings) throws IOException {
        if (open) {
            output.flush();
            apply(settings);
        }
        this.settings = settings;
    }

    private void apply(SerialSettings settings) throws IOException {
        try {
            port.setSerialPortParams(settings.getBaudRate(), settings.getDataBits(), toStopBits(settings.getStopBits()), toParity(settings.getParity()));
        } catch (UnsupportedCommOperationException e) {
            throw new IOException("Port " + portName + " does not support " + settings, e);
        }
    }

    private static int toStopBits(SerialSettings.StopBits stopBits) {
        switch (stopBits) {
            case ONE:
                return SerialPort.STOPBITS_1;
            case ONE_AND_HALF:
                return SerialPort.STOPBITS_1_5;
            default:
                return SerialPort.STOPBITS_2;
        }
    }

    private static int toParity(SerialSettings.Parity parity) {
        switch (parity) {
            case EVEN:
                return SerialPort.PARITY_EVEN;
            case ODD:
                return SerialPort.PARITY_ODD;
            case MARK:
                return SerialPort.PARITY_MARK;
            case SPACE:
                return SerialPort.PARITY_SPACE;
            default:
                return SerialPort.PARITY_NONE;
        }
    }

    @Override
    public synchronized SerialSettings getSettings() {
        return settings;
    }

    @Override
    public synchronized void setRts(boolean on) throws IOException {
        checkOpen();
        port.setRTS(on);
    }

    @Override
    public synchronized void setDtr(boolean on) throws IOException {
        checkOpen();
        port.setDTR(on);
    }

    private void checkOpen() throws IOException {
        if (!open) {
            throw new IOException("Port " + portName + " is not open");
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public synchronized void close() {
        if (port == null) {
            return;
        }
        open = false;
        if (reader != null && reader != Thread.currentThread()) {
            try {
                reader.join(CLOSE_TIMEOUT);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        release();
    }

    private void release() {
        open = false;
        port.close();
        port = null;
        output = null;
        reader = null;
    }

}
