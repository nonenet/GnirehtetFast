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

package com.genymobile.gnirehtet;

import android.util.Log;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

final class UdpStatsLogger {

    interface LogSink {
        void log(String message);
    }

    interface Clock {
        long nowMillis();
    }

    private static final String TAG = "UdpStats";
    private static final int UDP_PROTOCOL = 17;
    private static final long REPORT_INTERVAL_MS = 1000L;

    private static final UdpStatsLogger DISABLED = new UdpStatsLogger(false, (message) -> { }, System::currentTimeMillis);

    private final boolean enabled;
    private final LogSink logSink;
    private final Clock clock;
    private final AtomicLong lastReportTimeMs = new AtomicLong();
    private final AtomicBoolean totalLogged = new AtomicBoolean();

    private final AtomicLong totalTunnelToDevicePackets = new AtomicLong();
    private final AtomicLong totalTunnelToDeviceBytes = new AtomicLong();
    private final AtomicLong periodTunnelToDevicePackets = new AtomicLong();
    private final AtomicLong periodTunnelToDeviceBytes = new AtomicLong();

    private final AtomicLong totalTunnelReceiveCalls = new AtomicLong();
    private final AtomicLong totalTunnelReceiveBytes = new AtomicLong();
    private final AtomicLong periodTunnelReceiveCalls = new AtomicLong();
    private final AtomicLong periodTunnelReceiveBytes = new AtomicLong();

    private final AtomicLong totalTunnelReceiveDurationNs = new AtomicLong();
    private final AtomicLong totalTunnelReceiveMaxNs = new AtomicLong();
    private final AtomicLong periodTunnelReceiveDurationNs = new AtomicLong();
    private final AtomicLong periodTunnelReceiveMaxNs = new AtomicLong();

    private final AtomicLong totalVpnWritePackets = new AtomicLong();
    private final AtomicLong totalVpnWriteBytes = new AtomicLong();
    private final AtomicLong periodVpnWritePackets = new AtomicLong();
    private final AtomicLong periodVpnWriteBytes = new AtomicLong();

    private final AtomicLong totalVpnWriteDurationNs = new AtomicLong();
    private final AtomicLong totalVpnWriteMaxNs = new AtomicLong();
    private final AtomicLong periodVpnWriteDurationNs = new AtomicLong();
    private final AtomicLong periodVpnWriteMaxNs = new AtomicLong();

    private final AtomicLong totalDeviceToTunnelPackets = new AtomicLong();
    private final AtomicLong totalDeviceToTunnelBytes = new AtomicLong();
    private final AtomicLong periodDeviceToTunnelPackets = new AtomicLong();
    private final AtomicLong periodDeviceToTunnelBytes = new AtomicLong();

    private final AtomicLong totalTunnelSendPackets = new AtomicLong();
    private final AtomicLong totalTunnelSendBytes = new AtomicLong();
    private final AtomicLong periodTunnelSendPackets = new AtomicLong();
    private final AtomicLong periodTunnelSendBytes = new AtomicLong();

    private final AtomicLong totalTunnelSendDurationNs = new AtomicLong();
    private final AtomicLong totalTunnelSendMaxNs = new AtomicLong();
    private final AtomicLong periodTunnelSendDurationNs = new AtomicLong();
    private final AtomicLong periodTunnelSendMaxNs = new AtomicLong();

    static UdpStatsLogger create(boolean enabled) {
        if (!enabled) {
            return DISABLED;
        }
        return new UdpStatsLogger(true, (message) -> Log.i(TAG, message), System::currentTimeMillis);
    }

    UdpStatsLogger(boolean enabled, LogSink logSink, Clock clock) {
        this.enabled = enabled;
        this.logSink = logSink;
        this.clock = clock;
        lastReportTimeMs.set(clock.nowMillis());
    }

    boolean isEnabled() {
        return enabled;
    }

    IPPacketOutputStream.PacketObserver createPacketObserver() {
        if (!enabled) {
            return IPPacketOutputStream.PacketObserver.NO_OP;
        }
        return new IPPacketOutputStream.PacketObserver() {
            @Override
            public void onPacketIdentified(int protocol, int packetLength) {
                recordTunnelToDevicePacket(protocol, packetLength);
            }

            @Override
            public void onPacketWritten(int protocol, int packetLength, long durationNs) {
                recordVpnWrite(protocol, packetLength, durationNs);
            }
        };
    }

