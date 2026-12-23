// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.security;

import javax.crypto.spec.SecretKeySpec;

/**
 * AES-128 key. It has no string representation on purpose.
 */
final class MBusKey {

    final SecretKeySpec specification;

    MBusKey(byte[] key) {
        if (key.length != 16) {
            throw new IllegalArgumentException("Key has to consist of 16 bytes");
        }
        specification = new SecretKeySpec(key, "AES");
    }

}
