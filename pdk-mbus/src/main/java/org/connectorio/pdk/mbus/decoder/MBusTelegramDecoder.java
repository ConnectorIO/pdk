// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.protocol.*;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.security.MBusSecurity;

/**
 * Turns content of the link layer into data records: removes the extended link layer, puts fragments together, verifies,
 * decrypts and expands compact frames.
 *
 * <p>The decoder remembers formats of compact frames and fragments, so use one for each connection. An instance must not
 * be shared between threads. Except for cryptography nothing is allocated once all meters are known.</p>
 */
public final class MBusTelegramDecoder {

    private final MBusSecurity security;
    private final CompactFrameFormats formats = new CompactFrameFormats();
    private final MBusRecordDecoder recordDecoder = new MBusRecordDecoder();
    private final FragmentedMessages fragments = new FragmentedMessages();

    private final ReadBuffer buffer = new ReadBuffer();
    private final MBusUserData frameContent = new MBusUserData();
    private final MBusSessionPayload sessionPayload = new MBusSessionPayload();
    private final MBusUserData message = new MBusUserData();
    private final MBusCompactFrame compactFrame = new MBusCompactFrame();
    private final MBusFormatFrame formatFrame = new MBusFormatFrame();

    private final ByteSlice raw = new ByteSlice();
    private final ByteSlice part = new ByteSlice();
    private final ByteSlice content = new ByteSlice();
    private final MBusAddress alternativeAddress = new MBusAddress();
    private final byte[] fixedUnits = new byte[2];
    private final WorkBuffer sessionBuffer = new WorkBuffer();
    private final WorkBuffer transportBuffer = new WorkBuffer();
    private final WorkBuffer fullFrameBuffer = new WorkBuffer();

    public MBusTelegramDecoder(MBusKeyStore keyStore) {
        security = new MBusSecurity(keyStore);
    }

    /**
     * Makes a format of compact frames known, so there is no need to wait for a full frame.
     *
     * @param format DIF, DIFE, VIF and VIFE of all records
     */
    public void learnFormat(byte[] format) {
        try {
            formats.learn(new ByteSlice(format));
        } catch (ParseException e) {
            throw new IllegalArgumentException("Invalid format of a compact frame", e);
        }
    }

    /**
     * @param data array which contains the message beginning with the CI field
     * @param linkAddress address taken from the wireless link layer, null for wired M-Bus
     * @param source any number which identifies the sender, used to put fragments together.
     * @param telegram gets the content if the result is OK. It refers to the data given here and to buffers of the
     *                 decoder, therefore it is valid until the next call.
     */
    public MBusResult decode(byte[] data, int offset, int length, MBusAddress linkAddress, long source, MBusTelegram telegram) {
        telegram.reset();
        try {
            frameContent.parse(buffer.wrap(data, offset, length), length);
            raw.set(data, offset, length);
            return decodeLinkLayer(linkAddress, source, telegram);
        } catch (ParseException e) {
            return MBusResult.MALFORMED;
        }
    }

    private MBusResult decodeLinkLayer(MBusAddress linkAddress, long source, MBusTelegram telegram) throws ParseException {
        MBusUserData userData = frameContent;
        boolean sessionSeen = false;
        while (true) {
            int headerLength;
            MBusAddress alternative = null;
            switch (userData.getHeaderType()) {
                case ELL_SHORT:
                    userData = userData.getExtendedLinkLayerShort().getPayload();
                    raw.set(raw.array(), raw.offset() + 3, raw.length() - 3);
                    continue;
                case ELL_ADDRESS:
                    userData = userData.getExtendedLinkLayerAddress().getPayload();
                    raw.set(raw.array(), raw.offset() + 11, raw.length() - 11);
                    continue;
                case ELL_SESSION:
                    headerLength = 7;
                    break;
                case ELL_ADDRESS_SESSION:
                    headerLength = 15;
                    alternative = alternativeAddress.set(userData.getExtendedLinkLayerAddressSession().getAddress());
                    break;
                case AFL:
                    return decodeAuthentication(userData.getAuthenticationFragmentation(), linkAddress, source, telegram);
                default:
                    return decodeTransport(userData, linkAddress, -1, false, telegram);
            }
            if (linkAddress == null || sessionSeen) {
                // The session number is defined for wireless M-Bus only
                return MBusResult.MALFORMED;
            }
            sessionSeen = true;
            int length = raw.length() - headerLength;
            part.set(raw.array(), raw.offset() + headerLength - 4, 4);
            content.set(raw.array(), raw.offset() + headerLength, length);
            byte[] target = sessionBuffer.ensure(length);
            MBusResult result = security.decryptSession(linkAddress, alternative, raw.getUnsigned(1), part, content, target);
            if (result != MBusResult.OK) {
                return result;
            }
            sessionPayload.parse(buffer.wrap(target, 0, length), length);
            userData = sessionPayload.getPayload();
            raw.set(target, 2, length - 2);
        }
    }

