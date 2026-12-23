// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;

import java.util.Arrays;

/**
 * Array which grows up to the largest size ever needed, for intermediate results.
 */
final class WorkBuffer {

    private byte[] data = new byte[256];
    private final ByteSlice content = new ByteSlice();

    /**
     * @return array of at least this size, its previous content is preserved.
     */
    byte[] ensure(int size) {
        if (size > data.length) {
            data = Arrays.copyOf(data, Math.max(size, 2 * data.length));
        }
        return data;
    }

    /**
     * Defines how much of the array is in use.
     */
    ByteSlice slice(int length) {
        return content.set(data, 0, length);
    }

    ByteSlice content() {
        return content;
    }

}
