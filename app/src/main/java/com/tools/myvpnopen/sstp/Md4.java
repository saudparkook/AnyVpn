package com.tools.myvpnopen.sstp;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** MD4 (RFC 1320). MS-CHAPv2 is built on it and no Android provider has it. */
final class Md4 {

    private static final int[][] SHIFTS = {{3, 7, 11, 19}, {3, 5, 9, 13}, {3, 9, 11, 15}};
    private static final int[][] ORDER = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
            {0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15},
            {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15}};
    private static final int[] ADD = {0, 0x5A827999, 0x6ED9EBA1};

    private Md4() {
    }

    static byte[] digest(byte[] message) {
        int blocks = (message.length + 8) / 64 + 1;
        ByteBuffer in = ByteBuffer.wrap(Arrays.copyOf(message, blocks * 64)).order(ByteOrder.LITTLE_ENDIAN);
        in.put(message.length, (byte) 0x80);
        in.putLong(blocks * 64 - 8, message.length * 8L);

        int[] s = {0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476};
        int[] x = new int[16];
        for (int b = 0; b < blocks; b++) {
            for (int i = 0; i < 16; i++) x[i] = in.getInt(b * 64 + i * 4);
            int[] v = s.clone();
            for (int round = 0; round < 3; round++) {
                for (int i = 0; i < 16; i++) {
                    int f = round == 0 ? v[1] & v[2] | ~v[1] & v[3]
                            : round == 1 ? v[1] & v[2] | v[1] & v[3] | v[2] & v[3]
                            : v[1] ^ v[2] ^ v[3];
                    int t = Integer.rotateLeft(v[0] + f + x[ORDER[round][i]] + ADD[round], SHIFTS[round][i % 4]);
                    v[0] = v[3];
                    v[3] = v[2];
                    v[2] = v[1];
                    v[1] = t;
                }
            }
            for (int i = 0; i < 4; i++) s[i] += v[i];
        }
        ByteBuffer out = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        for (int i : s) out.putInt(i);
        return out.array();
    }
}
