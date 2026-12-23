# ConnectorIO PDK

Protocol development kit: buffers, transports and a code generator for protocols described with [mspec](https://plc4x.apache.org/), and as the first protocol wired and wireless M-Bus. Java 11 or later.

| Module | Purpose | Runtime dependencies |
|---|---|---|
| `pdk-buffer` | Reading and writing of `byte[]` with byte order, number parsers, ring buffer | none |
| `pdk-transport` | `Transport`, `SerialTransport` | none |
| `pdk-mbus` | Wired (EN 13757-2) and wireless (EN 13757-4) M-Bus, encryption, data records | `pdk-buffer`, `pdk-transport` |
| `pdk-transport-purejavacomm` | `SerialTransport` based on purejavacomm | `pdk-transport`, purejavacomm (BSD), JNA (used under Apache 2.0) |
| `pdk-wmbus-listener` | Opens a USB or serial port and listens for wM-Bus frames, supports Amber receivers. A library and a runnable jar | all of the above, nothing else to add |
| `pdk-mbus-reader` | Reads meters of a wired M-Bus through a USB or serial port, runnable jar | all of the above, nothing else to add |
| `pdk-mbus-console` | Shared by both command line tools | `pdk-mbus`, `pdk-transport-purejavacomm` |
| `pdk-codegen` | Generates Java from mspec, build time only | not needed at runtime |
| `pdk-mbus-verification` | Tests `pdk-mbus` with serial ports, not a part of the library | not published |

There is neither PLC4X nor Netty at runtime. The build fails if a shared module gets any dependency, or if `pdk-mbus` gets one besides the shared modules.

All modules except `pdk-codegen` and `pdk-mbus-verification` are OSGi bundles as well. Use the normal jars for this, the `-all` jars are for the command line only. In OSGi, `pdk-transport-purejavacomm` also needs the bundles of purejavacomm and JNA.

## Listening on a USB port

`pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar` contains everything it needs:

    java -jar pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar --list
    java -jar pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 --keys meters.properties

`meters.properties` has a line for each meter, identification number and key:

    63714545 = 00112233445566778899AABBCCDDEEFF

It is made for receivers of Amber Wireless, now Würth Elektronik (AMB8465-M, AMB8426-M / Metis-I and others with the same commands). The mode is set at each start and lasts until the receiver is restarted, its flash memory is not changed. The default is to receive C1 and T1 meters. `--mode c` is more sensitive and sufficient for Kamstrup. Everything is shown with `--raw`. Use `--receiver plain` for other receivers, run it without arguments to see all options.

On Linux access to the port usually requires membership of the group `dialout`.

In an application, add `pdk-wmbus-listener` as the only dependency:

```java
PureJavaCommTransport port = new PureJavaCommTransport("/dev/ttyUSB0");
port.configure(AmberTransport.SETTINGS);
MBusKeyStore keys = new MBusKeyStore().add("63714545", System.getenv("METER_KEY"));

try (WMBusReceiver receiver = new WMBusReceiver(new AmberTransport(port, AmberTransport.Mode.C), WMBusFrameFormat.NO_CRC,
        AmberTransport.TRAILING_BYTES, keys, telegram -> System.out.println(telegram))) {
    receiver.open();
    receiver.run();
}
```

## Reading a wired meter

`pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar` reads a meter once and ends. A level converter for M-Bus is required between the port and the bus.

    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar --list
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 12345678
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 5
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 --scan

The meter is given by its identification number, always 8 digits, or by its primary address, 0 to 250. `--scan` finds all meters which can be read by identification number. The defaults are 2400 baud and even parity, change them with `--baud` and `--parity`. Everything sent and received is shown with `--raw`, and `--tx` sets another port for sending. The exit code is 0 if the meter was read, 1 if not and 2 for invalid arguments.

## Wireless meters with other receivers

```java
MBusKeyStore keys = new MBusKeyStore()
    .add("63714545", System.getenv("METER_KEY"));   // identification number, 32 hexadecimal digits

PureJavaCommTransport port = new PureJavaCommTransport("/dev/ttyUSB0");
port.configure(new SerialSettings(115200, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE));

try (WMBusReceiver receiver = new WMBusReceiver(port, WMBusFrameFormat.NO_CRC, 0, keys, telegram -> {
    MBusRecord volume = telegram.find(MBusQuantity.VOLUME);
    if (volume != null) {
        System.out.println(telegram.getAddress() + " " + volume.doubleValue() + " " + volume.getUnit());
    }
})) {
    receiver.open();
    receiver.run();   // until it is closed or the thread is interrupted, or use poll(timeout)
}
```

- `WMBusFrameFormat` depends on what the radio module hands over: frames without CRC, or format A or B including them. The number behind it is the count of bytes the module adds to each frame, for example the signal strength. They are available as `telegram.getTrailer()`.
- The radio module has to be configured by other means, for example to mode C1 for Kamstrup meters.
- Override `MBusHandler.onRejected` to learn about messages which could not be decrypted or decoded.
- Kamstrup meters send mostly compact frames, which contain values only. Their format is learned from the full frame sent every few messages. Until then the result is `UNKNOWN_FORMAT`. A known format can be given in advance with `receiver.learnFormat(...)`.

## Wired meters

```java
SerialTransport port = new PureJavaCommTransport("/dev/ttyUSB0");
// For separate lines: new SerialMBusTransport(rxPort, txPort)
try (MBusMaster master = new MBusMaster(new SerialMBusTransport(port), new MBusKeyStore())) {
    master.open();
    MBusResult result = master.read(5, telegram -> System.out.println(telegram));
    if (result != MBusResult.OK) {
        System.out.println("Meter 5: " + result);
    }
    // Secondary address, omitted parts match everything
    master.read(MBusAddress.parse("12345678.KAM"), telegram -> System.out.println(telegram));
}
```

`master.search(handler)` finds meters by their secondary addresses. 2400 baud, 8 data bits and even parity are used unless other settings are given to `SerialMBusTransport`.

## Own transports

Implement `Transport`, `SerialTransport` or `MBusTransport`. The transport owns the device, its streams and the threads it needs. Received bytes are passed to the `TransportListener`, in pieces of any size and always by one thread at a time.

## Objects are reused

Telegrams and records given to a handler are **valid during the call only**. Use `telegram.copy()` or `record.copy()` to keep them, or to hand them over to another thread.

Once warmed up, nothing is allocated per frame for receiving, finding frames, checksums, parsing, serializing and decoding of records. A test counts the bytes allocated. The exceptions are:

- Decryption: the AES implementation of the JDK allocates a little per message, and security modes 7 and 10 need additional objects.
- Methods which return objects: `toString()`, `getText()`, `getName()`, `toBigDecimal()`, `toLocalDateTime()` and so on. Use `doubleValue()`, `getMantissa()` and `getExponent()` or `getYear()` instead.
- The first telegrams, a longer one than ever before, and a new format of compact frames.

## What is supported

- Frame formats A and B, FT1.2 frames, primary and secondary addresses, multiple telegrams per readout, change of the baud rate
- Extended link layer with AES-CTR, as used by Kamstrup. Security modes 5, 7 (including CMAC) and 10 (CCM) of the transport layer, fragmented messages
- Data records with all quantities of EN 13757-3, compact and format frames, the old fixed data structure (its unit codes are not translated)

Not included: configuration of radio modules, writing to meters, TCP.

## Building

    mvn verify

`regenerate.sh` generates `pdk-mbus/src/main/generated` from `pdk-mbus/src/main/mspec`. A test fails if this was forgotten. Tests of serial ports need `socat` and are skipped without it.

## Releasing

Pushes to `master` publish snapshots to `co7io-public-snapshots`. Releases go to `co7io-public-releases` and take two runs of the workflow *Release artifacts*, both with `dry_run` set to `false`:

1. Prepare: set `release_version` and `development_version`, leave `perform_version` empty. This creates the tag `pdk-<version>`.
2. Perform: set `perform_version` to this tag and empty the other two.

## Another protocol

Write its mspec, run `org.connectorio.pdk.codegen.Main` with the output directory, the package, the class with functions called by `STATIC_CALL` and the mspec files, and put the protocol into a module of its own. `pdk-buffer`, `pdk-transport` and the serial module do not know anything about M-Bus.

The generator supports what M-Bus and its own test protocol need: simple, implicit, const, reserved, optional, checksum, validation, virtual and discriminator fields, enumerations, arrays of bytes and types, and one type switch per type. It stops with an error for anything else, such as strings, nested switches and manual fields.
