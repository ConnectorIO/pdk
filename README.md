# ConnectorIO PDK

Protocol development kit: buffers, transports and a code generator for protocols described with [mspec](https://plc4x.apache.org/), with wired and wireless M-Bus and IO-Link as protocols. Java 11 or later.

| Module | Purpose | Runtime dependencies |
|---|---|---|
| `pdk-buffer` | Reading and writing of `byte[]` with byte order, number parsers, ring buffer | none |
| `pdk-transport` | `Transport`, `SerialTransport` | none |
| `pdk-mbus` | Wired (EN 13757-2) and wireless (EN 13757-4) M-Bus, receivers of Amber, IMST and Radiocrafts, encryption, data records | `pdk-buffer`, `pdk-transport` |
| `pdk-iolink` | IO-Link master (IEC 61131-9): messages, process data, parameters, events | `pdk-buffer`, `pdk-transport` |
| `pdk-transport-purejavacomm` | `SerialTransport` based on purejavacomm | `pdk-transport`, purejavacomm (BSD), JNA (used under Apache 2.0) |
| `pdk-wmbus-listener` | Command line tool, listens for wM-Bus frames on a USB or serial port, runnable jar | all of the above, nothing else to add |
| `pdk-mbus-reader` | Reads meters of a wired M-Bus through a USB or serial port, runnable jar | all of the above, nothing else to add |
| `pdk-mbus-console` | Shared by both command line tools | `pdk-mbus`, `pdk-transport-purejavacomm` |
| `pdk-codegen` | Generates Java from mspec, build time only | not needed at runtime |
| `pdk-mbus-verification` | Tests `pdk-mbus` with serial ports, not a part of the library | not published |

There is neither PLC4X nor Netty at runtime. The build fails if a shared module gets any dependency, or if `pdk-mbus` or `pdk-iolink` gets one besides the shared modules.

All modules except `pdk-codegen` and `pdk-mbus-verification` are OSGi bundles as well. Use the normal jars for this, the `-all` jars are for the command line only. In OSGi, `pdk-transport-purejavacomm` also needs the bundles of purejavacomm and JNA.

## Wireless meters

Applications need `pdk-mbus` and an implementation of `SerialTransport`, for example `pdk-transport-purejavacomm`:

```java
MBusKeyStore keys = new MBusKeyStore()
    .add("63714545", System.getenv("METER_KEY"));   // identification number, 32 hexadecimal digits

SerialTransport port = new PureJavaCommTransport("/dev/ttyUSB0");
WMBusTransport stick = new ImstTransport(port, WMBusMode.C_AND_T);

try (WMBusReceiver receiver = new WMBusReceiver(stick, keys, telegram -> {
    MBusRecord volume = telegram.find(MBusQuantity.VOLUME);
    if (volume != null) {
        System.out.println(telegram.getAddress() + " " + volume.doubleValue() + " " + volume.getUnit()
            + ", " + stick.getSignalStrength(telegram.getTrailer()) + " dBm");
    }
})) {
    receiver.open();
    receiver.run();   // until it is closed or the thread is interrupted, or use poll(timeout)
}
```

| Transport | Receivers | Default baud rate |
|---|---|---|
| `AmberTransport` | Amber Wireless, now Würth Elektronik: AMB8465-M, AMB8426-M / Metis-I and others with the same commands | 9600 |
| `ImstTransport` | IMST iM871A-USB. `C_AND_T` needs firmware 1.4 | 57600 |
| `RadioCraftsTransport` | Radiocrafts RC1180-MBUS and others with the same commands. The signal strength is known only if RSSI_MODE is enabled in the module | 19200 |
| `PlainTransport` | Any other, configured by other means | 9600 |

Who is responsible for what:

| | Does | Does not |
|---|---|---|
| `SerialTransport` | Device, its streams and thread, applying serial settings | Know anything about receivers or M-Bus |
| `WMBusTransport` | Serial settings and setup of the receiver, removal of its framing. Closes the port, also if the setup fails | Create threads, look for ports or devices, connect again, change flash memory, decrypt or decode |
| `WMBusReceiver` | Finds and verifies frames, decrypts, decodes, calls the handler in the thread which calls `run` or `poll` | Know which receiver is used |
| Application | Chooses port, receiver, mode and keys, provides the thread, opens everything again after an `IOException` | Know baud rates or commands of receivers |

- `open()` blocks until the receiver confirmed its mode, usually far less than a second and a few seconds if it does not answer. The mode lasts until the receiver is restarted.
- `PlainTransport` takes the frame format (without CRC, or format A or B including them), the number of bytes the receiver adds to each frame, available as `telegram.getTrailer()`, and optionally bytes to initialize the receiver. These are sent once after opening. Their answer is not checked, so implement `WMBusTransport` for receivers which need more than that.
- `WMBusReceiver` accepts any other `Transport` as well, together with the frame format and the number of trailing bytes.
- Override `MBusHandler.onRejected` to learn about messages which could not be decrypted or decoded.
- Kamstrup meters use mode C1 and send mostly compact frames, which contain values only. Their format is learned from the full frame sent every few messages. Until then the result is `UNKNOWN_FORMAT`. A known format can be given in advance with `receiver.learnFormat(...)`.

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

## IO-Link devices

```java
SerialTransport port = new PureJavaCommTransport("/dev/ttyACM0");
try (IOLinkMaster master = new IOLinkMaster(new SerialIOLinkTransport(port))) {
    master.open();
    if (master.connect() != IOLinkResult.OK) {
        return;
    }
    ByteSlice value = new ByteSlice();
    if (master.readParameter(0x10, 0, value) == IOLinkResult.OK) {
        System.out.println(value.toString(StandardCharsets.UTF_8)); // vendor name
    }
    master.operate();
    while (master.exchange() == IOLinkResult.OK) {
        System.out.println(master.getInput() + " " + master.isInputValid());
        master.readEvents(event -> System.out.println(event));
    }
}
```

The line between the computer and the circuit carries plain IO-Link messages, nothing is added to them. The circuit between the serial port and the C/Q line has to:

- Pass octets on in both directions with the settings of the port: 8 data bits, even parity, one stop bit and 4800, 38400 or 230400 baud. The baud rate changes while the master looks for the device. A USB CDC device gets it as line coding.
- Transmit the octets of a message without gaps, and release the C/Q line right after the last one. The device answers within 10 bit times, which are 43 microseconds at 230400 baud.
- Send the wake-up request, a pulse of 80 microseconds, each time RTS becomes active. Use `WakeUpLine.DTR` or an own implementation of `WakeUpLine` for something else, such as a GPIO.

Call `setEcho(true)` if the circuit returns what it transmits. Separate ports for rx and tx are supported as well: `new SerialIOLinkTransport(rxPort, txPort, WakeUpLine.RTS)`. Implement `IOLinkTransport` for circuits which work in another way.

One `IOLinkMaster` serves one port with one device. The application calls `exchange()` for each cycle, it waits if the device needs more time than that. The cycle is as regular as the calls and the serial driver are, which is less than the +10 % the standard asks for. Devices can supervise the time announced to them, so give them one which is kept with `setCycleTime(microseconds)` if they do.

Not included: data storage, IODD files, standard IO mode, safety and wireless.

## Command line: listening for wireless meters

`pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar` contains everything it needs:

    java -jar pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar --list
    java -jar pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 --keys meters.properties
    java -jar pdk-wmbus-listener-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 --receiver imst --mode c

`meters.properties` has a line for each meter, identification number and key:

    63714545 = 00112233445566778899AABBCCDDEEFF

`--receiver` is `amber` by default, the others are `imst`, `radiocrafts` and `plain`. C1 and T1 meters are received unless `--mode` tells otherwise. `--mode c` is more sensitive and sufficient for Kamstrup. Everything sent and received is shown with `--raw`. Run it without arguments to see all options.

On Linux access to the port usually requires membership of the group `dialout`.

## Command line: reading a wired meter

`pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar` reads a meter once and ends. A level converter for M-Bus is required between the port and the bus.

    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar --list
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 12345678
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 5
    java -jar pdk-mbus-reader-0.1.0-SNAPSHOT-all.jar /dev/ttyUSB0 --scan

The meter is given by its identification number, always 8 digits, or by its primary address, 0 to 250. `--scan` finds all meters which can be read by identification number. The defaults are 2400 baud and even parity, change them with `--baud` and `--parity`. Everything sent and received is shown with `--raw`, and `--tx` sets another port for sending. The exit code is 0 if the meter was read, 1 if not and 2 for invalid arguments.

## Own transports

Implement `Transport`, `SerialTransport`, `MBusTransport`, `WMBusTransport` or `IOLinkTransport`. The transport owns the device, its streams and the threads it needs. Received bytes are passed to the `TransportListener`, in pieces of any size and always by one thread at a time.

## Building frames

Types in `org.connectorio.pdk.mbus.protocol` can be written as well as read. This is a frame of a water meter with a single record, not encrypted:

```java
MBusVariableData records = new MBusVariableData();
MBusDataRecord record = records.getRecords().add();
record.setFunctionField(MBusFunction.INSTANTANEOUS);
record.setCoding(MBusDataCoding.INT32);
MBusDataRecordFixed volume = record.selectFixed();
volume.getVib().setCode(0x13);                              // litres
volume.getVib().selectStandard();                           // selectPlainText() for 0x7C, a unit given as text
volume.getData().set(new byte[]{0x39, 0x30, 0, 0}, 0, 4);   // 12345, least significant byte first
byte[] data = records.toByteArray();

WMBusFrame frame = new WMBusFrame();
frame.setControl(0x44);
frame.getAddress().setManufacturer(0x2C2D);
frame.getAddress().setIdentificationNumber(0x12345678);
frame.getAddress().setVersion(0x1B);
frame.getAddress().setDeviceType(MBusDeviceType.WATER.getValue());
frame.getUserData().setControlInformation(0x78);
frame.getUserData().selectNoHeader().getData().set(data, 0, data.length);
byte[] bytes = frame.toByteArray();
```

Lengths and checksums are calculated, and **relations between fields are verified**. A wrong combination throws an `IllegalStateException` which names the field, for example `MBusDataRecordFixed.dife: has to be present if, and only if, extension`:

- `setExtension(true)` belongs to `createDife()`, `createVife()` and `createNext()`, one does not imply the other.
- The selected case has to match the control information, for example `selectShortHeader()` and 0x7A.
- The number of data bytes has to match the coding of the record.
- Numbers have to fit into their fields. The length field has 8 bits, so a frame is limited to 255 bytes after it.
- `WMBusFrameFormatA` and `WMBusFrameFormatB` need their blocks and `setFrameLength`, only their checksums are calculated.

Not verified, as a single message is not enough to know them: both checksums of `MBusCompactFrame`, and whether data bytes are valid records. The content of the buffer is undefined after an error.

## Objects are reused

Telegrams, records and events given to a handler are **valid during the call only**. Use their method `copy()` to keep them, or to hand them over to another thread.

Once warmed up, nothing is allocated per frame for receiving, finding frames, checksums, parsing, serializing and decoding of records. A test counts the bytes allocated. The exceptions are:

- Decryption: the AES implementation of the JDK allocates a little per message, and security modes 7 and 10 need additional objects.
- Methods which return objects: `toString()`, `getText()`, `getName()`, `toBigDecimal()`, `toLocalDateTime()` and so on. Use `doubleValue()`, `getMantissa()` and `getExponent()` or `getYear()` instead.
- The first telegrams, a longer one than ever before, and a new format of compact frames.

## What is supported

- Frame formats A and B, FT1.2 frames, primary and secondary addresses, multiple telegrams per readout, change of the baud rate
- Extended link layer with AES-CTR, as used by Kamstrup. Security modes 5, 7 (including CMAC) and 10 (CCM) of the transport layer, fragmented messages
- Data records with all quantities of EN 13757-3, compact and format frames, the old fixed data structure (its unit codes are not translated)

Not included: permanent configuration of radio modules, writing to meters, TCP.

## Building

    mvn verify

`regenerate.sh` generates `src/main/generated` of `pdk-mbus` and `pdk-iolink` from their `src/main/mspec`, and the schema `pdk-mbus/src/test/resources/mbus.xsd`. A test fails if this was forgotten. Tests of serial ports need `socat` and are skipped without it.

## Test cases in XML

Files in `pdk-mbus/src/test/resources/testsuite` contain messages as bytes and as XML:

```xml
<testcase name="SND-NKE to address 1">
  <hex>1040014116</hex>
  <MBusFrame xmlns="https://connectorio.org/pdk/mbus">
    <Short>
      <control>64</control>
      <address>1</address>
    </Short>
  </MBusFrame>
</testcase>
```

Bytes are parsed and compared with the XML, then a message is built from the XML and compared with the bytes. Only fields with a setter appear, so there is no need to calculate lengths or checksums. The schema generated from mspec verifies names, order and ranges.

- `<content>` after the message tells what the bytes of one of its fields mean, for example data records.
- Types with an argument get it from the attribute `argument`. The default is the number of bytes, which is what types like `MBusUserData` need.
- To add a test case, write the root element with any valid content: the test fails and prints the message as it was parsed. Compare it with the documentation of the meter before using it.
- A test fails if a type, a case or a field of mspec is not used by any test case.

## Releasing

Pushes to `master` publish snapshots to `co7io-public-snapshots`. Releases go to `co7io-public-releases` and take two runs of the workflow *Release artifacts*, both with `dry_run` set to `false`:

1. Prepare: set `release_version` and `development_version`, leave `perform_version` empty. This creates the tag `pdk-<version>`.
2. Perform: set `perform_version` to this tag and empty the other two.

## Another protocol

Write its mspec, run `org.connectorio.pdk.codegen.Main` with the output directory, the package, the class with functions called by `STATIC_CALL` and the mspec files, and put the protocol into a module of its own. `pdk-buffer`, `pdk-transport` and the serial module do not know anything about M-Bus. `Main --schema` generates the XML schema, and `TestSuite` of `pdk-codegen` runs test cases of any protocol.

The generator supports what M-Bus and its own test protocol need: simple, implicit, const, reserved, optional, checksum, validation, virtual and discriminator fields, enumerations, arrays of bytes and types, and one type switch per type. It stops with an error for anything else, such as strings, nested switches and manual fields.

Expressions have the same meaning as in PLC4X:

| Expression | Meaning |
|---|---|
| `curPos` | Bytes since the start of the type, while reading only |
| `lengthInBytes`, `COUNT(array)` | Size of the type or of an array |
| `CAST(value, "EnumType")` | Constant with this value, null if there is none |
| `EnumType.CONSTANT`, `field == null` | A constant, and an optional field which is absent |
| `STATIC_CALL("function", ...)` | Java function, meant for algorithms such as a CRC |

`[validation 'expression' "description"]` is verified when reading and when writing. A checksum in front of its data takes two fields:

```
[implicit   uint 16 crc 'STATIC_CALL("crc", payload)'          ]
[simple     Payload payload                                    ]
[validation 'crc == STATIC_CALL("crc", payload)' "CRC"         ]
```

`serialize()` also verifies conditions of optional fields, sizes of arrays, cases of type switches and ranges of numbers. It leaves out expressions which have a value while reading only, because they use an argument of the type, an implicit field, `curPos` or `readBuffer`.
