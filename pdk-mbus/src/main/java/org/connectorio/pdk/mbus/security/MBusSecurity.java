// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.security;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.protocol.MBusConfigurationField;
import org.connectorio.pdk.mbus.protocol.MBusFunctions;
import org.connectorio.pdk.mbus.protocol.MBusSecurityMode;

import java.security.GeneralSecurityException;
import java.util.Arrays;

/**
 * Security services of the extended link layer (EN 13757-4), of the transport layer and of the authentication and
 * fragmentation layer (EN 13757-7, OMS Volume 2). An instance must not be shared between threads.
 *
 * <p>Target arrays have to be large enough for the entire data.</p>
 */
public final class MBusSecurity {

    private static final int BLOCK_SIZE = MBusCrypto.BLOCK_SIZE;
    private static final byte FILLER = 0x2F;

    // Constants of the key derivation function for messages sent by the meter
    private static final int DERIVE_ENCRYPTION_KEY = 0x00;
    private static final int DERIVE_MAC_KEY = 0x01;
    private static final int KEY_DERIVATION_CMAC = 1;

    // Bits of AFL.MCL
    private static final int MCL_MESSAGE_LENGTH = 0x40;
    private static final int MCL_MESSAGE_COUNTER = 0x20;

    private final MBusKeyStore keyStore;
    private final MBusCrypto crypto = new MBusCrypto();
    private final byte[] iv = new byte[BLOCK_SIZE];

    public MBusSecurity(MBusKeyStore keyStore) {
        this.keyStore = keyStore;
    }

    /**
     * Decrypts the content of the extended link layer: payload CRC and the payload.
     *
     * @param address address of the link layer, which is a part of the initialization vector.
     * @param alternative another candidate for this address, may be null.
     * @param communicationControl CC field
     * @param session the four bytes of the session number
     */
    public MBusResult decryptSession(MBusAddress address, MBusAddress alternative, int communicationControl, ByteSlice session,
                                     ByteSlice data, byte[] target) {
        int encryption = session.getUnsigned(3) >> 5;
        if (encryption > 1) {
            return MBusResult.UNSUPPORTED;
        }
        boolean keyFound = false;
        if (encryption == 1) {
            for (int i = 0; i < 2; i++) {
                MBusAddress candidate = i == 0 ? address : alternative;
                MBusKey key = candidate == null ? null : keyStore.find(candidate.getIdentificationNumber());
                if (key == null) {
                    continue;
                }
                keyFound = true;
                candidate.copyLinkLayerBytes(iv, 0);
                // The hop count is changed by repeaters and does not take part. The last three bytes (frame number and
                // block counter) stay zero, there is one frame per session.
                iv[8] = (byte) (communicationControl & 0xEF);
                session.copyTo(iv, 9);
                Arrays.fill(iv, 13, BLOCK_SIZE, (byte) 0);
                try {
                    crypto.ctr(key, iv, data.array(), data.offset(), data.length(), target, 0);
                } catch (GeneralSecurityException e) {
                    return MBusResult.UNSUPPORTED;
                }
                if (hasValidCrc(target, data.length())) {
                    return MBusResult.OK;
                }
            }
        }
        // Some receivers know the keys and decrypt telegrams on their own, but leave the header as it was.
        data.copyTo(target, 0);
        if (hasValidCrc(target, data.length())) {
            return MBusResult.OK;
        }
        return encryption == 0 ? MBusResult.MALFORMED : keyFound ? MBusResult.WRONG_KEY : MBusResult.KEY_MISSING;
    }

    private static boolean hasValidCrc(byte[] data, int length) {
        return length > 2 && MBusFunctions.crc(data, 2, length - 2) == ((data[0] & 0xFF) | (data[1] & 0xFF) << 8);
    }

    /**
     * Decrypts the content of the transport layer. The target gets plain data records including the part of the message
     * which was not encrypted at all, but without the authentication tag, see {@link #getTagLength}.
     *
     * @param header transport layer header including the CI field, needed as associated data
     * @param data everything after the header
     * @param counter message counter transmitted by the AFL, -1 if there is none.
     */
    public MBusResult decryptTransport(MBusAddress address, int accessNumber, MBusConfigurationField configuration,
                                       ByteSlice header, ByteSlice data, long counter, byte[] target) {
        MBusSecurityMode mode = MBusSecurityMode.of(configuration.getSecurityMode());
        if (mode == null) {
            return MBusResult.UNSUPPORTED;
        }
        try {
            switch (mode) {
                case NONE:
                    data.copyTo(target, 0);
                    return MBusResult.OK;
                case AES_CBC_DYNAMIC_IV:
                case AES_CBC_EPHEMERAL_KEY:
                    return decryptCbc(mode, address, accessNumber, configuration, data, counter, target);
                case AES_CCM:
                    return decryptCcm(address, configuration, header, data, target);
                default:
                    return MBusResult.UNSUPPORTED;
            }
        } catch (GeneralSecurityException e) {
            return MBusResult.UNSUPPORTED;
        }
    }

    /**
     * @return number of bytes at the end of the data which are not a part of the content.
     */
    public static int getTagLength(MBusConfigurationField configuration) {
        return configuration.getSecurityMode() == MBusSecurityMode.AES_CCM.getValue() ? 4 + 4 * (configuration.getExtension2() & 0x03) : 0;
    }

