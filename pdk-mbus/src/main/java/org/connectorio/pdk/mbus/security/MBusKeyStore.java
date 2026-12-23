// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.security;

import java.util.Arrays;

/**
 * AES-128 keys of meters by their identification numbers. Keys can be added at any time by any thread.
 */
public final class MBusKeyStore {

    private volatile Keys keys = new Keys(new long[0], new MBusKey[0]);
    private volatile MBusKey defaultKey;

    /**
     * @param identificationNumber the 8 digits printed on the meter
     * @param key 32 hexadecimal digits
     */
    public MBusKeyStore add(String identificationNumber, String key) {
        if (!identificationNumber.matches("[0-9A-Fa-f]{8}")) {
            throw new IllegalArgumentException("Identification number has to consist of 8 digits");
        }
        return add(Long.parseLong(identificationNumber, 16), parse(key));
    }

    /**
     * @param identificationNumber BCD, for example 0x12345678
     */
    public synchronized MBusKeyStore add(long identificationNumber, byte[] key) {
        MBusKey value = new MBusKey(key);
        Keys current = keys;
        int index = Arrays.binarySearch(current.numbers, identificationNumber);
        if (index >= 0) {
            MBusKey[] values = current.values.clone();
            values[index] = value;
            keys = new Keys(current.numbers, values);
            return this;
        }
        int position = -index - 1;
        int size = current.numbers.length;
        long[] numbers = Arrays.copyOf(current.numbers, size + 1);
        MBusKey[] values = Arrays.copyOf(current.values, size + 1);
        System.arraycopy(current.numbers, position, numbers, position + 1, size - position);
        System.arraycopy(current.values, position, values, position + 1, size - position);
        numbers[position] = identificationNumber;
        values[position] = value;
        keys = new Keys(numbers, values);
        return this;
    }

    /**
     * @param key 32 hexadecimal digits, used for all meters without a key of their own.
     */
    public MBusKeyStore setDefault(String key) {
        return setDefault(parse(key));
    }

    public MBusKeyStore setDefault(byte[] key) {
        defaultKey = new MBusKey(key);
        return this;
    }

    MBusKey find(long identificationNumber) {
        Keys current = keys;
        int index = Arrays.binarySearch(current.numbers, identificationNumber);
        return index >= 0 ? current.values[index] : defaultKey;
    }

    private static byte[] parse(String key) {
        // Never put the value into the message
        if (!key.matches("[0-9A-Fa-f]{32}")) {
            throw new IllegalArgumentException("Key has to consist of 32 hexadecimal digits");
        }
        byte[] result = new byte[16];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(key.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

    private static final class Keys {
        private final long[] numbers;
        private final MBusKey[] values;

        private Keys(long[] numbers, MBusKey[] values) {
            this.numbers = numbers;
            this.values = values;
        }
    }

}
