// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.security;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/**
 * Cryptographic primitives based on AES provided by the JDK. Ciphers are reused, but the JDK still allocates a little
 * for each message. An instance must not be shared between threads.
 */
final class MBusCrypto {

    static final int BLOCK_SIZE = 16;

    private final Cipher ctr;
    private final Cipher cbc;
    private final Cipher block;

    MBusCrypto() {
        try {
            ctr = Cipher.getInstance("AES/CTR/NoPadding");
            cbc = Cipher.getInstance("AES/CBC/NoPadding");
            block = Cipher.getInstance("AES/ECB/NoPadding");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES is not available", e);
        }
    }

    /**
     * Encryption and decryption are the same operation.
     */
    void ctr(MBusKey key, byte[] iv, byte[] data, int offset, int length, byte[] target, int targetOffset) throws GeneralSecurityException {
        ctr.init(Cipher.DECRYPT_MODE, key.specification, new IvParameterSpec(iv));
        ctr.doFinal(data, offset, length, target, targetOffset);
    }

    void decryptCbc(MBusKey key, byte[] iv, byte[] data, int offset, int length, byte[] target, int targetOffset) throws GeneralSecurityException {
        cbc.init(Cipher.DECRYPT_MODE, key.specification, new IvParameterSpec(iv));
        cbc.doFinal(data, offset, length, target, targetOffset);
    }

    byte[] cmac(MBusKey key, byte[] message, int length) throws GeneralSecurityException {
        block.init(Cipher.ENCRYPT_MODE, key.specification);
        byte[] subKey = block.doFinal(new byte[BLOCK_SIZE]);
        doubleBlock(subKey);
        int blocks = Math.max(1, (length + BLOCK_SIZE - 1) / BLOCK_SIZE);
        byte[] padded = Arrays.copyOf(Arrays.copyOf(message, length), blocks * BLOCK_SIZE);
        if (length == 0 || length % BLOCK_SIZE != 0) {
            padded[length] = (byte) 0x80;
            doubleBlock(subKey);
        }
        for (int i = 0; i < BLOCK_SIZE; i++) {
            padded[padded.length - BLOCK_SIZE + i] ^= subKey[i];
        }
        return cbcMac(padded);
    }

    /**
     * @param data cipher text followed by the authentication tag
     * @param associated array which contains the associated data
     * @return false if the tag does not match
     */
    boolean decryptCcm(MBusKey key, byte[] nonce, byte[] associated, int associatedOffset, int associatedLength,
                       byte[] data, int offset, int length, int tagLength, byte[] target) throws GeneralSecurityException {
        int lengthSize = 15 - nonce.length;
        int plainLength = length - tagLength;

        // Counter blocks: flags, nonce, counter. Counter zero is used for the tag, the payload starts with one. The tag
        // is put into a block of its own to get both with a single run.
        byte[] counter = new byte[BLOCK_SIZE];
        counter[0] = (byte) (lengthSize - 1);
        System.arraycopy(nonce, 0, counter, 1, nonce.length);
        byte[] run = new byte[BLOCK_SIZE + plainLength];
        System.arraycopy(data, offset + plainLength, run, 0, tagLength);
        System.arraycopy(data, offset, run, BLOCK_SIZE, plainLength);
        ctr(key, counter, run, 0, run.length, run, 0);

        // B0, length prefixed associated data and the payload, the last two padded to full blocks
        int associatedSize = associatedLength == 0 ? 0 : roundUp(associatedLength + 2);
        byte[] macInput = new byte[BLOCK_SIZE + associatedSize + roundUp(plainLength)];
        macInput[0] = (byte) ((associatedLength > 0 ? 0x40 : 0) | (tagLength - 2) / 2 << 3 | lengthSize - 1);
        System.arraycopy(nonce, 0, macInput, 1, nonce.length);
        macInput[14] = (byte) (plainLength >> 8);
        macInput[15] = (byte) plainLength;
        if (associatedLength > 0) {
            macInput[16] = (byte) (associatedLength >> 8);
            macInput[17] = (byte) associatedLength;
            System.arraycopy(associated, associatedOffset, macInput, 18, associatedLength);
        }
        System.arraycopy(run, BLOCK_SIZE, macInput, BLOCK_SIZE + associatedSize, plainLength);
        block.init(Cipher.ENCRYPT_MODE, key.specification);
        if (!isEqual(cbcMac(macInput), run, 0, tagLength)) {
            return false;
        }
        System.arraycopy(run, BLOCK_SIZE, target, 0, plainLength);
        return true;
    }

    /**
     * Compares in constant time.
     */
    static boolean isEqual(byte[] expected, byte[] actual, int offset, int length) {
        int difference = 0;
        for (int i = 0; i < length; i++) {
            difference |= expected[i] ^ actual[offset + i];
        }
        return difference == 0;
    }

    private byte[] cbcMac(byte[] data) throws GeneralSecurityException {
        byte[] state = new byte[BLOCK_SIZE];
        for (int offset = 0; offset < data.length; offset += BLOCK_SIZE) {
            for (int i = 0; i < BLOCK_SIZE; i++) {
                state[i] ^= data[offset + i];
            }
            block.doFinal(state, 0, BLOCK_SIZE, state, 0);
        }
        return state;
    }

    private static void doubleBlock(byte[] block) {
        boolean overflow = (block[0] & 0x80) != 0;
        for (int i = 0; i < BLOCK_SIZE; i++) {
            int carry = i + 1 < BLOCK_SIZE ? (block[i + 1] & 0xFF) >> 7 : 0;
            block[i] = (byte) (block[i] << 1 | carry);
        }
        if (overflow) {
            block[BLOCK_SIZE - 1] ^= (byte) 0x87;
        }
    }

    private static int roundUp(int length) {
        return (length + BLOCK_SIZE - 1) / BLOCK_SIZE * BLOCK_SIZE;
    }

}