    private MBusResult decryptCbc(MBusSecurityMode mode, MBusAddress address, int accessNumber, MBusConfigurationField configuration,
                                  ByteSlice data, long counter, byte[] target) throws GeneralSecurityException {
        int encryptedLength = (configuration.getEncryptedLength() >> 4) * BLOCK_SIZE;
        if (encryptedLength > data.length()) {
            return MBusResult.MALFORMED;
        }
        data.copyTo(target, 0);
        if (encryptedLength == 0) {
            return MBusResult.OK;
        }
        MBusKey key = keyStore.find(address.getIdentificationNumber());
        if (mode == MBusSecurityMode.AES_CBC_DYNAMIC_IV) {
            address.copyLinkLayerBytes(iv, 0);
            Arrays.fill(iv, 8, BLOCK_SIZE, (byte) accessNumber);
        } else {
            if (counter < 0) {
                return MBusResult.MALFORMED;
            }
            if (!isDerivationSupported(configuration)) {
                return MBusResult.UNSUPPORTED;
            }
            key = key == null ? null : derive(key, DERIVE_ENCRYPTION_KEY, counter, address);
            Arrays.fill(iv, (byte) 0);
        }
        if (key == null) {
            return MBusResult.KEY_MISSING;
        }
        crypto.decryptCbc(key, iv, data.array(), data.offset(), encryptedLength, target, 0);
        return target[0] == FILLER && target[1] == FILLER ? MBusResult.OK : MBusResult.WRONG_KEY;
    }

    private MBusResult decryptCcm(MBusAddress address, MBusConfigurationField configuration, ByteSlice header, ByteSlice data,
                                  byte[] target) throws GeneralSecurityException {
        int tagLength = getTagLength(configuration);
        int encryptedLength = data.length() - tagLength;
        if (encryptedLength < 0) {
            return MBusResult.MALFORMED;
        }
        if (configuration.getEncryptedLength() != 0xFF && configuration.getEncryptedLength() != encryptedLength) {
            // Partial encryption
            return MBusResult.UNSUPPORTED;
        }
        if (!isDerivationSupported(configuration)) {
            return MBusResult.UNSUPPORTED;
        }
        MBusKey key = keyStore.find(address.getIdentificationNumber());
        if (key == null) {
            return MBusResult.KEY_MISSING;
        }
        long counter = configuration.getMessageCounter();
        // Address, zero, message counter (big endian)
        byte[] nonce = new byte[13];
        address.copyLinkLayerBytes(nonce, 0);
        for (int i = 0; i < 4; i++) {
            nonce[12 - i] = (byte) (counter >> 8 * i);
        }
        // The message counter is the last field of the header and does not belong to the associated data
        boolean valid = crypto.decryptCcm(derive(key, DERIVE_ENCRYPTION_KEY, counter, address), nonce,
            header.array(), header.offset(), header.length() - 4, data.array(), data.offset(), data.length(), tagLength, target);
        return valid ? MBusResult.OK : MBusResult.WRONG_KEY;
    }

    /**
     * Verifies the message authentication code transmitted by the AFL.
     *
     * @param configuration configuration field of the transport layer, may be null.
     * @param counter message counter, -1 if there is none.
     * @param messageLength length field, -1 if there is none.
     * @param message complete (reassembled) message covered by the code
     */
    public MBusResult verifyMac(MBusAddress address, MBusConfigurationField configuration, int messageControl, long counter,
                                int messageLength, ByteSlice mac, ByteSlice message) {
        int type = messageControl & 0x0F;
        if (type < 4 || type > 7) {
            return MBusResult.UNSUPPORTED;
        }
        boolean lengthIncluded = (messageControl & MCL_MESSAGE_LENGTH) != 0;
        if (mac.length() != 4 * (type - 3) || counter < 0 || lengthIncluded && messageLength < 0) {
            return MBusResult.MALFORMED;
        }
        if (configuration != null && !isDerivationSupported(configuration)) {
            return MBusResult.UNSUPPORTED;
        }
        MBusKey key = keyStore.find(address.getIdentificationNumber());
        if (key == null) {
            return MBusResult.KEY_MISSING;
        }
        byte[] input = new byte[7 + message.length()];
        int length = 0;
        input[length++] = (byte) messageControl;
        if ((messageControl & MCL_MESSAGE_COUNTER) != 0) {
            length = writeLittleEndian(input, length, counter, 4);
        }
        if (lengthIncluded) {
            length = writeLittleEndian(input, length, messageLength, 2);
        }
        message.copyTo(input, length);
        try {
            byte[] expected = crypto.cmac(derive(key, DERIVE_MAC_KEY, counter, address), input, length + message.length());
            return MBusCrypto.isEqual(expected, mac.array(), mac.offset(), mac.length()) ? MBusResult.OK : MBusResult.WRONG_KEY;
        } catch (GeneralSecurityException e) {
            return MBusResult.UNSUPPORTED;
        }
    }

    private static boolean isDerivationSupported(MBusConfigurationField configuration) {
        return !configuration.hasExtension() || (configuration.getExtension() >> 4 & 0x03) == KEY_DERIVATION_CMAC;
    }

    /**
     * Key derivation function: CMAC(key, constant | counter | identification number | 7 times 07h)
     */
    private MBusKey derive(MBusKey key, int constant, long counter, MBusAddress address) throws GeneralSecurityException {
        byte[] input = new byte[BLOCK_SIZE];
        input[0] = (byte) constant;
        writeLittleEndian(input, 1, counter, 4);
        writeLittleEndian(input, 5, address.getIdentificationNumber(), 4);
        Arrays.fill(input, 9, BLOCK_SIZE, (byte) 0x07);
        return new MBusKey(crypto.cmac(key, input, input.length));
    }

    private static int writeLittleEndian(byte[] target, int offset, long value, int length) {
        for (int i = 0; i < length; i++) {
            target[offset + i] = (byte) (value >> 8 * i);
        }
        return offset + length;
    }

}