    void recordDeviceToTunnelPacket(int protocol, int packetLength) {
        if (!enabled || protocol != UDP_PROTOCOL) {
            return;
        }
        increment(totalDeviceToTunnelPackets, totalDeviceToTunnelBytes, packetLength);
        increment(periodDeviceToTunnelPackets, periodDeviceToTunnelBytes, packetLength);
        maybeLogPeriod();
    }

    void recordTunnelSend(int protocol, int packetLength, long durationNs) {
        if (!enabled || protocol != UDP_PROTOCOL) {
            return;
        }
        increment(totalTunnelSendPackets, totalTunnelSendBytes, packetLength);
        increment(periodTunnelSendPackets, periodTunnelSendBytes, packetLength);
        addDuration(totalTunnelSendDurationNs, totalTunnelSendMaxNs, durationNs);
        addDuration(periodTunnelSendDurationNs, periodTunnelSendMaxNs, durationNs);
        maybeLogPeriod();
    }

    void recordTunnelReceive(int bytesRead, long durationNs) {
        if (!enabled || bytesRead <= 0) {
            return;
        }
        totalTunnelReceiveCalls.incrementAndGet();
        totalTunnelReceiveBytes.addAndGet(bytesRead);
        periodTunnelReceiveCalls.incrementAndGet();
        periodTunnelReceiveBytes.addAndGet(bytesRead);
        addDuration(totalTunnelReceiveDurationNs, totalTunnelReceiveMaxNs, durationNs);
        addDuration(periodTunnelReceiveDurationNs, periodTunnelReceiveMaxNs, durationNs);
        maybeLogPeriod();
    }

    void logTotals(String reason) {
        if (!enabled || !totalLogged.compareAndSet(false, true)) {
            return;
        }
        logSink.log(buildLine("total",
                "reason=" + reason,
                totalTunnelToDevicePackets.get(),
                totalTunnelToDeviceBytes.get(),
                totalTunnelReceiveCalls.get(),
                totalTunnelReceiveBytes.get(),
                totalTunnelReceiveDurationNs.get(),
                totalTunnelReceiveMaxNs.get(),
                totalVpnWritePackets.get(),
                totalVpnWriteBytes.get(),
                totalVpnWriteDurationNs.get(),
                totalVpnWriteMaxNs.get(),
                totalDeviceToTunnelPackets.get(),
                totalDeviceToTunnelBytes.get(),
                totalTunnelSendPackets.get(),
                totalTunnelSendBytes.get(),
                totalTunnelSendDurationNs.get(),
                totalTunnelSendMaxNs.get()));
    }

    private void recordTunnelToDevicePacket(int protocol, int packetLength) {
        if (protocol != UDP_PROTOCOL) {
            return;
        }
        increment(totalTunnelToDevicePackets, totalTunnelToDeviceBytes, packetLength);
        increment(periodTunnelToDevicePackets, periodTunnelToDeviceBytes, packetLength);
        maybeLogPeriod();
    }

    private void recordVpnWrite(int protocol, int packetLength, long durationNs) {
        if (protocol != UDP_PROTOCOL) {
            return;
        }
        increment(totalVpnWritePackets, totalVpnWriteBytes, packetLength);
        increment(periodVpnWritePackets, periodVpnWriteBytes, packetLength);
        addDuration(totalVpnWriteDurationNs, totalVpnWriteMaxNs, durationNs);
        addDuration(periodVpnWriteDurationNs, periodVpnWriteMaxNs, durationNs);
        maybeLogPeriod();
    }

    private void maybeLogPeriod() {
        long now = clock.nowMillis();
        long last = lastReportTimeMs.get();
        if (now - last < REPORT_INTERVAL_MS) {
            return;
        }
        if (!lastReportTimeMs.compareAndSet(last, now)) {
            return;
        }
        logPeriodSnapshot(false);
    }

