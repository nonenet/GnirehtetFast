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

package com.genymobile.gnirehtet.relay;

import java.io.IOException;
import java.util.ArrayDeque;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;

public class Client {

    private static final String TAG = Client.class.getSimpleName();
    private static final int NETWORK_TO_CLIENT_BUFFER_SIZE = 16 * 1024 * 1024;
    private static final int TUNNEL_SOCKET_BUFFER_SIZE = 8 * 1024 * 1024;
    static final int TUNNEL_WRITE_BURST_LIMIT_BYTES = 512 * 1024;
    private static final long BUFFER_FULL_LOG_INTERVAL_MS = 1000;

    private static int nextId = 0;

    private final int id;
    private final SocketChannel clientChannel;
    private final SelectionKey selectionKey;
    private final Selector selector;
    private final ClientCallbacks callbacks;
    private final CloseListener<Client> closeListener;
    private int interests;

    private final IPv4PacketBuffer clientToNetwork = new IPv4PacketBuffer();
    private final StreamBuffer networkToClient = new StreamBuffer(NETWORK_TO_CLIENT_BUFFER_SIZE);
    private final boolean udpStatsEnabled;
    private final ArrayDeque<TunnelWriteSegment> pendingTunnelWrites;

    // store the remaining bytes of "id" to send to the client before relaying any data
    private ByteBuffer pendingIdBuffer;
    private long lastBufferFullLogTime;
    private int suppressedBufferFullLogs;

    public Client(Selector selector, SocketChannel clientChannel, ClientCallbacks callbacks, CloseListener<Client> closeListener)
            throws ClosedChannelException {
        id = nextId++;
        this.selector = selector;
        this.clientChannel = clientChannel;
        this.callbacks = callbacks;
        pendingIdBuffer = createIntBuffer(id);
        try {
            configureTunnelSocket();
        } catch (IOException e) {
            throw new ClosedChannelException();
        }

        SelectionHandler selectionHandler = (selectionKey) -> {
            if (selectionKey.isValid() && selectionKey.isWritable()) {
                processSend();
            }
            if (selectionKey.isValid() && selectionKey.isReadable()) {
                processReceive();
            }
            if (selectionKey.isValid()) {
                updateInterests();
            }
        };
        // on start, we are interested only in writing (we must first send the client id)
        interests = SelectionKey.OP_WRITE;
        selectionKey = clientChannel.register(selector, interests, selectionHandler);

        this.closeListener = closeListener;
        udpStatsEnabled = callbacks.isUdpStatsEnabled();
        pendingTunnelWrites = udpStatsEnabled ? new ArrayDeque<TunnelWriteSegment>() : null;
        try {
            callbacks.onClientConnected(this, selector);
        } catch (IOException e) {
            selectionKey.cancel();
            throw new ClosedChannelException();
        }
    }

    private static ByteBuffer createIntBuffer(int value) {
        final int intSize = 4;
        ByteBuffer buffer = ByteBuffer.allocate(intSize);
        buffer.putInt(value);
        buffer.flip();
        return buffer;
    }

    public int getId() {
        return id;
    }

    public Selector getSelector() {
        return selector;
    }

    private void processReceive() {
        if (!read()) {
            close();
            return;
        }
        pushToNetwork();
    }

    private void processSend() {
        if (mustSendId()) {
            if (!sendId()) {
                close();
            }
            return;
        }
        if (!write()) {
            close();
            return;
        }
    }

    private boolean read() {
        try {
            return clientToNetwork.readFrom(clientChannel) != -1;
        } catch (IOException e) {
            Log.e(TAG, "Cannot read", e);
            return false;
        }
    }

    private synchronized boolean write() {
        try {
            int remainingBurst = TUNNEL_WRITE_BURST_LIMIT_BYTES;
            while (!networkToClient.isEmpty() && remainingBurst > 0) {
                int written = writeBufferedChunk(remainingBurst);
                if (written == -1) {
                    return false;
                }
                if (written == 0) {
                    break;
                }
                remainingBurst -= written;
            }
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Cannot write", e);
            return false;
        }
    }

