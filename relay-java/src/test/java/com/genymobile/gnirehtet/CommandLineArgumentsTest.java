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

import org.junit.Assert;
import org.junit.Test;

public class CommandLineArgumentsTest {

    private static final int ACCEPT_ALL = CommandLineArguments.PARAM_SERIAL | CommandLineArguments.PARAM_DNS_SERVER
            | CommandLineArguments.PARAM_ROUTES | CommandLineArguments.PARAM_PORT | CommandLineArguments.PARAM_UDP_STATS;

    @Test
    public void testNoArgs() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL);
        Assert.assertNull(args.getSerial());
        Assert.assertNull(args.getDnsServers());
        Assert.assertEquals(CommandLineArguments.DEFAULT_PORT, args.getPort());
    }

    @Test
    public void testSerialOnly() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "myserial");
        Assert.assertEquals("myserial", args.getSerial());
        Assert.assertNull(args.getDnsServers());
    }

    @Test
    public void testShortSerialParameter() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "-s", "myserial");
        Assert.assertEquals("myserial", args.getSerial());
        Assert.assertNull(args.getDnsServers());
    }

    @Test
    public void testLongSerialParameter() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "--serial", "myserial");
        Assert.assertEquals("myserial", args.getSerial());
        Assert.assertNull(args.getDnsServers());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testInvalidParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "myserial", "other");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testMissingShortSerialParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-s");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testDuplicateSerialParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-s", "myserial", "--serial", "other");
    }

    @Test
    public void testDnsServersOnly() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "-d", "8.8.8.8");
        Assert.assertNull(args.getSerial());
        Assert.assertEquals("8.8.8.8", args.getDnsServers());
    }

    @Test
    public void testSerialAndDnsServers() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "myserial", "-d", "8.8.8.8");
        Assert.assertEquals("myserial", args.getSerial());
        Assert.assertEquals("8.8.8.8", args.getDnsServers());
    }

    @Test
    public void testDnsServersAndSerial() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "-d", "8.8.8.8", "myserial");
        Assert.assertEquals("myserial", args.getSerial());
        Assert.assertEquals("8.8.8.8", args.getDnsServers());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testSerialWithNoDnsServersParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "myserial", "-d");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNoDnsServersParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-d");
    }

    @Test
    public void testRoutesParameter() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "-r", "1.2.3.0/24");
        Assert.assertEquals("1.2.3.0/24", args.getRoutes());
    }

    @Test
    public void testPortParameter() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "-p", "4242");
        Assert.assertEquals(4242, args.getPort());
    }

    @Test
    public void testUdpStatsParameter() {
        CommandLineArguments args = CommandLineArguments.parse(ACCEPT_ALL, "--udp-stats");
        Assert.assertTrue(args.isUdpStatsEnabled());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testDuplicateUdpStatsParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "--udp-stats", "--udp-stats");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testDuplicatePortParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-p", "4242", "-p", "4343");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testMissingPortParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-p");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNoRoutesParameter() {
        CommandLineArguments.parse(ACCEPT_ALL, "-r");
    }
}
