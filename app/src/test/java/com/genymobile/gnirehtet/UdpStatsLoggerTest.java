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

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class UdpStatsLoggerTest {

    @Test
    public void shouldLogPeriodicAndTotalAndroidSummaries() {
        FakeClock clock = new FakeClock(1000);
        List<String> logs = new ArrayList<>();
        UdpStatsLogger logger = new UdpStatsLogger(true, logs::add, clock);

        logger.recordDeviceToTunnelPacket(17, 1200);
        logger.recordTunnelSend(17, 1200, 50);
        logger.recordTunnelReceive(1400, 25);
        IPPacketOutputStream.PacketObserver observer = logger.createPacketObserver();
        observer.onPacketIdentified(17, 1400);
        observer.onPacketWritten(17, 1400, 75);

        Assert.assertTrue(logs.isEmpty());

        clock.advance(1000);
        logger.recordDeviceToTunnelPacket(17, 800);

        Assert.assertEquals(1, logs.size());
        String period = logs.get(0);
        Assert.assertTrue(period.contains("udp_stats_android type=period"));
        Assert.assertTrue(period.contains("tunnel_to_device_packets=1"));
        Assert.assertTrue(period.contains("tunnel_receive_calls=1"));
        Assert.assertTrue(period.contains("tunnel_receive_bytes=1400"));
        Assert.assertTrue(period.contains("vpn_write_packets=1"));
        Assert.assertTrue(period.contains("device_to_tunnel_packets=2"));
        Assert.assertTrue(period.contains("tunnel_send_packets=1"));

        logger.logTotals("stop");

        Assert.assertEquals(2, logs.size());
        String total = logs.get(1);
        Assert.assertTrue(total.contains("udp_stats_android type=total"));
        Assert.assertTrue(total.contains("reason=stop"));
        Assert.assertTrue(total.contains("tunnel_receive_calls=1"));
        Assert.assertTrue(total.contains("device_to_tunnel_packets=2"));
        Assert.assertTrue(total.contains("tunnel_to_device_packets=1"));
    }

    @Test
    public void shouldStayQuietWhenDisabled() {
        FakeClock clock = new FakeClock(2000);
        List<String> logs = new ArrayList<>();
        UdpStatsLogger logger = new UdpStatsLogger(false, logs::add, clock);

        logger.recordDeviceToTunnelPacket(17, 1200);
        logger.recordTunnelSend(17, 1200, 10);
        logger.recordTunnelReceive(1200, 10);
        logger.createPacketObserver().onPacketIdentified(17, 1200);
        logger.createPacketObserver().onPacketWritten(17, 1200, 10);
        logger.logTotals("disabled");

        Assert.assertTrue(logs.isEmpty());
    }

    private static final class FakeClock implements UdpStatsLogger.Clock {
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
