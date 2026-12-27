// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import java.util.Random;
import static org.junit.Assert.*;

public class LumiaNrReferenceTest {
    private static final int S = LumiaNrReference.PATCH;

    private static byte[] scene(int kind) {
        byte[] pixels = new byte[S * S];
        for (int y = 0; y < S; y++) {
            for (int x = 0; x < S; x++) {
                int value = 110;
                if (kind == 0) value = 80 + 70 * ((x / 12 + y / 12) % 2) + 25 * ((x / 5) % 2);
                if (kind == 1) {
                    int xx = x % 27, yy = y % 23;
                    boolean stroke = (xx >= 3 && xx <= 5 && yy >= 5 && yy <= 17)
                            || (xx >= 3 && xx <= 18
                            && (yy == 5 || yy == 6 || yy == 11 || yy == 12 || yy == 16 || yy == 17));
                    value = stroke ? 60 : 190;
                }
                pixels[y * S + x] = (byte) value;
            }
        }
        return pixels;
    }

    private static byte[] blur(byte[] src, int r) {
        byte[] out = src.clone();
        for (int y = r; y < S - r; y++) {
            for (int x = r; x < S - r; x++) {
                int sum = 0;
                for (int dy = -r; dy <= r; dy++)
                    for (int dx = -r; dx <= r; dx++) sum += src[(y + dy) * S + x + dx] & 255;
                out[y * S + x] = (byte) (sum / ((2 * r + 1) * (2 * r + 1)));
            }
        }
        return out;
    }

    private static byte[] noise(byte[] src, int amplitude, long seed) {
        Random random = new Random(seed);
        byte[] out = new byte[src.length];
        for (int i = 0; i < src.length; i++) {
            int v = (src[i] & 255) + random.nextInt(2 * amplitude + 1) - amplitude;
            out[i] = (byte) Math.max(0, Math.min(255, v));
        }
        return out;
    }

    @Test
    public void coherentSharperEdgesWinAndReverseDoesNot() {
        for (int[] fixture : new int[][] {{0, 1}, {0, 2}, {1, 1}}) {
            byte[] sharp = scene(fixture[0]), blurred = blur(sharp, fixture[1]);
            for (int amplitude : new int[] {0, 8, 16}) {
                for (int seed = 0; seed < 5; seed++) {
                    byte[] a = noise(blurred, amplitude, seed + 7);
                    byte[] b = noise(sharp, amplitude, seed + 27);
                    assertTrue(LumiaNrReference.preferSecondPatch(a, b));
                    assertFalse(LumiaNrReference.preferSecondPatch(b, a));
                }
            }
        }
    }

    @Test
    public void tiedTexturesAndIndependentNoiseKeepFirst() {
        for (int kind = 0; kind < 3; kind++) {
            byte[] base = scene(kind);
            for (int amplitude : new int[] {0, 8, 16, 32, 48, 64}) {
                for (int seed = 0; seed < 5; seed++) {
                    byte[] a = noise(base, amplitude, seed + 7);
                    byte[] b = noise(base, amplitude, seed + 27);
                    assertFalse(LumiaNrReference.preferSecondPatch(a, b));
                    assertFalse(LumiaNrReference.preferSecondPatch(base, b));
                }
            }
        }
    }

    @Test
    public void contrastAndChangedEdgePositionsKeepFirst() {
        for (int kind = 0; kind < 2; kind++) {
            byte[] base = scene(kind), contrast = new byte[S * S];
            byte[] shifted = new byte[S * S], rotated = new byte[S * S];
            for (int y = 0; y < S; y++) {
                for (int x = 0; x < S; x++) {
                    int i = y * S + x;
                    int v = (int) Math.round(((base[i] & 255) - 125) * 1.3 + 125);
                    contrast[i] = (byte) Math.max(0, Math.min(255, v));
                    shifted[i] = base[y * S + (x + 2) % S];
                    rotated[i] = base[x * S + S - 1 - y];
                }
            }
            for (byte[] other : new byte[][] {contrast, shifted, rotated}) {
                assertFalse(LumiaNrReference.preferSecondPatch(base, other));
                assertFalse(LumiaNrReference.preferSecondPatch(other, base));
            }
        }
    }
}
