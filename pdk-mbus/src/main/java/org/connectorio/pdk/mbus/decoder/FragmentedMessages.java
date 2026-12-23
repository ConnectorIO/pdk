// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.protocol.MBusAuthenticationFragmentationHeader;

/**
 * Messages which are not complete yet. Entries are reused.
 */
final class FragmentedMessages {

    private static final int MAXIMUM_PENDING = 64;
    private static final int MAXIMUM_MESSAGE_SIZE = 0xFFFF;

    private final Entry[] entries = new Entry[MAXIMUM_PENDING];
    private long clock;

    /**
     * @return null if the fragment does not continue the previous one. The message is dropped then.
     */
    Entry add(long source, MBusAuthenticationFragmentationHeader header, ByteSlice data) {
        int fragment = header.getFragmentId();
        Entry entry = find(source);
        // Messages which are not fragmented have fragment id 0 or 1
        if (fragment <= 1) {
            entry = entry == null ? allocate() : entry;
            entry.start(source);
        } else if (entry == null) {
            return null;
        } else if (fragment != entry.lastFragment + 1 || entry.length + data.length() > MAXIMUM_MESSAGE_SIZE) {
            release(entry);
            return null;
        }
        entry.lastUse = ++clock;
        entry.append(header, data);
        return entry;
    }

    /**
     * Allows the entry to be used by the next message, its content remains valid until then.
     */
    void release(Entry entry) {
        entry.active = false;
    }

    private Entry find(long source) {
        for (Entry entry : entries) {
            if (entry != null && entry.active && entry.source == source) {
                return entry;
            }
        }
        return null;
    }

    private Entry allocate() {
        Entry oldest = null;
        for (int i = 0; i < entries.length; i++) {
            if (entries[i] == null) {
                return entries[i] = new Entry();
            }
            if (!entries[i].active) {
                return entries[i];
            }
            if (oldest == null || entries[i].lastUse < oldest.lastUse) {
                oldest = entries[i];
            }
        }
        return oldest;
    }

    static final class Entry {
        private boolean active;
        private long source;
        private long lastUse;
        private int lastFragment;
        private final WorkBuffer data = new WorkBuffer();
        private int length;

        final byte[] mac = new byte[256];
        int macLength;
        /** The following fields are -1 if they were not transmitted. */
        int messageControl;
        long messageCounter;
        int messageLength;

        private void start(long source) {
            this.source = source;
            active = true;
            length = 0;
            macLength = 0;
            messageControl = -1;
            messageCounter = -1;
            messageLength = -1;
        }

        private void append(MBusAuthenticationFragmentationHeader header, ByteSlice fragment) {
            lastFragment = header.getFragmentId();
            if (header.hasMessageControl()) {
                messageControl = header.getMessageControl();
            }
            if (header.hasMessageCounter()) {
                messageCounter = header.getMessageCounter();
            }
            if (header.hasMessageLength()) {
                messageLength = header.getMessageLength();
            }
            if (header.isMacPresent()) {
                macLength = header.getMac().length();
                header.getMac().copyTo(mac, 0);
            }
            fragment.copyTo(data.ensure(length + fragment.length()), length);
            length += fragment.length();
        }

        ByteSlice content() {
            return data.slice(length);
        }
    }

}