    private void logPeriodSnapshot(boolean force) {
        long tunnelToDevicePackets = periodTunnelToDevicePackets.getAndSet(0);
        long tunnelToDeviceBytes = periodTunnelToDeviceBytes.getAndSet(0);
        long tunnelReceiveCalls = periodTunnelReceiveCalls.getAndSet(0);
        long tunnelReceiveBytes = periodTunnelReceiveBytes.getAndSet(0);
        long tunnelReceiveDurationNs = periodTunnelReceiveDurationNs.getAndSet(0);
        long tunnelReceiveMaxNs = periodTunnelReceiveMaxNs.getAndSet(0);
        long vpnWritePackets = periodVpnWritePackets.getAndSet(0);
        long vpnWriteBytes = periodVpnWriteBytes.getAndSet(0);
        long vpnWriteDurationNs = periodVpnWriteDurationNs.getAndSet(0);
        long vpnWriteMaxNs = periodVpnWriteMaxNs.getAndSet(0);
        long deviceToTunnelPackets = periodDeviceToTunnelPackets.getAndSet(0);
        long deviceToTunnelBytes = periodDeviceToTunnelBytes.getAndSet(0);
        long tunnelSendPackets = periodTunnelSendPackets.getAndSet(0);
        long tunnelSendBytes = periodTunnelSendBytes.getAndSet(0);
        long tunnelSendDurationNs = periodTunnelSendDurationNs.getAndSet(0);
        long tunnelSendMaxNs = periodTunnelSendMaxNs.getAndSet(0);

        boolean hasTraffic = tunnelToDevicePackets != 0
                || tunnelReceiveCalls != 0
                || vpnWritePackets != 0
                || deviceToTunnelPackets != 0
                || tunnelSendPackets != 0;
        if (!hasTraffic) {
            return;
        }

        logSink.log(buildLine("period",
                null,
                tunnelToDevicePackets,
                tunnelToDeviceBytes,
                tunnelReceiveCalls,
                tunnelReceiveBytes,
                tunnelReceiveDurationNs,
                tunnelReceiveMaxNs,
                vpnWritePackets,
                vpnWriteBytes,
                vpnWriteDurationNs,
                vpnWriteMaxNs,
                deviceToTunnelPackets,
                deviceToTunnelBytes,
                tunnelSendPackets,
                tunnelSendBytes,
                tunnelSendDurationNs,
                tunnelSendMaxNs));
    }

    private String buildLine(String type, String extra, long tunnelToDevicePackets, long tunnelToDeviceBytes, long tunnelReceiveCalls,
            long tunnelReceiveBytes, long tunnelReceiveDurationNs, long tunnelReceiveMaxNs, long vpnWritePackets,
            long vpnWriteBytes, long vpnWriteDurationNs, long vpnWriteMaxNs, long deviceToTunnelPackets,
            long deviceToTunnelBytes, long tunnelSendPackets, long tunnelSendBytes, long tunnelSendDurationNs,
            long tunnelSendMaxNs) {
        StringBuilder builder = new StringBuilder();
        builder.append(String.format(Locale.US,
                "udp_stats_android type=%s tunnel_to_device_packets=%d tunnel_to_device_bytes=%d "
                        + "tunnel_receive_calls=%d tunnel_receive_bytes=%d tunnel_receive_duration_ns=%d "
                        + "tunnel_receive_max_ns=%d "
                        + "vpn_write_packets=%d vpn_write_bytes=%d vpn_write_duration_ns=%d vpn_write_max_ns=%d "
                        + "device_to_tunnel_packets=%d device_to_tunnel_bytes=%d tunnel_send_packets=%d "
                        + "tunnel_send_bytes=%d tunnel_send_duration_ns=%d tunnel_send_max_ns=%d",
                type, tunnelToDevicePackets, tunnelToDeviceBytes, tunnelReceiveCalls, tunnelReceiveBytes,
                tunnelReceiveDurationNs, tunnelReceiveMaxNs, vpnWritePackets, vpnWriteBytes, vpnWriteDurationNs,
                vpnWriteMaxNs, deviceToTunnelPackets, deviceToTunnelBytes, tunnelSendPackets, tunnelSendBytes,
                tunnelSendDurationNs, tunnelSendMaxNs));
        if (extra != null) {
            builder.append(' ').append(extra);
        }
        return builder.toString();
    }

    private static void increment(AtomicLong packetCounter, AtomicLong byteCounter, int packetLength) {
        packetCounter.incrementAndGet();
        byteCounter.addAndGet(packetLength);
    }

    private static void addDuration(AtomicLong total, AtomicLong max, long durationNs) {
        total.addAndGet(durationNs);
        updateMax(max, durationNs);
    }

    private static void updateMax(AtomicLong max, long candidate) {
        long current = max.get();
        while (candidate > current && !max.compareAndSet(current, candidate)) {
            current = max.get();
        }
    }
}
