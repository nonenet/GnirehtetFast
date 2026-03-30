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

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

final class UdpStatsTracker {

    interface LogSink {
        void log(String message);
    }

    interface Clock {
        long nowMillis();
    }

    private static final String TAG = "UdpStats";
    private static final long REPORT_INTERVAL_MS = 1000L;

    private final int clientId;
    private final LogSink logSink;
    private final Clock clock;
    private final AtomicLong lastReportTimeMs = new AtomicLong();
    private final AtomicBoolean totalLogged = new AtomicBoolean();

    private final AtomicLong totalTunnelToNetworkPackets = new AtomicLong();
    private final AtomicLong totalTunnelToNetworkBytes = new AtomicLong();
    private final AtomicLong periodTunnelToNetworkPackets = new AtomicLong();
    private final AtomicLong periodTunnelToNetworkBytes = new AtomicLong();

    private final AtomicLong totalWinDivertSendPackets = new AtomicLong();
    private final AtomicLong totalWinDivertSendBytes = new AtomicLong();
    private final AtomicLong periodWinDivertSendPackets = new AtomicLong();
    private final AtomicLong periodWinDivertSendBytes = new AtomicLong();

    private final AtomicLong totalWinDivertSendFailures = new AtomicLong();
    private final AtomicLong totalWinDivertSendFailureBytes = new AtomicLong();
    private final AtomicLong periodWinDivertSendFailures = new AtomicLong();
    private final AtomicLong periodWinDivertSendFailureBytes = new AtomicLong();

    private final AtomicLong totalWinDivertSendDurationNs = new AtomicLong();
    private final AtomicLong totalWinDivertSendMaxNs = new AtomicLong();
    private final AtomicLong periodWinDivertSendDurationNs = new AtomicLong();
    private final AtomicLong periodWinDivertSendMaxNs = new AtomicLong();

    private final AtomicLong totalNetworkToTunnelPackets = new AtomicLong();
    private final AtomicLong totalNetworkToTunnelBytes = new AtomicLong();
    private final AtomicLong periodNetworkToTunnelPackets = new AtomicLong();
    private final AtomicLong periodNetworkToTunnelBytes = new AtomicLong();

    private final AtomicLong totalClientSendFailures = new AtomicLong();
    private final AtomicLong totalClientSendFailureBytes = new AtomicLong();
    private final AtomicLong periodClientSendFailures = new AtomicLong();
    private final AtomicLong periodClientSendFailureBytes = new AtomicLong();

    private final AtomicLong totalBufferFullDrops = new AtomicLong();
    private final AtomicLong totalBufferFullDropBytes = new AtomicLong();
    private final AtomicLong periodBufferFullDrops = new AtomicLong();
    private final AtomicLong periodBufferFullDropBytes = new AtomicLong();

    private final AtomicLong totalTunnelWrittenPackets = new AtomicLong();
    private final AtomicLong totalTunnelWrittenBytes = new AtomicLong();
    private final AtomicLong periodTunnelWrittenPackets = new AtomicLong();
    private final AtomicLong periodTunnelWrittenBytes = new AtomicLong();

    private final AtomicLong totalClientWriteDurationNs = new AtomicLong();
    private final AtomicLong totalClientWriteMaxNs = new AtomicLong();
    private final AtomicLong periodClientWriteDurationNs = new AtomicLong();
    private final AtomicLong periodClientWriteMaxNs = new AtomicLong();

    private final AtomicLong currentBufferBytes = new AtomicLong();
    private final AtomicLong bufferCapacityBytes = new AtomicLong();
    private final AtomicLong totalBufferHighWaterBytes = new AtomicLong();
    private final AtomicLong periodBufferHighWaterBytes = new AtomicLong();

    UdpStatsTracker(int clientId) {
        this(clientId, (message) -> Log.i(TAG, message), System::currentTimeMillis);
    }

    UdpStatsTracker(int clientId, LogSink logSink, Clock clock) {
        this.clientId = clientId;
        this.logSink = logSink;
        this.clock = clock;
        lastReportTimeMs.set(clock.nowMillis());
    }

    void recordTunnelToNetworkReceived(int packetBytes) {
        increment(totalTunnelToNetworkPackets, totalTunnelToNetworkBytes, packetBytes);
        increment(periodTunnelToNetworkPackets, periodTunnelToNetworkBytes, packetBytes);
        maybeLogPeriod();
    }

    void recordWinDivertSendSuccess(int packetBytes, long durationNs) {
        increment(totalWinDivertSendPackets, totalWinDivertSendBytes, packetBytes);
        increment(periodWinDivertSendPackets, periodWinDivertSendBytes, packetBytes);
        addDuration(totalWinDivertSendDurationNs, totalWinDivertSendMaxNs, durationNs);
        addDuration(periodWinDivertSendDurationNs, periodWinDivertSendMaxNs, durationNs);
        maybeLogPeriod();
    }

