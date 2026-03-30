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

import java.util.ArrayList;
import java.util.List;

public class UdpStatsTrackerTest {

    @Test
    public void shouldLogPeriodicSummaryAndKeepTotals() {
        FakeClock clock = new FakeClock(1000);
        List<String> logs = new ArrayList<>();
        UdpStatsTracker tracker = new UdpStatsTracker(3, logs::add, clock);

        tracker.recordTunnelToNetworkReceived(1200);
        tracker.recordWinDivertSendSuccess(1200, 111);
        tracker.recordNetworkToTunnelMapped(1400);
        tracker.recordTunnelSocketWrite(1400, 1, 222, 128, 1024);

        Assert.assertTrue(logs.isEmpty());

        clock.advance(1000);
        tracker.recordTunnelToNetworkReceived(800);

        Assert.assertEquals(1, logs.size());
        String period = logs.get(0);
        Assert.assertTrue(period.contains("udp_stats_pc type=period client=3"));
        Assert.assertTrue(period.contains("tun_in_packets=2"));
        Assert.assertTrue(period.contains("tun_in_bytes=2000"));
        Assert.assertTrue(period.contains("send_ok_packets=1"));
        Assert.assertTrue(period.contains("net_in_packets=1"));
        Assert.assertTrue(period.contains("tunnel_written_packets=1"));
        Assert.assertTrue(period.contains("buffer_current_bytes=128"));
        Assert.assertTrue(period.contains("buffer_high_water_bytes=128"));
        Assert.assertTrue(period.contains("buffer_capacity_bytes=1024"));

        tracker.logTotals("test_complete");

        Assert.assertEquals(2, logs.size());
        String total = logs.get(1);
        Assert.assertTrue(total.contains("udp_stats_pc type=total client=3"));
        Assert.assertTrue(total.contains("reason=test_complete"));
        Assert.assertTrue(total.contains("tun_in_packets=2"));
        Assert.assertTrue(total.contains("tun_in_bytes=2000"));
        Assert.assertTrue(total.contains("send_ok_packets=1"));
        Assert.assertTrue(total.contains("net_in_packets=1"));
        Assert.assertTrue(total.contains("tunnel_written_packets=1"));
    }

    @Test
    public void shouldTrackFailuresAndOnlyLogTotalsOnce() {
        FakeClock clock = new FakeClock(5000);
        List<String> logs = new ArrayList<>();
        UdpStatsTracker tracker = new UdpStatsTracker(1, logs::add, clock);

        tracker.recordWinDivertSendFailure(512, 33);
        tracker.recordClientSendFailure(256);
        tracker.recordBufferFullDrop(256, 1024, 2048);
        tracker.logTotals("disconnect");
        tracker.logTotals("disconnect");

        Assert.assertEquals(1, logs.size());
        String total = logs.get(0);
        Assert.assertTrue(total.contains("send_fail_packets=1"));
        Assert.assertTrue(total.contains("client_send_fail_packets=1"));
        Assert.assertTrue(total.contains("buffer_full_packets=1"));
        Assert.assertTrue(total.contains("reason=disconnect"));
    }

    private static final class FakeClock implements UdpStatsTracker.Clock {
        private long nowMs;

        FakeClock(long nowMs) {
            this.nowMs = nowMs;
        }

        void advance(long deltaMs) {
            nowMs += deltaMs;
        }

        @Override
        public long nowMillis() {
            return nowMs;
        }
    }
}