    private boolean mustSendId() {
        return pendingIdBuffer != null && pendingIdBuffer.hasRemaining();
    }

    private boolean sendId() {
        assert mustSendId();
        try {
            if (clientChannel.write(pendingIdBuffer) == -1) {
                Log.w(TAG, "Cannot write client id #" + id + " (EOF)");
                return false;
            }
            if (!pendingIdBuffer.hasRemaining()) {
                // we don't need this buffer anymore, release it
                Log.d(TAG, "Client id #" + id + " sent to client");
                pendingIdBuffer = null;
            }
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Cannot write client id #" + id, e);
            return false;
        }
    }

    private void pushToNetwork() {
        IPv4Packet packet;
        while ((packet = clientToNetwork.asIPv4Packet()) != null) {
            callbacks.sendToNetwork(this, packet);
            clientToNetwork.next();
        }
    }

    private void close() {
        selectionKey.cancel();
        try {
            clientChannel.close();
        } catch (IOException e) {
            Log.e(TAG, "Cannot close client connection", e);
        }
        callbacks.onClientDisconnected(this);
        closeListener.onClosed(this);
    }

    private synchronized void updateInterests() {
        int interestOps = SelectionKey.OP_READ; // we always want to read
        if (!networkToClient.isEmpty()) {
            interestOps |= SelectionKey.OP_WRITE;
        }
        if (interests != interestOps) {
            // interests must be changed
            interests = interestOps;
            selectionKey.interestOps(interestOps);
            selectionKey.selector().wakeup();
        }
    }

    public synchronized boolean sendToClient(IPv4Packet packet) {
        ByteBuffer raw = packet.getRaw();
        int packetLength = raw.remaining();
        IPv4Header.Protocol protocol = packet.getIpv4Header().getProtocol();
        enqueueTunnelWriteSegment(protocol, packetLength);
        if (protocol != IPv4Header.Protocol.UDP && networkToClient.isEmpty() && !mustSendId()) {
            if (!writePacketDirectly(raw)) {
                return false;
            }
            if (!raw.hasRemaining()) {
                updateInterests();
                return true;
            }
        }

        if (networkToClient.remaining() < packetLength) {
            if (protocol != IPv4Header.Protocol.UDP) {
                if (!flushNetworkToClientBuffer()) {
                    return false;
                }
            }
            if (networkToClient.remaining() < packetLength) {
                discardLastPendingSegment();
                logBufferFull(packetLength);
                if (protocol == IPv4Header.Protocol.UDP) {
                    callbacks.onUdpTunnelBufferFull(id, packetLength, networkToClient.size(), networkToClient.capacity());
                }
                updateInterests();
                return false;
            }
        }
        networkToClient.readFrom(raw);
        reportBufferState();
        if (protocol != IPv4Header.Protocol.UDP) {
            flushNetworkToClientBuffer();
        }
        updateInterests();
        return true;
    }

    private void configureTunnelSocket() throws IOException {
        clientChannel.socket().setTcpNoDelay(true);
        clientChannel.socket().setReceiveBufferSize(TUNNEL_SOCKET_BUFFER_SIZE);
        clientChannel.socket().setSendBufferSize(TUNNEL_SOCKET_BUFFER_SIZE);
    }

    private boolean flushNetworkToClientBuffer() {
        if (mustSendId()) {
            return true;
        }
        try {
            while (!networkToClient.isEmpty()) {
                int written = writeBufferedChunk(TUNNEL_WRITE_BURST_LIMIT_BYTES);
                if (written <= 0) {
                    break;
                }
            }
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Cannot flush packets to client #" + id, e);
            close();
            return false;
        }
    }