    void recordWinDivertSendFailure(int packetBytes, long durationNs) {
        increment(totalWinDivertSendFailures, totalWinDivertSendFailureBytes, packetBytes);
        increment(periodWinDivertSendFailures, periodWinDivertSendFailureBytes, packetBytes);
        addDuration(totalWinDivertSendDurationNs, totalWinDivertSendMaxNs, durationNs);
        addDuration(periodWinDivertSendDurationNs, periodWinDivertSendMaxNs, durationNs);
        maybeLogPeriod();
    }

    void recordNetworkToTunnelMapped(int packetBytes) {
        increment(totalNetworkToTunnelPackets, totalNetworkToTunnelBytes, packetBytes);
        increment(periodNetworkToTunnelPackets, periodNetworkToTunnelBytes, packetBytes);
        maybeLogPeriod();
    }

    void recordClientSendFailure(int packetBytes) {
        increment(totalClientSendFailures, totalClientSendFailureBytes, packetBytes);
        increment(periodClientSendFailures, periodClientSendFailureBytes, packetBytes);
        maybeLogPeriod();
    }

    void recordBufferFullDrop(int packetBytes, int bufferBytes, int capacityBytes) {
        increment(totalBufferFullDrops, totalBufferFullDropBytes, packetBytes);
        increment(periodBufferFullDrops, periodBufferFullDropBytes, packetBytes);
        updateBufferState(bufferBytes, capacityBytes);
        maybeLogPeriod();
    }

    void recordTunnelSocketWrite(int writtenBytes, int completedPackets, long durationNs, int bufferBytes, int capacityBytes) {
        if (completedPackets > 0) {
            totalTunnelWrittenPackets.addAndGet(completedPackets);
            periodTunnelWrittenPackets.addAndGet(completedPackets);
        }
        if (writtenBytes > 0) {
            totalTunnelWrittenBytes.addAndGet(writtenBytes);
            periodTunnelWrittenBytes.addAndGet(writtenBytes);
        }
        addDuration(totalClientWriteDurationNs, totalClientWriteMaxNs, durationNs);
        addDuration(periodClientWriteDurationNs, periodClientWriteMaxNs, durationNs);
        updateBufferState(bufferBytes, capacityBytes);
        maybeLogPeriod();
    }

    void updateBufferState(int bufferBytes, int capacityBytes) {
        currentBufferBytes.set(bufferBytes);
        bufferCapacityBytes.set(capacityBytes);
        updateMax(totalBufferHighWaterBytes, bufferBytes);
        updateMax(periodBufferHighWaterBytes, bufferBytes);
    }