    private MBusResult decodeAuthentication(MBusUserDataAuthenticationFragmentation userData, MBusAddress linkAddress, long source,
                                            MBusTelegram telegram) throws ParseException {
        FragmentedMessages.Entry entry = fragments.add(source, userData.getHeader(), userData.getData());
        if (entry == null) {
            // A fragment is missing or they do not fit together
            return MBusResult.MALFORMED;
        }
        if (userData.getHeader().isMoreFragments()) {
            return MBusResult.INCOMPLETE;
        }
        fragments.release(entry);

        ByteSlice complete = entry.content();
        if (entry.messageLength >= 0 && entry.messageLength != complete.length()) {
            return MBusResult.MALFORMED;
        }
        message.parse(buffer.wrap(complete), complete.length());
        raw.set(complete);
        boolean authenticated = false;
        if (entry.macLength > 0) {
            MBusAddress address = getAddress(message, linkAddress, telegram);
            if (entry.messageControl < 0 || address == null) {
                return MBusResult.MALFORMED;
            }
            part.set(entry.mac, 0, entry.macLength);
            MBusResult result = security.verifyMac(address, getConfiguration(message), entry.messageControl, entry.messageCounter,
                entry.messageLength, part, complete);
            if (result != MBusResult.OK) {
                return result;
            }
            authenticated = true;
        } else if (entry.messageControl >= 0 && (entry.messageControl & 0x0F) != 0) {
            // The authentication code is announced but missing
            return MBusResult.MALFORMED;
        }
        return decodeTransport(message, linkAddress, entry.messageCounter, authenticated, telegram);
    }

    private MBusResult decodeTransport(MBusUserData userData, MBusAddress linkAddress, long counter, boolean authenticated,
                                       MBusTelegram telegram) throws ParseException {
        MBusHeaderType type = userData.getHeaderType();
        telegram.controlInformation = userData.getControlInformation();
        telegram.authenticated = authenticated;
        MBusAddress address = getAddress(userData, linkAddress, telegram);
        ByteSlice data = content;
        switch (type) {
            case LONG:
                setHeader(telegram, userData.getLongHeader().getHeader().getAccessNumber(), userData.getLongHeader().getHeader().getStatus());
                data.set(userData.getLongHeader().getData());
                break;
            case SHORT:
                setHeader(telegram, userData.getShortHeader().getHeader());
                data.set(userData.getShortHeader().getData());
                break;
            case COMPACT_SHORT:
                setHeader(telegram, userData.getCompactShortHeader().getHeader());
                data.set(userData.getCompactShortHeader().getData());
                break;
            case FORMAT_SHORT:
                setHeader(telegram, userData.getFormatShortHeader().getHeader());
                data.set(userData.getFormatShortHeader().getData());
                break;
            case NONE:
            case COMPACT:
            case FORMAT:
                data.set(raw.array(), raw.offset() + 1, raw.length() - 1);
                break;
            case FIXED:
                decodeFixedData(userData.getFixed().getFixedData(), telegram);
                return MBusResult.OK;
            default:
                // Lower layers are not allowed inside of the transport layer
                return MBusResult.MALFORMED;
        }

        MBusConfigurationField configuration = getConfiguration(userData);
        // Wired meters which are older than the definition of security modes transmit a signature of arbitrary content here
        boolean legacySignature = linkAddress == null && configuration != null && MBusSecurityMode.of(configuration.getSecurityMode()) == null;
        if (configuration != null && configuration.getSecurityMode() != 0 && !legacySignature) {
            if (address == null) {
                return MBusResult.MALFORMED;
            }
            int length = data.length() - MBusSecurity.getTagLength(configuration);
            part.set(raw.array(), raw.offset(), data.offset() - raw.offset());
            MBusResult result = security.decryptTransport(address, telegram.accessNumber, configuration, part, data, counter,
                transportBuffer.ensure(data.length()));
            if (result != MBusResult.OK) {
                return result;
            }
            data = transportBuffer.slice(length);
            telegram.authenticated |= configuration.getSecurityMode() == MBusSecurityMode.AES_CCM.getValue();
        }
        return decodeApplication(type, data, telegram);
    }

