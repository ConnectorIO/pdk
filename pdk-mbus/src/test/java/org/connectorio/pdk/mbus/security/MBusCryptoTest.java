// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.security;

import org.junit.jupiter.api.Test;

import static org.connectorio.pdk.mbus.TestFrames.hex;
import static org.junit.jupiter.api.Assertions.*;

class MBusCryptoTest {

    private final MBusCrypto crypto = new MBusCrypto();

    /** Test vectors of RFC 4493 */
    @Test
    void cmac() throws Exception {
        MBusKey key = new MBusKey(hex("2b7e151628aed2a6abf7158809cf4f3c"));
        byte[] message = hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51"
            + "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710");
        assertArrayEquals(hex("bb1d6929e95937287fa37d129b756746"), crypto.cmac(key, message, 0));
        assertArrayEquals(hex("070a16b46b4d4144f79bdd9dd04a287c"), crypto.cmac(key, message, 16));
        assertArrayEquals(hex("dfa66747de9ae63030ca32611497c827"), crypto.cmac(key, message, 40));
        assertArrayEquals(hex("51f0bebf7e3b9d92fc49741779363cfe"), crypto.cmac(key, message, 64));
    }

    /** Packet vector 1 of RFC 3610 */
    @Test
    void ccm() throws Exception {
        MBusKey key = new MBusKey(hex("C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF"));
        byte[] nonce = hex("00000003020100A0A1A2A3A4A5");
        byte[] associated = hex("0001020304050607");
        byte[] data = hex("588C979A61C663D2F066D0C2C0F989806D5F6B61DAC38417E8D12CFDF926E0");
        byte[] target = new byte[23];
        assertTrue(crypto.decryptCcm(key, nonce, associated, 0, 8, data, 0, data.length, 8, target));
        assertArrayEquals(hex("08090A0B0C0D0E0F101112131415161718191A1B1C1D1E"), target);

        data[3] ^= 1;
        assertFalse(crypto.decryptCcm(key, nonce, associated, 0, 8, data, 0, data.length, 8, target));
    }

    @Test
    void keyStore() {
        MBusKeyStore store = new MBusKeyStore();
        assertNull(store.find(0x12345678));
        store.add("12345678", "00".repeat(16)).add("00000001", "11".repeat(16)).add("99999999", "22".repeat(16));
        assertEquals(0x11, store.find(1).specification.getEncoded()[0]);
        assertEquals(0x00, store.find(0x12345678).specification.getEncoded()[0]);
        assertEquals(0x22, store.find(0x99999999L).specification.getEncoded()[0]);
        store.add("12345678", "33".repeat(16)).setDefault("44".repeat(16));
        assertEquals(0x33, store.find(0x12345678).specification.getEncoded()[0]);
        assertEquals(0x44, store.find(2).specification.getEncoded()[0]);
    }

    @Test
    void invalidKeyIsNotDisclosed() {
        String key = "00112233445566778899AABBCCDDEE";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> new MBusKeyStore().setDefault(key));
        assertFalse(error.getMessage().contains(key));
    }

}