    private boolean writePacketDirectly(ByteBuffer raw) {
        int initialRemaining = raw.remaining();
        long startNs = System.nanoTime();
        try {
            while (raw.hasRemaining()) {
                int written = clientChannel.write(raw);
                if (written <= 0) {
                    break;
                }
            }
            recordTunnelSocketWrite(initialRemaining - raw.remaining(), System.nanoTime() - startNs);
            return true;
        } catch (IOException e) {
            recordTunnelSocketWrite(initialRemaining - raw.remaining(), System.nanoTime() - startNs);
            Log.e(TAG, "Cannot write packet directly to client #" + id, e);
            close();
            return false;
        }
    }

    private int writeBufferedChunk(int maxBytes) throws IOException {
        long startNs = System.nanoTime();
        int written = networkToClient.writeTo(clientChannel, maxBytes);
        recordTunnelSocketWrite(written, System.nanoTime() - startNs);
        return written;
    }

    private void enqueueTunnelWriteSegment(IPv4Header.Protocol protocol, int packetLength) {
        if (!udpStatsEnabled) {
            return;
        }
        pendingTunnelWrites.addLast(new TunnelWriteSegment(protocol, packetLength));
    }

    private void discardLastPendingSegment() {
        if (!udpStatsEnabled || pendingTunnelWrites.isEmpty()) {
            return;
        }
        pendingTunnelWrites.removeLast();
    }

    private void recordTunnelSocketWrite(int bytesWritten, long durationNs) {
        reportBufferState();
        if (!udpStatsEnabled || bytesWritten <= 0) {
            return;
        }

        int remaining = bytesWritten;
        int udpBytesWritten = 0;
        int udpPacketsWritten = 0;
        while (remaining > 0 && !pendingTunnelWrites.isEmpty()) {
            TunnelWriteSegment segment = pendingTunnelWrites.peekFirst();
            int consumed = Math.min(remaining, segment.remainingBytes);
            if (segment.protocol == IPv4Header.Protocol.UDP) {
                udpBytesWritten += consumed;
            }
            segment.remainingBytes -= consumed;
            remaining -= consumed;
            if (segment.remainingBytes == 0) {
                if (segment.protocol == IPv4Header.Protocol.UDP) {
                    ++udpPacketsWritten;
                }
                pendingTunnelWrites.removeFirst();
            }
        }
        if (udpBytesWritten > 0 || udpPacketsWritten > 0) {
            callbacks.onUdpTunnelSocketWrite(id, udpBytesWritten, udpPacketsWritten, durationNs, networkToClient.size(),
                    networkToClient.capacity());
        }
    }

    private void reportBufferState() {
        if (udpStatsEnabled) {
            callbacks.onUdpTunnelBufferState(id, networkToClient.size(), networkToClient.capacity());
        }
    }

    private void logBufferFull(int packetLength) {
        long now = System.currentTimeMillis();
        if (now - lastBufferFullLogTime >= BUFFER_FULL_LOG_INTERVAL_MS) {
            if (suppressedBufferFullLogs == 0) {
                Log.w(TAG, "Client buffer full (" + networkToClient.size() + "/" + networkToClient.capacity()
                        + " bytes), dropping packet of " + packetLength + " bytes");
            } else {
                Log.w(TAG, "Client buffer full (" + networkToClient.size() + "/" + networkToClient.capacity()
                        + " bytes), dropping packet of " + packetLength + " bytes; suppressed "
                        + suppressedBufferFullLogs + " similar warnings");
                suppressedBufferFullLogs = 0;
            }
            lastBufferFullLogTime = now;
            return;
        }
        ++suppressedBufferFullLogs;
    }

    private static final class TunnelWriteSegment {
        private final IPv4Header.Protocol protocol;
        private int remainingBytes;

        TunnelWriteSegment(IPv4Header.Protocol protocol, int remainingBytes) {
            this.protocol = protocol;
            this.remainingBytes = remainingBytes;
        }
    }
}
