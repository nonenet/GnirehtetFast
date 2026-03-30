/*
 * Copyright (C) 2026 GnirehtetFast contributors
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

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@SuppressWarnings({"checkstyle:MagicNumber", "checkstyle:AbbreviationAsWordInName"})
public class ClientTest {

    @Test
    public void testUdpSendToClientQueuesUntilSelectorWrites() throws Exception {
        try (ClientHarness harness = new ClientHarness(true)) {
            IPv4Packet packet = createUdpPacket(1200);
            byte[] expected = copyPacket(packet);

            Assert.assertTrue(harness.client.sendToClient(packet));

            ByteBuffer peerBuffer = ByteBuffer.allocate(packet.getRawLength());
            Assert.assertEquals(0, harness.peer.read(peerBuffer));

            harness.pumpSelector();
            byte[] actual = harness.readExactly(packet.getRawLength());

            Assert.assertArrayEquals(expected, actual);
            Assert.assertTrue("expected UDP tunnel socket write accounting", harness.callbacks.udpTunnelSocketWrites > 0);
        }
    }

    @Test
    public void testTcpSendToClientStillWritesImmediately() throws Exception {
        try (ClientHarness harness = new ClientHarness(false)) {
            IPv4Packet packet = createTcpPacket(new byte[]{1, 2, 3, 4, 5, 6});
            byte[] expected = copyPacket(packet);

            Assert.assertTrue(harness.client.sendToClient(packet));

            byte[] actual = harness.readExactly(packet.getRawLength());
            Assert.assertArrayEquals(expected, actual);
        }
    }

    @Test
    public void testWritableEventHonorsBurstLimitForUdp() throws Exception {
        try (ClientHarness harness = new ClientHarness(true)) {
            IPv4Packet packet = createUdpPacket(1024);
            int packetLength = packet.getRawLength();
            int packets = (Client.TUNNEL_WRITE_BURST_LIMIT_BYTES / packetLength) + 96;
            int totalBytes = packets * packetLength;

            for (int i = 0; i < packets; ++i) {
                Assert.assertTrue(harness.client.sendToClient(createUdpPacket(1024)));
            }

            harness.pumpSelector();
            int firstDrain = harness.readAvailableBytes();
            Assert.assertTrue(firstDrain > 0);
            Assert.assertTrue(firstDrain <= Client.TUNNEL_WRITE_BURST_LIMIT_BYTES);
            Assert.assertTrue(firstDrain < totalBytes);

            int drained = firstDrain;
            while (drained < totalBytes) {
                harness.pumpSelector();
                int delta = harness.readAvailableBytes();
                if (delta == 0) {
                    break;
                }
                drained += delta;
            }

            Assert.assertEquals(totalBytes, drained);
        }
    }

    @Test
    public void testUdpBufferFullStillDropsPackets() throws Exception {
        try (ClientHarness harness = new ClientHarness(true)) {
            int attempts = 0;
            while (harness.client.sendToClient(createUdpPacket(60 * 1024))) {
                ++attempts;
            }

            Assert.assertTrue(attempts > 0);
            Assert.assertTrue(harness.callbacks.udpBufferFullEvents > 0);
        }
    }

    private static byte[] copyPacket(IPv4Packet packet) {
        ByteBuffer raw = packet.getRaw();
        byte[] bytes = new byte[raw.remaining()];
        raw.get(bytes);
        return bytes;
    }

    private static IPv4Packet createUdpPacket(int payloadLength) {
        ByteBuffer buffer = ByteBuffer.allocate(28 + payloadLength);
        buffer.put((byte) ((4 << 4) | 5));
        buffer.put((byte) 0);
        buffer.putShort((short) (28 + payloadLength));
        buffer.putInt(0);
        buffer.put((byte) 64);
        buffer.put((byte) 17);
        buffer.putShort((short) 0);
        buffer.putInt(0x08080808);
        buffer.putInt(0x0a000002);
        buffer.putShort((short) 53);
        buffer.putShort((short) 12345);
        buffer.putShort((short) (8 + payloadLength));
        buffer.putShort((short) 0);
        for (int i = 0; i < payloadLength; ++i) {
            buffer.put((byte) (i & 0xff));
        }
        buffer.flip();
        return new IPv4Packet(buffer);
    }

    private static IPv4Packet createTcpPacket(byte[] payload) {
        ByteBuffer buffer = ByteBuffer.allocate(40 + payload.length);
        buffer.put((byte) ((4 << 4) | 5));
        buffer.put((byte) 0);
        buffer.putShort((short) (40 + payload.length));
        buffer.putInt(0);
        buffer.put((byte) 64);
        buffer.put((byte) 6);
        buffer.putShort((short) 0);
        buffer.putInt(0x08080808);
        buffer.putInt(0x0a000002);
        buffer.putShort((short) 443);
        buffer.putShort((short) 12345);
        buffer.putInt(1);
        buffer.putInt(1);
        buffer.putShort((short) ((5 << 12) | TCPHeader.FLAG_ACK));
        buffer.putShort((short) 0xffff);
        buffer.putShort((short) 0);
        buffer.putShort((short) 0);
        buffer.put(payload);
        buffer.flip();
        return new IPv4Packet(buffer);
    }

    private static final class ClientHarness implements AutoCloseable {
        private final Selector selector;
        private final ServerSocketChannel serverSocketChannel;
        private final SocketChannel peer;
        private final SocketChannel accepted;
        private final TestClientCallbacks callbacks;
        private final Client client;

        private ClientHarness(boolean udpStatsEnabled) throws Exception {
            selector = Selector.open();
            serverSocketChannel = ServerSocketChannel.open();
            serverSocketChannel.bind(new InetSocketAddress(Inet4Address.getLoopbackAddress(), 0));

            peer = SocketChannel.open();
            peer.connect(serverSocketChannel.getLocalAddress());
            accepted = serverSocketChannel.accept();
            accepted.configureBlocking(false);
            peer.configureBlocking(false);

            callbacks = new TestClientCallbacks(udpStatsEnabled);
            client = new Client(selector, accepted, callbacks, (closedClient) -> { });
            flushClientId();
        }

        private void flushClientId() throws Exception {
            pumpSelector();
            readExactly(4);
        }

        private void pumpSelector() throws Exception {
            selector.selectNow();
            Set<SelectionKey> selectedKeys = selector.selectedKeys();
            List<SelectionKey> keys = new ArrayList<>(selectedKeys);
            selectedKeys.clear();
            for (SelectionKey key : keys) {
                ((SelectionHandler) key.attachment()).onReady(key);
            }
        }

        private byte[] readExactly(int expectedBytes) throws Exception {
            ByteBuffer buffer = ByteBuffer.allocate(expectedBytes);
            for (int i = 0; i < 200 && buffer.hasRemaining(); ++i) {
                int read = peer.read(buffer);
                if (read == -1) {
                    throw new IOException("peer closed");
                }
                if (read == 0) {
                    Thread.sleep(5);
                }
            }
            if (buffer.hasRemaining()) {
                throw new AssertionError("Expected " + expectedBytes + " bytes but only read " + buffer.position());
            }
            return buffer.array();
        }

        private int readAvailableBytes() throws Exception {
            ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
            int total = 0;
            for (int idleLoops = 0; idleLoops < 5; ) {
                int read = peer.read(buffer);
                if (read == -1) {
                    throw new IOException("peer closed");
                }
                if (read == 0) {
                    ++idleLoops;
                    Thread.sleep(5);
                    continue;
                }
                total += read;
                idleLoops = 0;
                if (!buffer.hasRemaining()) {
                    ByteBuffer larger = ByteBuffer.allocate(buffer.capacity() * 2);
                    buffer.flip();
                    larger.put(buffer);
                    buffer = larger;
                }
            }
            return total;
        }

        @Override
        public void close() throws Exception {
            try {
                client.getSelector().wakeup();
                accepted.close();
                peer.close();
                serverSocketChannel.close();
                selector.close();
            } catch (IOException e) {
                // ignore cleanup failures in tests
            }
        }
    }

    private static final class TestClientCallbacks implements ClientCallbacks {
        private final boolean udpStatsEnabled;
        private int udpBufferFullEvents;
        private int udpTunnelSocketWrites;

        private TestClientCallbacks(boolean udpStatsEnabled) {
            this.udpStatsEnabled = udpStatsEnabled;
        }

        @Override
        public boolean isUdpStatsEnabled() {
            return udpStatsEnabled;
        }

        @Override
        public void onClientConnected(Client client, Selector selector) {
            // no-op
        }

        @Override
        public void onClientDisconnected(Client client) {
            // no-op
        }

        @Override
        public void sendToNetwork(Client client, IPv4Packet packet) {
            // no-op
        }

        @Override
        public void onUdpTunnelBufferFull(int clientId, int packetLength, int bufferSize, int bufferCapacity) {
            ++udpBufferFullEvents;
        }

        @Override
        public void onUdpTunnelSocketWrite(int clientId, int udpBytesWritten, int udpPacketsWritten, long durationNs, int bufferSize,
                int bufferCapacity) {
            ++udpTunnelSocketWrites;
        }

        @Override
        public void onUdpTunnelBufferState(int clientId, int bufferSize, int bufferCapacity) {
            // no-op
        }
    }
}