    private MBusResult decodeApplication(MBusHeaderType type, ByteSlice data, MBusTelegram telegram) throws ParseException {
        boolean records;
        switch (type) {
            case FORMAT:
            case FORMAT_SHORT:
                formatFrame.parse(buffer.wrap(data), data.length());
                ByteSlice format = formatFrame.getFormat();
                if (MBusFunctions.crc(format.array(), format.offset(), format.length()) != formatFrame.getFormatSignature()) {
                    return MBusResult.MALFORMED;
                }
                formats.learn(format);
                return MBusResult.INCOMPLETE;
            case COMPACT:
            case COMPACT_SHORT: {
                compactFrame.parse(buffer.wrap(data), data.length());
                MBusResult result = formats.expand(compactFrame.getFormatSignature(), compactFrame.getFullFrameCrc(), compactFrame.getData(), fullFrameBuffer);
                if (result != MBusResult.OK) {
                    return result;
                }
                data = fullFrameBuffer.content();
                records = true;
                break;
            }
            default:
                records = containsRecords(telegram.controlInformation);
                break;
        }
        telegram.data.set(data);
        if (records) {
            telegram.moreRecordsFollow = recordDecoder.decode(data, telegram.records, formats);
        }
        return MBusResult.OK;
    }

    private static boolean containsRecords(int controlInformation) {
        MBusControlInformation known = MBusControlInformation.of(controlInformation);
        if (known == null) {
            return false;
        }
        switch (known) {
            case RESPONSE:
            case RESPONSE_SHORT:
            case RESPONSE_LONG:
            case COMMAND:
            case COMMAND_SHORT:
            case COMMAND_LONG:
                return true;
            default:
                return false;
        }
    }

    /**
     * Fixed data structure of old meters: two counters. The codes of their units are not translated, both are reported as
     * plain numbers with the unit code as the header.
     */
    private void decodeFixedData(MBusFixedData fixedData, MBusTelegram telegram) {
        telegram.addressPresent = true;
        telegram.address.set(fixedData.getIdentificationNumber(), 0, 0, fixedData.getMediumHigh() << 2 | fixedData.getMediumLow());
        setHeader(telegram, fixedData.getAccessNumber(), fixedData.getStatus());
        telegram.data.set(raw.array(), raw.offset() + 1, fixedData.lengthInBytes());
        boolean binary = (fixedData.getStatus() & 0x01) != 0;
        addCounter(telegram, 0, fixedData.getUnit1(), fixedData.getCounter1(), binary);
        addCounter(telegram, 1, fixedData.getUnit2(), fixedData.getCounter2(), binary);
    }

    private void addCounter(MBusTelegram telegram, int index, int unit, long counter, boolean binary) {
        MBusRecord record = telegram.records.add();
        record.reset();
        fixedUnits[index] = (byte) unit;
        record.header.set(fixedUnits, index, 1);
        record.data.set(telegram.data.array(), telegram.data.offset() + 8 + 4 * index, 4);
        record.subUnit = index;
        long value = 0;
        if (binary) {
            value = counter;
        } else {
            for (int shift = 28; shift >= 0; shift -= 4) {
                long digit = counter >> shift & 0x0F;
                if (digit > 9) {
                    return;
                }
                value = value * 10 + digit;
            }
        }
        record.type = MBusValueType.NUMBER;
        record.mantissa = value;
    }

    private static void setHeader(MBusTelegram telegram, MBusShortHeader header) {
        setHeader(telegram, header.getAccessNumber(), header.getStatus());
    }

    private static void setHeader(MBusTelegram telegram, int accessNumber, int status) {
        telegram.accessNumber = accessNumber;
        telegram.status = status;
    }

    /**
     * The address of the long header belongs to the meter, the one of the link layer could be the one of a radio adapter.
     */
    private static MBusAddress getAddress(MBusUserData userData, MBusAddress linkAddress, MBusTelegram telegram) {
        if (userData.getLongHeader() != null) {
            telegram.address.set(userData.getLongHeader().getHeader().getAddress());
        } else if (linkAddress != null) {
            telegram.address.set(linkAddress.toLong());
        } else {
            return null;
        }
        telegram.addressPresent = true;
        return telegram.address;
    }

    private static MBusConfigurationField getConfiguration(MBusUserData userData) {
        switch (userData.getHeaderType()) {
            case LONG:
                return userData.getLongHeader().getHeader().getConfiguration();
            case SHORT:
                return userData.getShortHeader().getHeader().getConfiguration();
            case COMPACT_SHORT:
                return userData.getCompactShortHeader().getHeader().getConfiguration();
            case FORMAT_SHORT:
                return userData.getFormatShortHeader().getHeader().getConfiguration();
            default:
                return null;
        }
    }

}
