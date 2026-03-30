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

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.ptr.IntByReference;

import java.io.IOException;

public final class WinDivertNative {

    static final int WINDIVERT_LAYER_NETWORK = 0;
    static final int WINDIVERT_PARAM_QUEUE_LENGTH = 0;
    static final int WINDIVERT_PARAM_QUEUE_SIZE = 2;

    private WinDivertNative() {
        // not instantiable
    }

    static Api load() throws IOException {
        try {
            return Native.load("WinDivert", Api.class);
        } catch (UnsatisfiedLinkError e) {
            throw new IOException("Failed to load WinDivert.dll", e);
        }
    }

    public interface Api extends Library {
        Pointer WinDivertOpen(String filter, int layer, short priority, long flags);

        boolean WinDivertRecv(Pointer handle, byte[] packet, int packetLen, IntByReference readLen, Address address);

        boolean WinDivertRecvEx(Pointer handle, byte[] packet, int packetLen, IntByReference readLen, long flags, Address[] address,
                IntByReference addressLen, Pointer overlapped);

        boolean WinDivertSend(Pointer handle, byte[] packet, int packetLen, IntByReference writeLen, Address address);

        boolean WinDivertSetParam(Pointer handle, int param, long value);

        boolean WinDivertClose(Pointer handle);
    }

    @Structure.FieldOrder({"timestamp", "flags", "data"})
    public static final class Address extends Structure {

        private static final long FLAG_OUTBOUND = 1L << 17;
        private static final long FLAG_LOOPBACK = 1L << 18;
        private static final long FLAG_IMPOSTOR = 1L << 19;

        public long timestamp;
        public long flags;
        public byte[] data = new byte[64];

        void setOutbound(boolean outbound) {
            setFlag(FLAG_OUTBOUND, outbound);
        }

        void setImpostor(boolean impostor) {
            setFlag(FLAG_IMPOSTOR, impostor);
        }

        boolean isLoopback() {
            return (flags & FLAG_LOOPBACK) != 0;
        }

        private void setFlag(long bit, boolean enabled) {
            if (enabled) {
                flags |= bit;
            } else {
                flags &= ~bit;
            }
        }
    }
}