    void logTotals(String reason) {
        if (!totalLogged.compareAndSet(false, true)) {
            return;
        }
        logSink.log(buildLine("total",
                "reason=" + reason,
                totalTunnelToNetworkPackets.get(),
                totalTunnelToNetworkBytes.get(),
                totalWinDivertSendPackets.get(),
                totalWinDivertSendBytes.get(),
                totalWinDivertSendFailures.get(),
                totalWinDivertSendFailureBytes.get(),
                totalWinDivertSendDurationNs.get(),
                totalWinDivertSendMaxNs.get(),
                totalNetworkToTunnelPackets.get(),
                totalNetworkToTunnelBytes.get(),
                totalClientSendFailures.get(),
                totalClientSendFailureBytes.get(),
                totalBufferFullDrops.get(),
                totalBufferFullDropBytes.get(),
                totalTunnelWrittenPackets.get(),
                totalTunnelWrittenBytes.get(),
                totalClientWriteDurationNs.get(),
                totalClientWriteMaxNs.get(),
                currentBufferBytes.get(),
                totalBufferHighWaterBytes.get(),
                bufferCapacityBytes.get()));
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
        long tunnelToNetworkPackets = periodTunnelToNetworkPackets.getAndSet(0);
        long tunnelToNetworkBytes = periodTunnelToNetworkBytes.getAndSet(0);
        long winDivertSendPackets = periodWinDivertSendPackets.getAndSet(0);
        long winDivertSendBytes = periodWinDivertSendBytes.getAndSet(0);
        long winDivertSendFailures = periodWinDivertSendFailures.getAndSet(0);
        long winDivertSendFailureBytes = periodWinDivertSendFailureBytes.getAndSet(0);
        long winDivertSendDurationNs = periodWinDivertSendDurationNs.getAndSet(0);
        long winDivertSendMaxNs = periodWinDivertSendMaxNs.getAndSet(0);
        long networkToTunnelPackets = periodNetworkToTunnelPackets.getAndSet(0);
        long networkToTunnelBytes = periodNetworkToTunnelBytes.getAndSet(0);
        long clientSendFailures = periodClientSendFailures.getAndSet(0);
        long clientSendFailureBytes = periodClientSendFailureBytes.getAndSet(0);
        long bufferFullDrops = periodBufferFullDrops.getAndSet(0);
        long bufferFullDropBytes = periodBufferFullDropBytes.getAndSet(0);
        long tunnelWrittenPackets = periodTunnelWrittenPackets.getAndSet(0);
        long tunnelWrittenBytes = periodTunnelWrittenBytes.getAndSet(0);
        long clientWriteDurationNs = periodClientWriteDurationNs.getAndSet(0);
        long clientWriteMaxNs = periodClientWriteMaxNs.getAndSet(0);
        long bufferHighWaterBytes = periodBufferHighWaterBytes.getAndSet(0);
        long bufferBytes = currentBufferBytes.get();
        long capacityBytes = bufferCapacityBytes.get();

        boolean hasTraffic = tunnelToNetworkPackets != 0
                || winDivertSendPackets != 0
                || winDivertSendFailures != 0
                || networkToTunnelPackets != 0
                || clientSendFailures != 0
                || bufferFullDrops != 0
                || tunnelWrittenPackets != 0
                || bufferBytes != 0
                || bufferHighWaterBytes != 0;
        if (!hasTraffic) {
            return;
        }

        logSink.log(buildLine("period",
                null,
                tunnelToNetworkPackets,
                tunnelToNetworkBytes,
                winDivertSendPackets,
                winDivertSendBytes,
                winDivertSendFailures,
                winDivertSendFailureBytes,
                winDivertSendDurationNs,
                winDivertSendMaxNs,
                networkToTunnelPackets,
                networkToTunnelBytes,
                clientSendFailures,
                clientSendFailureBytes,
                bufferFullDrops,
                bufferFullDropBytes,
                tunnelWrittenPackets,
                tunnelWrittenBytes,
                clientWriteDurationNs,
                clientWriteMaxNs,
                bufferBytes,
                bufferHighWaterBytes,
                capacityBytes));
    }

    private String buildLine(String type, String extra, long tunnelToNetworkPackets, long tunnelToNetworkBytes,
            long winDivertSendPackets, long winDivertSendBytes, long winDivertSendFailures, long winDivertSendFailureBytes,
            long winDivertSendDurationNs, long winDivertSendMaxNs, long networkToTunnelPackets, long networkToTunnelBytes,
            long clientSendFailures, long clientSendFailureBytes, long bufferFullDrops, long bufferFullDropBytes,
            long tunnelWrittenPackets, long tunnelWrittenBytes, long clientWriteDurationNs, long clientWriteMaxNs,
            long bufferBytes, long bufferHighWaterBytes, long capacityBytes) {
        StringBuilder builder = new StringBuilder();
        builder.append(String.format(Locale.US,
                "udp_stats_pc type=%s client=%d tun_in_packets=%d tun_in_bytes=%d send_ok_packets=%d send_ok_bytes=%d "
                        + "send_fail_packets=%d send_fail_bytes=%d send_duration_ns=%d send_max_ns=%d "
                        + "net_in_packets=%d net_in_bytes=%d client_send_fail_packets=%d client_send_fail_bytes=%d "
                        + "buffer_full_packets=%d buffer_full_bytes=%d tunnel_written_packets=%d tunnel_written_bytes=%d "
                        + "tunnel_write_duration_ns=%d tunnel_write_max_ns=%d buffer_current_bytes=%d "
                        + "buffer_high_water_bytes=%d buffer_capacity_bytes=%d",
                type, clientId, tunnelToNetworkPackets, tunnelToNetworkBytes, winDivertSendPackets, winDivertSendBytes,
                winDivertSendFailures, winDivertSendFailureBytes, winDivertSendDurationNs, winDivertSendMaxNs,
                networkToTunnelPackets, networkToTunnelBytes, clientSendFailures, clientSendFailureBytes,
                bufferFullDrops, bufferFullDropBytes, tunnelWrittenPackets, tunnelWrittenBytes, clientWriteDurationNs,
                clientWriteMaxNs, bufferBytes, bufferHighWaterBytes, capacityBytes));
        if (extra != null) {
            builder.append(' ').append(extra);
        }
        return builder.toString();
    }

    private static void increment(AtomicLong packetCounter, AtomicLong byteCounter, int packetBytes) {
        packetCounter.incrementAndGet();
        byteCounter.addAndGet(packetBytes);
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
