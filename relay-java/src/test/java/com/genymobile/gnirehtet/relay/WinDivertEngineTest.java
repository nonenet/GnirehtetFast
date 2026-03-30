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

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@SuppressWarnings("checkstyle:MagicNumber")
public class WinDivertEngineTest {

    @Test
    public void testNatFlowKeyEquality() {
        WinDivertEngine.NatFlowKey first = new WinDivertEngine.NatFlowKey(7, IPv4Header.Protocol.TCP,
                0x0a000002, 1234, 0x08080808, 443);
        WinDivertEngine.NatFlowKey second = new WinDivertEngine.NatFlowKey(7, IPv4Header.Protocol.TCP,
                0x0a000002, 1234, 0x08080808, 443);

        Assert.assertEquals(first, second);
        Assert.assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    public void testNatTableEntryExpiresOnTcpRst() {
        WinDivertEngine.NatFlowKey key = new WinDivertEngine.NatFlowKey(7, IPv4Header.Protocol.TCP,
                0x0a000002, 1234, 0x08080808, 443);
        WinDivertEngine.NatTableEntry entry = new WinDivertEngine.NatTableEntry(key, 20001, 0xc0a80164, 0x08080808);

        entry.onTunnelPacket(createTcpPacket(TCPHeader.FLAG_RST));

        Assert.assertTrue(entry.isExpired(System.currentTimeMillis()));
    }

    @Test
    public void testPendingTcpDownlinkMergesContiguousPackets() {
        IPv4Packet first = createTcpPacket(TCPHeader.FLAG_ACK, 1000, 2000, new byte[]{1, 2, 3});
        IPv4Packet second = createTcpPacket(TCPHeader.FLAG_ACK | TCPHeader.FLAG_PSH, 1003, 2000, new byte[]{4, 5});

        WinDivertEngine.PendingTcpDownlink pending = new WinDivertEngine.PendingTcpDownlink(first);

        Assert.assertTrue(pending.canAppend(second));

        pending.append(second);
        IPv4Packet merged = pending.toPacket();
        TCPHeader tcpHeader = (TCPHeader) merged.getTransportHeader();

        Assert.assertEquals(5, merged.getPayloadLength());
        Assert.assertEquals(1000, tcpHeader.getSequenceNumber());
        Assert.assertEquals(2000, tcpHeader.getAcknowledgementNumber());
        Assert.assertTrue(tcpHeader.isAck());
        Assert.assertTrue(tcpHeader.isPsh());
        assertPayloadEquals(merged, new byte[]{1, 2, 3, 4, 5});
    }

    @Test
    public void testPendingTcpDownlinkRejectsChangedAcknowledgementNumber() {
        IPv4Packet first = createTcpPacket(TCPHeader.FLAG_ACK, 1000, 2000, new byte[]{1, 2, 3});
        IPv4Packet second = createTcpPacket(TCPHeader.FLAG_ACK, 1003, 2001, new byte[]{4, 5});

        WinDivertEngine.PendingTcpDownlink pending = new WinDivertEngine.PendingTcpDownlink(first);

        Assert.assertFalse(pending.canAppend(second));
    }

    @Test
    public void testPendingTcpDownlinkRejectsControlPacket() {
        IPv4Packet finPacket = createTcpPacket(TCPHeader.FLAG_FIN | TCPHeader.FLAG_ACK, 1000, 2000, new byte[]{1});

        Assert.assertFalse(WinDivertEngine.PendingTcpDownlink.isEligible(finPacket));
    }

    @Test
    public void testShouldAvoidBenchmarkSourceForPublicDestination() {
        Assert.assertTrue(WinDivertEngine.shouldAvoidAutoSelectedSource(0xdf050505, 0xc6120001));
    }

    @Test
    public void testShouldNotAvoidBenchmarkSourceForPrivateDestination() {
        Assert.assertFalse(WinDivertEngine.shouldAvoidAutoSelectedSource(0xc0a81e01, 0xc6120001));
    }

    @Test
    public void testShouldKeepPhysicalSourceForPublicDestination() {
        WinDivertEngine.AutoSourceDecision decision = WinDivertEngine.decideAutoSelectedSource(0xdf050505, 0xc0a81e64,
                WinDivertEngine.TunEnvironmentSnapshot.empty());

        Assert.assertEquals(WinDivertEngine.AutoSourceDecision.KEEP_SELECTED_SOURCE, decision);
    }

    @Test
    public void testShouldKeepBenchmarkSourceForTrustedTunInterfaceWithDefaultRoute() {
        WinDivertEngine.TunEnvironmentSnapshot snapshot = createTunEnvironmentSnapshot(0xc6120001, "Mihomo", "Meta Tunnel", true, true);

        WinDivertEngine.AutoSourceDecision decision = WinDivertEngine.decideAutoSelectedSource(0xdf050505, 0xc6120001, snapshot);

        Assert.assertEquals(WinDivertEngine.AutoSourceDecision.KEEP_SELECTED_SOURCE_AS_TUN, decision);
    }

    @Test
    public void testShouldFallbackForTrustedTunInterfaceWithoutDefaultRoute() {
        WinDivertEngine.TunEnvironmentSnapshot snapshot = createTunEnvironmentSnapshot(0xc6120001, "Mihomo", "Meta Tunnel", true, false);

        WinDivertEngine.AutoSourceDecision decision = WinDivertEngine.decideAutoSelectedSource(0xdf050505, 0xc6120001, snapshot);

        Assert.assertEquals(WinDivertEngine.AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE, decision);
    }

    @Test
    public void testShouldFallbackForDefaultRouteInterfaceWithoutTrustedName() {
        WinDivertEngine.TunEnvironmentSnapshot snapshot = createTunEnvironmentSnapshot(0xc6120001, "CorpLink", "Corporate Adapter", true, true);

        WinDivertEngine.AutoSourceDecision decision = WinDivertEngine.decideAutoSelectedSource(0xdf050505, 0xc6120001, snapshot);

        Assert.assertEquals(WinDivertEngine.AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE, decision);
    }

    @Test
    public void testShouldFallbackForDownTrustedTunInterface() {
        WinDivertEngine.TunEnvironmentSnapshot snapshot = createTunEnvironmentSnapshot(0xc6120001, "Mihomo", "Meta Tunnel", false, true);

        WinDivertEngine.AutoSourceDecision decision = WinDivertEngine.decideAutoSelectedSource(0xdf050505, 0xc6120001, snapshot);

        Assert.assertEquals(WinDivertEngine.AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE, decision);
    }

    @Test
    public void testPublicInternetAddressDetection() {
        Assert.assertTrue(WinDivertEngine.isPublicInternetAddress(0xdf050505));
        Assert.assertFalse(WinDivertEngine.isPublicInternetAddress(0x0a000001));
        Assert.assertFalse(WinDivertEngine.isPublicInternetAddress(0xc6120001));
    }

    private static IPv4Packet createTcpPacket(int flags) {
        return createTcpPacket(flags, 1, 1, new byte[0]);
    }

    private static IPv4Packet createTcpPacket(int flags, int sequenceNumber, int acknowledgementNumber, byte[] payload) {
        ByteBuffer buffer = ByteBuffer.allocate(40 + payload.length);

        buffer.put((byte) ((4 << 4) | 5)); // versionAndIHL
        buffer.put((byte) 0); // ToS
        buffer.putShort((short) (40 + payload.length)); // total length 20 + 20 + payload
        buffer.putInt(0); // IdFlagsFragmentOffset
        buffer.put((byte) 64); // TTL
        buffer.put((byte) 6); // protocol (TCP)
        buffer.putShort((short) 0); // checksum
        buffer.putInt(0x0a000002); // source address
        buffer.putInt(0x08080808); // destination address

        buffer.putShort((short) 1234); // source port
        buffer.putShort((short) 443); // destination port
        buffer.putInt(sequenceNumber);
        buffer.putInt(acknowledgementNumber);
        buffer.putShort((short) ((5 << 12) | flags));
        buffer.putShort((short) 0xffff); // window
        buffer.putShort((short) 0); // checksum
        buffer.putShort((short) 0); // urgent pointer
        buffer.put(payload);

        buffer.flip();
        return new IPv4Packet(buffer);
    }

    private static void assertPayloadEquals(IPv4Packet packet, byte[] expected) {
        ByteBuffer payload = packet.getPayload();
        byte[] actual = new byte[payload.remaining()];
        payload.get(actual);
        Assert.assertArrayEquals(expected, actual);
    }

    private static WinDivertEngine.TunEnvironmentSnapshot createTunEnvironmentSnapshot(int ip, String name, String displayName, boolean up,
            boolean hasDefaultRoute) {
        Map<Integer, WinDivertEngine.NetworkInterfaceSnapshot> interfacesByIp = new HashMap<>();
        interfacesByIp.put(ip, new WinDivertEngine.NetworkInterfaceSnapshot(ip, name.toLowerCase(), displayName.toLowerCase(), up));

        Set<Integer> defaultRouteInterfaceIps = hasDefaultRoute ? new HashSet<>(Collections.singleton(ip)) : Collections.<Integer>emptySet();
        return new WinDivertEngine.TunEnvironmentSnapshot(interfacesByIp, defaultRouteInterfaceIps);
    }
}
