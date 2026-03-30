/*
 * Copyright (C) 2017 Genymobile
 * Copyright (C) 2026 GnirehtetFast contributors
 *
 * Modified for the GnirehtetFast fork.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.genymobile.gnirehtet;

import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Wrapper for writing one IP packet at a time to an {@link OutputStream}.
 */
@SuppressWarnings("checkstyle:MagicNumber")
public class IPPacketOutputStream extends OutputStream {

    private static final String TAG = IPPacketOutputStream.class.getSimpleName();

    private static final int MAX_IP_PACKET_LENGTH = 1 << 16; // packet length is stored on 16 bits
    private static final int IPV4_PROTOCOL_OFFSET = 9;

    private final OutputStream target;
    private final PacketObserver observer;
    // must always accept 1 full packet + any partial packet
    private final byte[] pending = new byte[2 * MAX_IP_PACKET_LENGTH];
    private int pendingLength;

    public IPPacketOutputStream(OutputStream target) {
        this(target, PacketObserver.NO_OP);
    }

    public IPPacketOutputStream(OutputStream target, PacketObserver observer) {
        this.target = target;
        this.observer = observer == null ? PacketObserver.NO_OP : observer;
    }

    @Override
    public void close() throws IOException {
        target.close();
    }

    @Override
    public void flush() throws IOException {
        target.flush();
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (len > MAX_IP_PACKET_LENGTH) {
            throw new IOException("IPPacketOutputStream does not support writing more than one packet at a time");
        }

        if (pendingLength > 0) {
            appendToPending(b, off, len);
            processPending();
            return;
        }

        processInput(b, off, len);
    }

    @Override
    public void write(int b) throws IOException {
        if (pendingLength >= pending.length) {
            throw new IOException("IPPacketOutputStream buffer is full");
        }
        pending[pendingLength++] = (byte) b;
        processPending();
    }

    private void processInput(byte[] source, int offset, int length) throws IOException {
        int end = offset + length;
        while (offset < end) {
            int packetLength = readPacketLength(source, offset, end - offset);
            if (packetLength == -1) {
                stashPending(source, offset, end - offset);
                return;
            }

            if (packetLength > end - offset) {
                stashPending(source, offset, end - offset);
                return;
            }

            int protocol = readPacketProtocol(source, offset, end - offset);
            observer.onPacketIdentified(protocol, packetLength);
            long startNs = System.nanoTime();
            target.write(source, offset, packetLength);
            observer.onPacketWritten(protocol, packetLength, System.nanoTime() - startNs);
            offset += packetLength;
        }
    }

    private void processPending() throws IOException {
        int consumed = 0;
        while (consumed < pendingLength) {
            int packetLength = readPacketLength(pending, consumed, pendingLength - consumed);
            if (packetLength == -1 || packetLength > pendingLength - consumed) {
                break;
            }

            int protocol = readPacketProtocol(pending, consumed, pendingLength - consumed);
            observer.onPacketIdentified(protocol, packetLength);
            long startNs = System.nanoTime();
            target.write(pending, consumed, packetLength);
            observer.onPacketWritten(protocol, packetLength, System.nanoTime() - startNs);
            consumed += packetLength;
        }

        if (consumed == 0) {
            return;
        }

        int remaining = pendingLength - consumed;
        if (remaining > 0) {
            System.arraycopy(pending, consumed, pending, 0, remaining);
        }
        pendingLength = remaining;
    }

    private void appendToPending(byte[] source, int offset, int length) throws IOException {
        if (pendingLength + length > pending.length) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, length + " must be <= than " + (pending.length - pendingLength));
                Log.e(TAG, "pendingLength=" + pendingLength + ", capacity=" + pending.length);
                throw new AssertionError("Buffer is unexpectedly full");
            }
            throw new IOException("IPPacketOutputStream buffer is full");
        }
        System.arraycopy(source, offset, pending, pendingLength, length);
        pendingLength += length;
    }

    private void stashPending(byte[] source, int offset, int length) throws IOException {
        if (length == 0) {
            return;
        }
        appendToPending(source, offset, length);
    }

    private static int readPacketLength(byte[] data, int offset, int available) throws IOException {
        int version = readPacketVersion(data, offset, available);
        if (version == -1) {
            return -1;
        }
        if (version != 4) {
            Log.e(TAG, "Unsupported packet received, IP version is:" + version);
            throw new IOException("Unsupported IP version: " + version);
        }
        if (available < 4) {
            return -1;
        }
        return ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    private static int readPacketVersion(byte[] data, int offset, int available) {
        if (available <= 0) {
            return -1;
        }
        return (data[offset] & 0xf0) >> 4;
    }

    private static int readPacketProtocol(byte[] data, int offset, int available) {
        if (available < IPV4_PROTOCOL_OFFSET + 1) {
            return -1;
        }
        return data[offset + IPV4_PROTOCOL_OFFSET] & 0xff;
    }

    /**
     * Read the packet IP version, assuming that an IP packets is stored at absolute position 0.
     *
     * @param buffer the buffer
     * @return the IP version, or {@code -1} if not available
     */
    public static int readPacketVersion(ByteBuffer buffer) {
        if (!buffer.hasRemaining()) {
            // buffer is empty
            return -1;
        }
        // version is stored in the 4 first bits
        byte versionAndIHL = buffer.get(buffer.position());
        return (versionAndIHL & 0xf0) >> 4;
    }

    /**
     * Read the packet length, assuming thatan IP packet is stored at absolute position 0.
     *
     * @param buffer the buffer
     * @return the packet length, or {@code -1} if not available
     */
    public static int readPacketLength(ByteBuffer buffer) {
        if (buffer.limit() < buffer.position() + 4) {
            // buffer does not even contains the length field
            return -1;
        }
        // packet length is 16 bits starting at offset 2
        return Binary.unsigned(buffer.getShort(buffer.position() + 2));
    }

    public static int readPacketProtocol(ByteBuffer buffer) {
        if (buffer.limit() < buffer.position() + IPV4_PROTOCOL_OFFSET + 1) {
            return -1;
        }
        return Binary.unsigned(buffer.get(buffer.position() + IPV4_PROTOCOL_OFFSET));
    }

    interface PacketObserver {
        PacketObserver NO_OP = new PacketObserver() {
            @Override
            public void onPacketIdentified(int protocol, int packetLength) {
                // no-op
            }

            @Override
            public void onPacketWritten(int protocol, int packetLength, long durationNs) {
                // no-op
            }
        };

        void onPacketIdentified(int protocol, int packetLength);

        void onPacketWritten(int protocol, int packetLength, long durationNs);
    }
}
