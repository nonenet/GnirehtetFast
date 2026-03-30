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

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.SocketException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.channels.Selector;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class WinDivertEngine implements ClientCallbacks {

    private static final String TAG = WinDivertEngine.class.getSimpleName();

    private static final int LOCALHOST_FORWARD = 0x0a000202; // 10.0.2.2
    private static final int LOOPBACK_IP = 0x7f000001; // 127.0.0.1
    private static final int NAT_PORT_MIN = 45000;
    private static final int NAT_PORT_MAX = 48999;
    private static final int RECV_BATCH_SIZE = 32;
    private static final int RECV_BUFFER_SIZE = RECV_BATCH_SIZE * IPv4Packet.MAX_PACKET_LENGTH;
    private static final int TUN_MTU = 0x4000;
    private static final int MAX_COALESCED_TCP_PACKET_LENGTH = TUN_MTU;
    private static final long UDP_IDLE_TIMEOUT = 2 * 60 * 1000L;
    private static final long TCP_IDLE_TIMEOUT = 15 * 60 * 1000L;
    private static final long TCP_HALF_CLOSED_TIMEOUT = 30 * 1000L;
    private static final long TCP_FIN_GRACE_TIMEOUT = 15 * 1000L;
    private static final long INVALID_HANDLE_VALUE = -1L;
    private static final long WINDIVERT_QUEUE_LENGTH_MAX = 16384;
    private static final long WINDIVERT_QUEUE_SIZE_MAX = 33554432;
    private static final int RFC1918_10_MASK = 0xff000000;
    private static final int RFC1918_10_PREFIX = 0x0a000000;
    private static final int RFC1918_172_MASK = 0xfff00000;
    private static final int RFC1918_172_PREFIX = 0xac100000;
    private static final int RFC1918_192_MASK = 0xffff0000;
    private static final int RFC1918_192_PREFIX = 0xc0a80000;
    private static final int LOOPBACK_MASK = 0xff000000;
    private static final int LOOPBACK_PREFIX = 0x7f000000;
    private static final int LINK_LOCAL_MASK = 0xffff0000;
    private static final int LINK_LOCAL_PREFIX = 0xa9fe0000;
    private static final int BENCHMARK_MASK = 0xfffe0000;
    private static final int BENCHMARK_PREFIX = 0xc6120000; // 198.18.0.0/15
    private static final int MULTICAST_MASK = 0xf0000000;
    private static final int MULTICAST_PREFIX = 0xe0000000;
    private static final long TUN_ENVIRONMENT_CACHE_TTL_MS = 5000L;
    private static final long SOURCE_DECISION_LOG_INTERVAL_MS = 5000L;
    private static final String[] TRUSTED_TUN_NAME_KEYWORDS = {"mihomo", "meta tunnel", "clash", "wintun", "tun"};
    private static final String SOURCE_IP_PROPERTY = "gnirehtet.windivert.sourceIp";
    private static final String SOURCE_IP_ENV = "GNIREHTET_WINDIVERT_SOURCE_IP";
    private static final String UDP_STATS_PROPERTY = "gnirehtet.udp.stats";
    private static final String UDP_STATS_ENV = "GNIREHTET_UDP_STATS";
    private final PortAllocator tcpPortAllocator = new PortAllocator("tcp", NAT_PORT_MIN, NAT_PORT_MAX, true);
    private final PortAllocator udpPortAllocator = new PortAllocator("udp", NAT_PORT_MIN, NAT_PORT_MAX, false);
    private final Map<Integer, Client> clients = new ConcurrentHashMap<>();
    private final Map<Integer, UdpStatsTracker> udpStatsByClient = new ConcurrentHashMap<>();
    private final Map<NatFlowKey, NatTableEntry> entries = new ConcurrentHashMap<>();
    private final Map<NatReverseKey, NatTableEntry> reverseEntries = new ConcurrentHashMap<>();
    private final AtomicLong fromTunnel = new AtomicLong();
    private final AtomicLong toNetwork = new AtomicLong();
    private final AtomicLong fromNetwork = new AtomicLong();
    private final AtomicLong toTunnel = new AtomicLong();
    private final AtomicLong natAlloc = new AtomicLong();
    private final AtomicLong natFree = new AtomicLong();
    private final AtomicLong natMiss = new AtomicLong();
    private final AtomicLong queueDrop = new AtomicLong();
    private final AtomicLong unsupportedDrop = new AtomicLong();
    private final AtomicLong winDivertError = new AtomicLong();
    private final WinDivertNative.Api api;
    private final Pointer handle;
    private final Thread captureThread;
    private final int relayPort;
    private final Integer configuredSourceIp;
    private final boolean udpStatsEnabled;
    private volatile long lastQueueDropLogTime;
    private volatile int suppressedQueueDropLogs;
    private volatile long lastNatReleaseLogTime;
    private volatile int suppressedNatReleaseLogs;
    private volatile long lastTrustedTunLogTime;
    private volatile int suppressedTrustedTunLogs;
    private volatile long lastFallbackSourceLogTime;
    private volatile int suppressedFallbackSourceLogs;
    private volatile TunEnvironmentSnapshot cachedTunEnvironment = TunEnvironmentSnapshot.empty();
    private volatile long cachedTunEnvironmentTimestamp;

    private volatile boolean running = true;

    public WinDivertEngine(int relayPort) throws IOException {
        this.relayPort = relayPort;
        configuredSourceIp = resolveConfiguredSourceIp();
        udpStatsEnabled = isUdpStatsEnabledFromEnvironment();
        ensureWindows();
        api = WinDivertNative.load();
        String filter = buildFilter(relayPort);
        handle = api.WinDivertOpen(filter, WinDivertNative.WINDIVERT_LAYER_NETWORK, (short) 0, 0);
        long handleValue = Pointer.nativeValue(handle);
        if (handle == null || handleValue == 0 || handleValue == INVALID_HANDLE_VALUE) {
            throw new IOException("WinDivertOpen() failed with error " + Native.getLastError());
        }
        setParam(WinDivertNative.WINDIVERT_PARAM_QUEUE_LENGTH, WINDIVERT_QUEUE_LENGTH_MAX, "queue length");
        setParam(WinDivertNative.WINDIVERT_PARAM_QUEUE_SIZE, WINDIVERT_QUEUE_SIZE_MAX, "queue size");
        Log.i(TAG, "Opened WinDivert handle with filter: " + filter);
        if (configuredSourceIp != null) {
            Log.i(TAG, "Using configured outbound source address " + Net.toInetAddress(configuredSourceIp).getHostAddress());
        }
        if (udpStatsEnabled) {
            Log.i(TAG, "UDP diagnostic summaries are enabled");
        }
        captureThread = new Thread(this::captureLoop, "gnirehtet-windivert");
        captureThread.setDaemon(true);
        captureThread.start();
    }

    public void onClientConnected(Client client, Selector selector) throws IOException {
        clients.put(client.getId(), client);
        if (udpStatsEnabled) {
            udpStatsByClient.put(client.getId(), new UdpStatsTracker(client.getId()));
        }
        Log.i(TAG, "Registered client #" + client.getId() + " for windivert forwarding");
    }

    public void onClientDisconnected(Client client) {
        clients.remove(client.getId());
        UdpStatsTracker udpStatsTracker = udpStatsByClient.remove(client.getId());
        if (udpStatsTracker != null) {
            udpStatsTracker.logTotals("client_disconnected");
        }
        releaseClientEntries(client.getId());
        Log.i(TAG, "Unregistered client #" + client.getId() + " from windivert forwarding");
    }

    public void sendToNetwork(Client client, IPv4Packet packet) {
        fromTunnel.incrementAndGet();
        if (!packet.isValid()) {
            unsupportedDrop.incrementAndGet();
            Log.w(TAG, "Dropping invalid packet from client #" + client.getId());
            return;
        }

        IPv4Header.Protocol protocol = packet.getIpv4Header().getProtocol();
        if (protocol != IPv4Header.Protocol.TCP && protocol != IPv4Header.Protocol.UDP) {
            unsupportedDrop.incrementAndGet();
            Log.w(TAG, "Dropping unsupported protocol " + protocol + " from client #" + client.getId());
            return;
        }

        UdpStatsTracker udpStatsTracker = getUdpStatsTracker(client.getId());
        if (udpStatsTracker != null && protocol == IPv4Header.Protocol.UDP) {
            udpStatsTracker.recordTunnelToNetworkReceived(packet.getRawLength());
        }
        long sendStartNs = 0;
        try {
            NatTableEntry entry = getOrCreateEntry(client, packet);
            IPv4Packet rewritten = new IPv4Packet(Binary.copy(packet.getRaw()));
            rewriteOutbound(rewritten, entry);
            sendStartNs = System.nanoTime();
            sendPacket(rewritten);
            if (udpStatsTracker != null && protocol == IPv4Header.Protocol.UDP) {
                udpStatsTracker.recordWinDivertSendSuccess(rewritten.getRawLength(), System.nanoTime() - sendStartNs);
            }
            entry.onTunnelPacket(rewritten);
            toNetwork.incrementAndGet();
        } catch (IOException e) {
            winDivertError.incrementAndGet();
            if (udpStatsTracker != null && protocol == IPv4Header.Protocol.UDP) {
                long durationNs = sendStartNs == 0 ? 0 : System.nanoTime() - sendStartNs;
                udpStatsTracker.recordWinDivertSendFailure(packet.getRawLength(), durationNs);
            }
            Log.e(TAG, "Cannot send packet through WinDivert; dropping", e);
        }
    }

    public void cleanUp() {
        long now = System.currentTimeMillis();
        Iterator<NatTableEntry> iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            NatTableEntry entry = iterator.next();
            if (entry.isExpired(now)) {
                removeEntry(entry);
            }
        }
    }

    private void captureLoop() {
        byte[] packetBuffer = new byte[RECV_BUFFER_SIZE];
        WinDivertNative.Address[] addressBatch = (WinDivertNative.Address[]) new WinDivertNative.Address().toArray(RECV_BATCH_SIZE);
        IntByReference readLen = new IntByReference();
        IntByReference addressLen = new IntByReference(addressBatch.length * addressBatch[0].size());
        while (running) {
            addressLen.setValue(addressBatch.length * addressBatch[0].size());
            boolean ok = api.WinDivertRecvEx(handle, packetBuffer, packetBuffer.length, readLen, 0, addressBatch, addressLen, null);
            if (!ok) {
                if (!running) {
                    return;
                }
                winDivertError.incrementAndGet();
                Log.e(TAG, "WinDivertRecvEx() failed: " + Native.getLastError());
                sleepQuietly();
                continue;
            }

            int bytesReceived = readLen.getValue();
            if (bytesReceived <= 0) {
                continue;
            }
            int addressesReceived = addressLen.getValue() / addressBatch[0].size();
            processBatch(packetBuffer, bytesReceived, addressBatch, addressesReceived);
        }
    }

    private void processBatch(byte[] packetBuffer, int bytesReceived, WinDivertNative.Address[] addressBatch, int addressesReceived) {
        Map<NatTableEntry, PendingTcpDownlink> pendingTcpDownlinks = new LinkedHashMap<>();
        int offset = 0;
        int processed = 0;
        while (offset < bytesReceived && processed < addressesReceived) {
            int packetLength = readPacketLength(packetBuffer, offset, bytesReceived - offset);
            if (packetLength <= 0 || packetLength > bytesReceived - offset) {
                unsupportedDrop.incrementAndGet();
                Log.w(TAG, "Invalid packet batch element length " + packetLength + " at offset " + offset + "/" + bytesReceived);
                return;
            }

            ByteBuffer raw = ByteBuffer.wrap(packetBuffer, offset, packetLength).slice();
            IPv4Packet packet = new IPv4Packet(raw);
            if (!packet.isValid()) {
                unsupportedDrop.incrementAndGet();
                offset += packetLength;
                ++processed;
                continue;
            }

            WinDivertNative.Address address = addressBatch[processed];
            address.read();
            fromNetwork.incrementAndGet();
            handleInbound(packet, address, pendingTcpDownlinks);

            offset += packetLength;
            ++processed;
        }
        flushPendingTcpDownlinks(pendingTcpDownlinks);
    }

    private void handleInbound(IPv4Packet packet, WinDivertNative.Address address, Map<NatTableEntry, PendingTcpDownlink> pendingTcpDownlinks) {
        TransportHeader transportHeader = packet.getTransportHeader();
        NatReverseKey reverseKey = new NatReverseKey(packet.getIpv4Header().getProtocol(), transportHeader.getDestinationPort());
        NatTableEntry entry = reverseEntries.get(reverseKey);
        if (entry == null) {
            natMiss.incrementAndGet();
            Log.w(TAG, "No NAT entry for inbound "
                    + packet.getIpv4Header().getProtocol() + " packet on port " + transportHeader.getDestinationPort());
            return;
        }

        Client client = clients.get(entry.clientId);
        if (client == null) {
            natMiss.incrementAndGet();
            pendingTcpDownlinks.remove(entry);
            removeEntry(entry);
            return;
        }

        rewriteInbound(packet, entry, address.isLoopback());
        entry.logInboundHit(packet, address.isLoopback());
        entry.onNetworkPacket(packet);
        UdpStatsTracker udpStatsTracker = getUdpStatsTracker(entry.clientId);
        if (udpStatsTracker != null && packet.getIpv4Header().getProtocol() == IPv4Header.Protocol.UDP) {
            udpStatsTracker.recordNetworkToTunnelMapped(packet.getRawLength());
        }
        if (packet.getIpv4Header().getProtocol() == IPv4Header.Protocol.TCP) {
            if (!flushIncompatiblePendingPacket(entry, pendingTcpDownlinks, packet)) {
                return;
            }
            if (PendingTcpDownlink.isEligible(packet)) {
                PendingTcpDownlink pending = pendingTcpDownlinks.get(entry);
                if (pending == null) {
                    pendingTcpDownlinks.put(entry, new PendingTcpDownlink(packet));
                    return;
                }
                pending.append(packet);
                if (pending.shouldFlush()) {
                    flushPendingTcpDownlink(entry, pendingTcpDownlinks);
                }
                return;
            }
        }
        if (!sendInboundToClient(client, packet)) {
            return;
        }
    }

    private boolean flushIncompatiblePendingPacket(NatTableEntry entry, Map<NatTableEntry, PendingTcpDownlink> pendingTcpDownlinks,
            IPv4Packet nextPacket) {
        PendingTcpDownlink pending = pendingTcpDownlinks.get(entry);
        if (pending == null || pending.canAppend(nextPacket)) {
            return true;
        }
        return flushPendingTcpDownlink(entry, pendingTcpDownlinks);
    }

    private void flushPendingTcpDownlinks(Map<NatTableEntry, PendingTcpDownlink> pendingTcpDownlinks) {
        while (!pendingTcpDownlinks.isEmpty()) {
            NatTableEntry entry = pendingTcpDownlinks.entrySet().iterator().next().getKey();
            flushPendingTcpDownlink(entry, pendingTcpDownlinks);
        }
    }

    private boolean flushPendingTcpDownlink(NatTableEntry entry, Map<NatTableEntry, PendingTcpDownlink> pendingTcpDownlinks) {
        PendingTcpDownlink pending = pendingTcpDownlinks.remove(entry);
        if (pending == null) {
            return true;
        }

        Client client = clients.get(entry.clientId);
        if (client == null) {
            natMiss.incrementAndGet();
            removeEntry(entry);
            return false;
        }

        return sendInboundToClient(client, pending.toPacket());
    }

    private boolean sendInboundToClient(Client client, IPv4Packet packet) {
        if (!client.sendToClient(packet)) {
            queueDrop.incrementAndGet();
            UdpStatsTracker udpStatsTracker = getUdpStatsTracker(client.getId());
            if (udpStatsTracker != null && packet.getIpv4Header().getProtocol() == IPv4Header.Protocol.UDP) {
                udpStatsTracker.recordClientSendFailure(packet.getRawLength());
            }
            logQueueDrop(client, packet);
            return false;
        }
        toTunnel.incrementAndGet();
        return true;
    }

    private NatTableEntry getOrCreateEntry(Client client, IPv4Packet packet) throws IOException {
        IPv4Header ipv4Header = packet.getIpv4Header();
        TransportHeader transportHeader = packet.getTransportHeader();
        NatFlowKey key = new NatFlowKey(client.getId(), ipv4Header.getProtocol(), ipv4Header.getSource(), transportHeader.getSourcePort(),
                ipv4Header.getDestination(), transportHeader.getDestinationPort());
        NatTableEntry existing = entries.get(key);
        if (existing != null) {
            return existing;
        }

        int rewrittenDestinationIp = rewriteDestination(ipv4Header.getDestination());
        int rewrittenSourceIp = resolveSourceAddress(rewrittenDestinationIp);
        int natPort = allocatePort(ipv4Header.getProtocol());
        NatTableEntry entry = new NatTableEntry(key, natPort, rewrittenSourceIp, rewrittenDestinationIp);
        NatTableEntry previous = entries.putIfAbsent(key, entry);
        if (previous != null) {
            releasePort(ipv4Header.getProtocol(), natPort);
            return previous;
        }
        reverseEntries.put(new NatReverseKey(ipv4Header.getProtocol(), natPort), entry);
        natAlloc.incrementAndGet();
        Log.d(TAG, "Created NAT entry for client #" + client.getId() + ": " + entry.describe());
        return entry;
    }

    private void rewriteOutbound(IPv4Packet packet, NatTableEntry entry) {
        IPv4Header ipv4Header = packet.getIpv4Header();
        TransportHeader transportHeader = packet.getTransportHeader();
        ipv4Header.setSource(entry.rewrittenSourceIp);
        ipv4Header.setDestination(entry.rewrittenDestinationIp);
        transportHeader.setSourcePort(entry.natPort);
        packet.computeChecksums();
    }

    private void rewriteInbound(IPv4Packet packet, NatTableEntry entry, boolean loopback) {
        IPv4Header ipv4Header = packet.getIpv4Header();
        TransportHeader transportHeader = packet.getTransportHeader();
        ipv4Header.setDestination(entry.key.deviceSourceIp);
        transportHeader.setDestinationPort(entry.key.deviceSourcePort);
        if (entry.rewrittenDestinationIp == LOOPBACK_IP || loopback) {
            ipv4Header.setSource(entry.key.deviceDestinationIp);
        }
        packet.computeChecksums();
    }

    private void sendPacket(IPv4Packet packet) throws IOException {
        ByteBuffer raw = packet.getRaw();
        byte[] bytes = new byte[raw.remaining()];
        raw.get(bytes);

        WinDivertNative.Address address = new WinDivertNative.Address();
        address.setOutbound(true);
        address.write();

        IntByReference written = new IntByReference();
        boolean ok = api.WinDivertSend(handle, bytes, bytes.length, written, address);
        if (!ok) {
            throw new IOException("WinDivertSend() failed: " + Native.getLastError());
        }
    }

    private void releaseClientEntries(int clientId) {
        Iterator<NatTableEntry> iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            NatTableEntry entry = iterator.next();
            if (entry.clientId == clientId) {
                removeEntry(entry);
            }
        }
    }

    private void removeEntry(NatTableEntry entry) {
        entries.remove(entry.key, entry);
        reverseEntries.remove(new NatReverseKey(entry.key.protocol, entry.natPort), entry);
        releasePort(entry.key.protocol, entry.natPort);
        natFree.incrementAndGet();
        logNatRelease(entry);
    }

    private int allocatePort(IPv4Header.Protocol protocol) throws IOException {
        if (protocol == IPv4Header.Protocol.TCP) {
            return tcpPortAllocator.allocate();
        }
        return udpPortAllocator.allocate();
    }

    private void releasePort(IPv4Header.Protocol protocol, int port) {
        if (protocol == IPv4Header.Protocol.TCP) {
            tcpPortAllocator.release(port);
        } else if (protocol == IPv4Header.Protocol.UDP) {
            udpPortAllocator.release(port);
        }
    }

    private static int rewriteDestination(int destinationIp) {
        return destinationIp == LOCALHOST_FORWARD ? LOOPBACK_IP : destinationIp;
    }

    private int resolveSourceAddress(int destinationIp) throws IOException {
        if (configuredSourceIp != null) {
            return configuredSourceIp;
        }
        if (destinationIp == LOOPBACK_IP) {
            return LOOPBACK_IP;
        }

        int selectedSourceIp = detectSourceAddress(destinationIp);
        TunEnvironmentSnapshot tunEnvironmentSnapshot = getTunEnvironmentSnapshot();
        AutoSourceDecision autoSourceDecision = decideAutoSelectedSource(destinationIp, selectedSourceIp, tunEnvironmentSnapshot);
        if (autoSourceDecision == AutoSourceDecision.KEEP_SELECTED_SOURCE_AS_TUN) {
            logTrustedTunSource(selectedSourceIp, tunEnvironmentSnapshot.getInterfaceByIp(selectedSourceIp));
            return selectedSourceIp;
        }
        if (autoSourceDecision == AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE) {
            Integer fallbackSourceIp = findPreferredPhysicalSourceAddress();
            if (fallbackSourceIp != null && fallbackSourceIp != selectedSourceIp) {
                logFallbackSource(selectedSourceIp, destinationIp, fallbackSourceIp, tunEnvironmentSnapshot.getInterfaceByIp(selectedSourceIp));
                return fallbackSourceIp;
            }
        }
        return selectedSourceIp;
    }

    private static int detectSourceAddress(int destinationIp) throws IOException {
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.connect(Net.toInetAddress(destinationIp), 9);
            InetAddress localAddress = socket.getLocalAddress();
            return Net.toInt(localAddress);
        } finally {
            socket.close();
        }
    }

    static AutoSourceDecision decideAutoSelectedSource(int destinationIp, int selectedSourceIp, TunEnvironmentSnapshot tunEnvironmentSnapshot) {
        if (!isPublicInternetAddress(destinationIp) || !isBenchmarkTestingAddress(selectedSourceIp)) {
            return AutoSourceDecision.KEEP_SELECTED_SOURCE;
        }

        NetworkInterfaceSnapshot networkInterfaceSnapshot = tunEnvironmentSnapshot.getInterfaceByIp(selectedSourceIp);
        if (networkInterfaceSnapshot != null
                && networkInterfaceSnapshot.isUp()
                && networkInterfaceSnapshot.matchesTrustedTunName()
                && tunEnvironmentSnapshot.hasDefaultRouteFor(selectedSourceIp)) {
            return AutoSourceDecision.KEEP_SELECTED_SOURCE_AS_TUN;
        }

        return AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE;
    }

    static boolean shouldAvoidAutoSelectedSource(int destinationIp, int selectedSourceIp) {
        return decideAutoSelectedSource(destinationIp, selectedSourceIp, TunEnvironmentSnapshot.empty())
                == AutoSourceDecision.USE_PREFERRED_PHYSICAL_SOURCE;
    }

    static boolean isBenchmarkTestingAddress(int ip) {
        return (ip & BENCHMARK_MASK) == BENCHMARK_PREFIX;
    }

    static boolean isPublicInternetAddress(int ip) {
        if (ip == 0 || isLoopbackAddress(ip) || isLinkLocalAddress(ip) || isPrivateAddress(ip) || isBenchmarkTestingAddress(ip)) {
            return false;
        }
        return (ip & MULTICAST_MASK) != MULTICAST_PREFIX;
    }

    private static boolean isPrivateAddress(int ip) {
        return (ip & RFC1918_10_MASK) == RFC1918_10_PREFIX
                || (ip & RFC1918_172_MASK) == RFC1918_172_PREFIX
                || (ip & RFC1918_192_MASK) == RFC1918_192_PREFIX;
    }

    private static boolean isLoopbackAddress(int ip) {
        return (ip & LOOPBACK_MASK) == LOOPBACK_PREFIX;
    }

    private static boolean isLinkLocalAddress(int ip) {
        return (ip & LINK_LOCAL_MASK) == LINK_LOCAL_PREFIX;
    }

    private static Integer findPreferredPhysicalSourceAddress() {
        Integer fallback = null;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback() || networkInterface.isVirtual()
                        || networkInterface.isPointToPoint()) {
                    continue;
                }

                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!(address instanceof Inet4Address)) {
                        continue;
                    }

                    int ip = Net.toInt(address);
                    if (ip == 0 || isLoopbackAddress(ip) || isLinkLocalAddress(ip) || isBenchmarkTestingAddress(ip)) {
                        continue;
                    }

                    if (address.isSiteLocalAddress()) {
                        return ip;
                    }
                    if (fallback == null) {
                        fallback = ip;
                    }
                }
            }
        } catch (SocketException e) {
            Log.w(TAG, "Cannot enumerate network interfaces to resolve a fallback source address", e);
        }
        return fallback;
    }

    private TunEnvironmentSnapshot getTunEnvironmentSnapshot() {
        long now = System.currentTimeMillis();
        TunEnvironmentSnapshot snapshot = cachedTunEnvironment;
        if (snapshot != null && now - cachedTunEnvironmentTimestamp < TUN_ENVIRONMENT_CACHE_TTL_MS) {
            return snapshot;
        }

        synchronized (this) {
            snapshot = cachedTunEnvironment;
            if (snapshot != null && now - cachedTunEnvironmentTimestamp < TUN_ENVIRONMENT_CACHE_TTL_MS) {
                return snapshot;
            }

            try {
                snapshot = loadTunEnvironmentSnapshot();
            } catch (IOException e) {
                Log.w(TAG, "Cannot inspect Windows routing table for automatic TUN source detection", e);
                snapshot = TunEnvironmentSnapshot.empty();
            }
            cachedTunEnvironment = snapshot;
            cachedTunEnvironmentTimestamp = now;
            return snapshot;
        }
    }

    private static TunEnvironmentSnapshot loadTunEnvironmentSnapshot() throws IOException {
        Map<Integer, NetworkInterfaceSnapshot> interfacesByIp = loadNetworkInterfacesByIp();
        Set<Integer> defaultRouteInterfaceIps = loadDefaultRouteInterfaceIps();
        return new TunEnvironmentSnapshot(interfacesByIp, defaultRouteInterfaceIps);
    }

    private static Map<Integer, NetworkInterfaceSnapshot> loadNetworkInterfacesByIp() {
        Map<Integer, NetworkInterfaceSnapshot> interfacesByIp = new HashMap<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                String name = networkInterface.getName();
                String displayName = networkInterface.getDisplayName();
                boolean up = networkInterface.isUp();
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!(address instanceof Inet4Address)) {
                        continue;
                    }
                    int ip = Net.toInt(address);
                    interfacesByIp.put(ip, new NetworkInterfaceSnapshot(ip, name, displayName, up));
                }
            }
        } catch (SocketException e) {
            Log.w(TAG, "Cannot enumerate network interfaces for automatic TUN source detection", e);
        }
        return interfacesByIp;
    }

    private static Set<Integer> loadDefaultRouteInterfaceIps() throws IOException {
        Set<Integer> defaultRouteInterfaceIps = new HashSet<>();
        Process process = new ProcessBuilder("route", "print", "-4").redirectErrorStream(true).start();
        String output = readProcessOutput(process.getInputStream());
        try {
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IOException("route print -4 failed with exit code " + exitCode);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for route print -4", e);
        }

        String[] lines = output.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length < 4) {
                continue;
            }
            if (!"0.0.0.0".equals(parts[0]) || !"0.0.0.0".equals(parts[1])) {
                continue;
            }
            try {
                defaultRouteInterfaceIps.add(Net.toInt(Net.toInetAddress(parts[3])));
            } catch (IllegalArgumentException e) {
                // Ignore unexpected localized/system lines that are not real route entries.
            }
        }
        return defaultRouteInterfaceIps;
    }

    private static String readProcessOutput(InputStream inputStream) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            outputStream.write(buffer, 0, read);
        }
        return new String(outputStream.toByteArray(), Charset.defaultCharset());
    }

    private static String safeLowerCase(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(java.util.Locale.US);
    }

    private void logTrustedTunSource(int sourceIp, NetworkInterfaceSnapshot networkInterfaceSnapshot) {
        long now = System.currentTimeMillis();
        if (now - lastTrustedTunLogTime >= SOURCE_DECISION_LOG_INTERVAL_MS) {
            String message = "Keeping auto-selected outbound source " + Net.toInetAddress(sourceIp).getHostAddress()
                    + " for public traffic via default-route TUN interface "
                    + describeInterface(networkInterfaceSnapshot);
            if (suppressedTrustedTunLogs == 0) {
                Log.i(TAG, message);
            } else {
                Log.i(TAG, message + "; suppressed " + suppressedTrustedTunLogs + " similar messages");
                suppressedTrustedTunLogs = 0;
            }
            lastTrustedTunLogTime = now;
            return;
        }
        ++suppressedTrustedTunLogs;
    }

    private void logFallbackSource(int selectedSourceIp, int destinationIp, int fallbackSourceIp, NetworkInterfaceSnapshot networkInterfaceSnapshot) {
        long now = System.currentTimeMillis();
        if (now - lastFallbackSourceLogTime >= SOURCE_DECISION_LOG_INTERVAL_MS) {
            String message = "Auto-selected outbound source " + Net.toInetAddress(selectedSourceIp).getHostAddress()
                    + " for public destination " + Net.toInetAddress(destinationIp).getHostAddress()
                    + " is not a trusted default-route TUN interface"
                    + interfaceSuffix(networkInterfaceSnapshot)
                    + "; using " + Net.toInetAddress(fallbackSourceIp).getHostAddress() + " instead";
            if (suppressedFallbackSourceLogs == 0) {
                Log.w(TAG, message);
            } else {
                Log.w(TAG, message + "; suppressed " + suppressedFallbackSourceLogs + " similar warnings");
                suppressedFallbackSourceLogs = 0;
            }
            lastFallbackSourceLogTime = now;
            return;
        }
        ++suppressedFallbackSourceLogs;
    }

    private static String describeInterface(NetworkInterfaceSnapshot networkInterfaceSnapshot) {
        if (networkInterfaceSnapshot == null) {
            return "<unknown>";
        }

        StringBuilder builder = new StringBuilder();
        builder.append('\'').append(networkInterfaceSnapshot.name).append('\'');
        if (!networkInterfaceSnapshot.displayName.isEmpty() && !networkInterfaceSnapshot.displayName.equals(networkInterfaceSnapshot.name)) {
            builder.append(" (").append(networkInterfaceSnapshot.displayName).append(')');
        }
        builder.append(" [").append(Net.toInetAddress(networkInterfaceSnapshot.ip).getHostAddress()).append(']');
        return builder.toString();
    }

    private static String interfaceSuffix(NetworkInterfaceSnapshot networkInterfaceSnapshot) {
        if (networkInterfaceSnapshot == null) {
            return "";
        }
        return " on interface " + describeInterface(networkInterfaceSnapshot);
    }

    @Override
    public boolean isUdpStatsEnabled() {
        return udpStatsEnabled;
    }

    @Override
    public void onUdpTunnelSocketWrite(int clientId, int writtenBytes, int writtenPackets, long durationNs, int bufferBytes,
            int capacityBytes) {
        UdpStatsTracker udpStatsTracker = getUdpStatsTracker(clientId);
        if (udpStatsTracker != null) {
            udpStatsTracker.recordTunnelSocketWrite(writtenBytes, writtenPackets, durationNs, bufferBytes, capacityBytes);
        }
    }

    @Override
    public void onUdpTunnelBufferState(int clientId, int bufferBytes, int capacityBytes) {
        UdpStatsTracker udpStatsTracker = getUdpStatsTracker(clientId);
        if (udpStatsTracker != null) {
            udpStatsTracker.updateBufferState(bufferBytes, capacityBytes);
        }
    }

    @Override
    public void onUdpTunnelBufferFull(int clientId, int packetBytes, int bufferBytes, int capacityBytes) {
        UdpStatsTracker udpStatsTracker = getUdpStatsTracker(clientId);
        if (udpStatsTracker != null) {
            udpStatsTracker.recordBufferFullDrop(packetBytes, bufferBytes, capacityBytes);
        }
    }

    private UdpStatsTracker getUdpStatsTracker(int clientId) {
        if (!udpStatsEnabled) {
            return null;
        }
        return udpStatsByClient.get(clientId);
    }

    private static boolean isUdpStatsEnabledFromEnvironment() {
        String raw = System.getProperty(UDP_STATS_PROPERTY);
        if (raw == null || raw.trim().isEmpty()) {
            raw = System.getenv(UDP_STATS_ENV);
        }
        return raw != null && Boolean.parseBoolean(raw.trim());
    }

    private static Integer resolveConfiguredSourceIp() throws IOException {
        String raw = System.getProperty(SOURCE_IP_PROPERTY);
        if (raw == null || raw.trim().isEmpty()) {
            raw = System.getenv(SOURCE_IP_ENV);
        }
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }

        InetAddress address = Net.toInetAddress(raw.trim());
        if (!(address instanceof Inet4Address)) {
            throw new IOException("Configured outbound source address must be IPv4: " + raw.trim());
        }
        return Net.toInt(address);
    }

    private static void ensureWindows() throws IOException {
        String osName = System.getProperty("os.name", "");
        if (!osName.toLowerCase().contains("windows")) {
            throw new IOException("The windivert engine is only supported on Windows");
        }
    }

    private static String buildFilter(int relayPort) {
        return "(inbound or loopback) and !impostor and ip and "
                + "((tcp and tcp.DstPort >= " + NAT_PORT_MIN + " and tcp.DstPort <= " + NAT_PORT_MAX
                + " and tcp.DstPort != " + relayPort + ") "
                + "or (udp and udp.DstPort >= " + NAT_PORT_MIN + " and udp.DstPort <= " + NAT_PORT_MAX
                + " and udp.DstPort != " + relayPort + "))";
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void setParam(int param, long value, String description) throws IOException {
        boolean ok = api.WinDivertSetParam(handle, param, value);
        if (!ok) {
            throw new IOException("WinDivertSetParam(" + description + ") failed with error " + Native.getLastError());
        }
    }

    private static int readPacketLength(byte[] packetBuffer, int offset, int remaining) {
        if (remaining < 4) {
            return -1;
        }
        try {
            ByteBuffer header = ByteBuffer.wrap(packetBuffer, offset, remaining).slice();
            if (IPv4Header.readVersion(header) != 4) {
                return -1;
            }
            return IPv4Header.readLength(header);
        } catch (BufferUnderflowException e) {
            return -1;
        }
    }

    private void logQueueDrop(Client client, IPv4Packet packet) {
        long now = System.currentTimeMillis();
        if (now - lastQueueDropLogTime >= 1000) {
            if (suppressedQueueDropLogs == 0) {
                Log.w(TAG, "Client #" + client.getId() + " queue full; dropping inbound "
                        + packet.getIpv4Header().getProtocol() + " packet of " + packet.getRawLength() + " bytes");
            } else {
                Log.w(TAG, "Client #" + client.getId() + " queue full; dropping inbound "
                        + packet.getIpv4Header().getProtocol() + " packet of " + packet.getRawLength()
                        + " bytes; suppressed " + suppressedQueueDropLogs + " similar warnings");
                suppressedQueueDropLogs = 0;
            }
            lastQueueDropLogTime = now;
            return;
        }
        ++suppressedQueueDropLogs;
    }

    private void logNatRelease(NatTableEntry entry) {
        long now = System.currentTimeMillis();
        if (now - lastNatReleaseLogTime >= 1000) {
            if (suppressedNatReleaseLogs == 0) {
                Log.d(TAG, "Released NAT entry for client #" + entry.clientId + ": " + entry.describe());
            } else {
                Log.d(TAG, "Released NAT entry for client #" + entry.clientId + ": " + entry.describe()
                        + "; suppressed " + suppressedNatReleaseLogs + " similar release logs");
                suppressedNatReleaseLogs = 0;
            }
            lastNatReleaseLogTime = now;
            return;
        }
        ++suppressedNatReleaseLogs;
    }

    static final class NatFlowKey {
        private final int clientId;
        private final IPv4Header.Protocol protocol;
        private final int deviceSourceIp;
        private final int deviceSourcePort;
        private final int deviceDestinationIp;
        private final int deviceDestinationPort;

        NatFlowKey(int clientId, IPv4Header.Protocol protocol, int deviceSourceIp, int deviceSourcePort, int deviceDestinationIp,
                int deviceDestinationPort) {
            this.clientId = clientId;
            this.protocol = protocol;
            this.deviceSourceIp = deviceSourceIp;
            this.deviceSourcePort = deviceSourcePort;
            this.deviceDestinationIp = deviceDestinationIp;
            this.deviceDestinationPort = deviceDestinationPort;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof NatFlowKey)) {
                return false;
            }
            NatFlowKey other = (NatFlowKey) o;
            return clientId == other.clientId && protocol == other.protocol && deviceSourceIp == other.deviceSourceIp
                    && deviceSourcePort == other.deviceSourcePort && deviceDestinationIp == other.deviceDestinationIp
                    && deviceDestinationPort == other.deviceDestinationPort;
        }

        @Override
        public int hashCode() {
            int result = clientId;
            result = 31 * result + protocol.hashCode();
            result = 31 * result + deviceSourceIp;
            result = 31 * result + deviceSourcePort;
            result = 31 * result + deviceDestinationIp;
            result = 31 * result + deviceDestinationPort;
            return result;
        }
    }

    enum AutoSourceDecision {
        KEEP_SELECTED_SOURCE,
        KEEP_SELECTED_SOURCE_AS_TUN,
        USE_PREFERRED_PHYSICAL_SOURCE
    }

    static final class NetworkInterfaceSnapshot {
        private final int ip;
        private final String name;
        private final String displayName;
        private final boolean up;
        private final String normalizedName;
        private final String normalizedDisplayName;

        NetworkInterfaceSnapshot(int ip, String name, String displayName, boolean up) {
            this.ip = ip;
            this.name = name == null ? "" : name;
            this.displayName = displayName == null ? "" : displayName;
            this.up = up;
            normalizedName = safeLowerCase(this.name);
            normalizedDisplayName = safeLowerCase(this.displayName);
        }

        boolean isUp() {
            return up;
        }

        boolean matchesTrustedTunName() {
            for (String keyword : TRUSTED_TUN_NAME_KEYWORDS) {
                if (normalizedName.contains(keyword) || normalizedDisplayName.contains(keyword)) {
                    return true;
                }
            }
            return false;
        }
    }

    static final class TunEnvironmentSnapshot {
        private static final TunEnvironmentSnapshot EMPTY = new TunEnvironmentSnapshot(Collections.<Integer, NetworkInterfaceSnapshot>emptyMap(),
                Collections.<Integer>emptySet());

        private final Map<Integer, NetworkInterfaceSnapshot> interfacesByIp;
        private final Set<Integer> defaultRouteInterfaceIps;

        TunEnvironmentSnapshot(Map<Integer, NetworkInterfaceSnapshot> interfacesByIp, Set<Integer> defaultRouteInterfaceIps) {
            this.interfacesByIp = new HashMap<>(interfacesByIp);
            this.defaultRouteInterfaceIps = new HashSet<>(defaultRouteInterfaceIps);
        }

        static TunEnvironmentSnapshot empty() {
            return EMPTY;
        }

        NetworkInterfaceSnapshot getInterfaceByIp(int ip) {
            return interfacesByIp.get(ip);
        }

        boolean hasDefaultRouteFor(int ip) {
            return defaultRouteInterfaceIps.contains(ip);
        }
    }

    static final class NatReverseKey {
        private final IPv4Header.Protocol protocol;
        private final int natPort;

        NatReverseKey(IPv4Header.Protocol protocol, int natPort) {
            this.protocol = protocol;
            this.natPort = natPort;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof NatReverseKey)) {
                return false;
            }
            NatReverseKey other = (NatReverseKey) o;
            return protocol == other.protocol && natPort == other.natPort;
        }

        @Override
        public int hashCode() {
            return 31 * protocol.hashCode() + natPort;
        }
    }

    static final class NatTableEntry {
        private final NatFlowKey key;
        private final int clientId;
        private final int natPort;
        private final int rewrittenSourceIp;
        private final int rewrittenDestinationIp;
        private volatile long lastSeen = System.currentTimeMillis();
        private volatile boolean tcpFinFromClient;
        private volatile boolean tcpFinFromNetwork;
        private volatile boolean tcpRstSeen;
        private volatile boolean inboundSeen;

        NatTableEntry(NatFlowKey key, int natPort, int rewrittenSourceIp, int rewrittenDestinationIp) {
            this.key = key;
            this.clientId = key.clientId;
            this.natPort = natPort;
            this.rewrittenSourceIp = rewrittenSourceIp;
            this.rewrittenDestinationIp = rewrittenDestinationIp;
        }

        void onTunnelPacket(IPv4Packet packet) {
            touch();
            updateTcpState(packet, true);
        }

        void onNetworkPacket(IPv4Packet packet) {
            touch();
            updateTcpState(packet, false);
        }

        void logInboundHit(IPv4Packet packet, boolean loopback) {
            if (inboundSeen) {
                return;
            }
            inboundSeen = true;

            TransportHeader transportHeader = packet.getTransportHeader();
            StringBuilder builder = new StringBuilder();
            builder.append("Captured inbound ")
                    .append(key.protocol)
                    .append(" reply for client #")
                    .append(clientId)
                    .append(": ")
                    .append(formatEndpoint(packet.getIpv4Header().getSource(), transportHeader.getSourcePort()))
                    .append(" -> ")
                    .append(formatEndpoint(packet.getIpv4Header().getDestination(), transportHeader.getDestinationPort()))
                    .append(" mapped back to ")
                    .append(formatEndpoint(key.deviceDestinationIp, key.deviceDestinationPort))
                    .append(" -> ")
                    .append(formatEndpoint(key.deviceSourceIp, key.deviceSourcePort));
            if (loopback) {
                builder.append(" (loopback)");
            }
            Log.d(TAG, builder.toString());
        }

        String describe() {
            return key.protocol + " "
                    + formatEndpoint(key.deviceSourceIp, key.deviceSourcePort)
                    + " -> "
                    + formatEndpoint(key.deviceDestinationIp, key.deviceDestinationPort)
                    + " via "
                    + formatEndpoint(rewrittenSourceIp, natPort)
                    + " -> "
                    + formatEndpoint(rewrittenDestinationIp, key.deviceDestinationPort);
        }

        boolean isExpired(long now) {
            if (key.protocol == IPv4Header.Protocol.UDP) {
                return now - lastSeen >= UDP_IDLE_TIMEOUT;
            }
            if (tcpRstSeen) {
                return true;
            }
            if (tcpFinFromClient && tcpFinFromNetwork) {
                return now - lastSeen >= TCP_FIN_GRACE_TIMEOUT;
            }
            if (tcpFinFromClient || tcpFinFromNetwork) {
                return now - lastSeen >= TCP_HALF_CLOSED_TIMEOUT;
            }
            return now - lastSeen >= TCP_IDLE_TIMEOUT;
        }

        private void updateTcpState(IPv4Packet packet, boolean fromClient) {
            if (key.protocol != IPv4Header.Protocol.TCP) {
                return;
            }
            TCPHeader tcpHeader = (TCPHeader) packet.getTransportHeader();
            if (tcpHeader.isRst()) {
                tcpRstSeen = true;
            }
            if (tcpHeader.isFin()) {
                if (fromClient) {
                    tcpFinFromClient = true;
                } else {
                    tcpFinFromNetwork = true;
                }
            }
        }

        private void touch() {
            lastSeen = System.currentTimeMillis();
        }
    }

    static final class PendingTcpDownlink {
        private static final int ALLOWED_FLAGS = TCPHeader.FLAG_ACK | TCPHeader.FLAG_PSH;
        private static final int TCP_SEQUENCE_OFFSET = 4;
        private static final int TCP_FLAGS_OFFSET = 12;
        private static final int TCP_FLAGS_LENGTH = 2;
        private static final int TCP_CHECKSUM_OFFSET = 16;
        private static final int TCP_CHECKSUM_LENGTH = 2;

        private final ByteBuffer raw = ByteBuffer.allocate(MAX_COALESCED_TCP_PACKET_LENGTH);
        private final int sourceIp;
        private final int destinationIp;
        private final int sourcePort;
        private final int destinationPort;
        private final int ipv4HeaderLength;
        private final int tcpHeaderLength;
        private final int acknowledgementNumber;
        private int totalLength;
        private int mergedFlags;
        private int nextSequenceNumber;

        PendingTcpDownlink(IPv4Packet packet) {
            IPv4Header ipv4Header = packet.getIpv4Header();
            TCPHeader tcpHeader = (TCPHeader) packet.getTransportHeader();

            sourceIp = ipv4Header.getSource();
            destinationIp = ipv4Header.getDestination();
            sourcePort = tcpHeader.getSourcePort();
            destinationPort = tcpHeader.getDestinationPort();
            ipv4HeaderLength = ipv4Header.getHeaderLength();
            tcpHeaderLength = tcpHeader.getHeaderLength();
            acknowledgementNumber = tcpHeader.getAcknowledgementNumber();
            mergedFlags = tcpHeader.getFlags();

            ByteBuffer packetRaw = packet.getRaw();
            totalLength = packetRaw.remaining();
            raw.put(packetRaw);
            nextSequenceNumber = tcpHeader.getSequenceNumber() + packet.getPayloadLength();
        }

        static boolean isEligible(IPv4Packet packet) {
            if (packet.getIpv4Header().getProtocol() != IPv4Header.Protocol.TCP) {
                return false;
            }

            TCPHeader tcpHeader = (TCPHeader) packet.getTransportHeader();
            if (packet.getPayloadLength() == 0 || packet.getRawLength() > MAX_COALESCED_TCP_PACKET_LENGTH) {
                return false;
            }

            int flags = tcpHeader.getFlags();
            return (flags & ~ALLOWED_FLAGS) == 0 && tcpHeader.isAck();
        }

        boolean canAppend(IPv4Packet packet) {
            if (!isEligible(packet)) {
                return false;
            }

            IPv4Header ipv4Header = packet.getIpv4Header();
            TCPHeader tcpHeader = (TCPHeader) packet.getTransportHeader();
            if (sourceIp != ipv4Header.getSource()
                    || destinationIp != ipv4Header.getDestination()
                    || sourcePort != tcpHeader.getSourcePort()
                    || destinationPort != tcpHeader.getDestinationPort()
                    || ipv4HeaderLength != ipv4Header.getHeaderLength()
                    || tcpHeaderLength != tcpHeader.getHeaderLength()
                    || acknowledgementNumber != tcpHeader.getAcknowledgementNumber()) {
                return false;
            }

            if (!sameTcpTemplate(currentTcpHeaderView(), tcpHeader)) {
                return false;
            }

            int payloadLength = packet.getPayloadLength();
            return tcpHeader.getSequenceNumber() == nextSequenceNumber && totalLength + payloadLength <= MAX_COALESCED_TCP_PACKET_LENGTH;
        }

        void append(IPv4Packet packet) {
            ByteBuffer payload = packet.getPayload();
            int payloadLength = payload.remaining();
            raw.position(totalLength);
            raw.put(payload);
            totalLength += payloadLength;
            nextSequenceNumber += payloadLength;
            mergedFlags |= ((TCPHeader) packet.getTransportHeader()).getFlags();
        }

        boolean shouldFlush() {
            return totalLength >= MAX_COALESCED_TCP_PACKET_LENGTH || (mergedFlags & TCPHeader.FLAG_PSH) != 0;
        }

        IPv4Packet toPacket() {
            raw.putShort(2, (short) totalLength);
            ByteBuffer packetRaw = raw.duplicate();
            packetRaw.position(0);
            packetRaw.limit(totalLength);

            IPv4Packet packet = new IPv4Packet(packetRaw.slice());
            TCPHeader tcpHeader = (TCPHeader) packet.getTransportHeader();
            tcpHeader.setAcknowledgementNumber(acknowledgementNumber);
            tcpHeader.setFlags(mergedFlags);
            packet.computeChecksums();
            return packet;
        }

        private TCPHeader currentTcpHeaderView() {
            ByteBuffer transport = raw.duplicate();
            transport.position(ipv4HeaderLength);
            transport.limit(ipv4HeaderLength + tcpHeaderLength);
            return new TCPHeader(transport.slice());
        }

        private static boolean sameTcpTemplate(TCPHeader first, TCPHeader second) {
            ByteBuffer left = first.getRaw();
            ByteBuffer right = second.getRaw();
            if (left.remaining() != right.remaining()) {
                return false;
            }

            for (int i = 0; i < left.remaining(); ++i) {
                if (ignoredTcpByte(i)) {
                    continue;
                }
                if (left.get(i) != right.get(i)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean ignoredTcpByte(int index) {
            return inRange(index, TCP_SEQUENCE_OFFSET, 4)
                    || inRange(index, TCP_FLAGS_OFFSET, TCP_FLAGS_LENGTH)
                    || inRange(index, TCP_CHECKSUM_OFFSET, TCP_CHECKSUM_LENGTH);
        }

        private static boolean inRange(int index, int start, int length) {
            return index >= start && index < start + length;
        }
    }

    private static String formatEndpoint(int ip, int port) {
        return Net.toInetAddress(ip).getHostAddress() + ":" + port;
    }

    static final class PortAllocator {
        private final String name;
        private final int minPort;
        private final int maxPort;
        private final boolean tcp;
        private final Set<Integer> leased = ConcurrentHashMap.newKeySet();
        private int cursor;

        PortAllocator(String name, int minPort, int maxPort, boolean tcp) {
            this.name = name;
            this.minPort = minPort;
            this.maxPort = maxPort;
            this.tcp = tcp;
            cursor = minPort;
        }

        synchronized int allocate() throws IOException {
            int candidate = cursor;
            do {
                if (!leased.contains(candidate) && isAvailable(candidate)) {
                    leased.add(candidate);
                    cursor = next(candidate);
                    return candidate;
                }
                candidate = next(candidate);
            } while (candidate != cursor);
            throw new IOException("No free NAT ports in allocator " + name);
        }

        synchronized void release(int port) {
            leased.remove(port);
        }

        private int next(int port) {
            return port == maxPort ? minPort : port + 1;
        }

        private boolean isAvailable(int port) {
            if (tcp) {
                return isTcpPortAvailable(port);
            }
            return isUdpPortAvailable(port);
        }

        private static boolean isTcpPortAvailable(int port) {
            try {
                ServerSocket serverSocket = new ServerSocket();
                serverSocket.setReuseAddress(false);
                serverSocket.bind(new InetSocketAddress((InetAddress) null, port));
                serverSocket.close();
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        private static boolean isUdpPortAvailable(int port) {
            try {
                DatagramSocket datagramSocket = new DatagramSocket(null);
                datagramSocket.setReuseAddress(false);
                datagramSocket.bind(new InetSocketAddress((InetAddress) null, port));
                datagramSocket.close();
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }
}
