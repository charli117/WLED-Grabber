package com.abrenoch.wledgrabber.common.network.ps5;

import java.util.Arrays;

/**
 * Pure-Java GF(2^8) Cauchy Reed-Solomon erasure decoder matching Jerasure's
 * {@code cauchy_original_coding_matrix(k, m, 8)} (primitive polynomial 0x11d).
 */
public final class Ps5FecDecoder {
    private static final int GF_SIZE = 256;
    private static final int PRIM_POLY = 0x11d; // x^8 + x^4 + x^3 + x^2 + 1
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[GF_SIZE];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            EXP[i + 255] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= PRIM_POLY;
            }
        }
        LOG[0] = -1;
    }

    private Ps5FecDecoder() {
    }

    /** Generates Jerasure's original Cauchy m x k coding matrix over GF(2^8). */
    static int[] createCodingMatrix(int k, int m) {
        int[] matrix = new int[m * k];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < k; j++) {
                matrix[i * k + j] = gfInv((i ^ (m + j)) & 0xff);
            }
        }
        return matrix;
    }

    /** Encodes {@code m} parity units into {@code frameBuf[(k + i) * stride]} for tests. */
    public static void encodeParity(byte[] frameBuf, int unitSize, int stride, int k, int m) {
        int[] matrix = createCodingMatrix(k, m);
        for (int i = 0; i < m; i++) {
            int dstOff = (k + i) * stride;
            Arrays.fill(frameBuf, dstOff, dstOff + unitSize, (byte) 0);
            for (int j = 0; j < k; j++) {
                int coeff = matrix[i * k + j];
                if (coeff == 0) {
                    continue;
                }
                int srcOff = j * stride;
                if (coeff == 1) {
                    for (int b = 0; b < unitSize; b++) {
                        frameBuf[dstOff + b] ^= frameBuf[srcOff + b];
                    }
                } else {
                    int logC = LOG[coeff];
                    for (int b = 0; b < unitSize; b++) {
                        int v = frameBuf[srcOff + b] & 0xff;
                        if (v != 0) {
                            frameBuf[dstOff + b] ^= (byte) EXP[LOG[v] + logC];
                        }
                    }
                }
            }
        }
    }

    /**
     * Reconstructs missing source units in {@code frameBuf} using surviving source
     * and parity units. Returns {@code true} iff all missing source units (`< k`) are restored.
     */
    public static boolean decode(byte[] frameBuf, int unitSize, int stride,
                                 int k, int m, int[] erasures) {
        if (frameBuf == null || stride < unitSize || k <= 0 || m <= 0 || k + m > GF_SIZE) {
            return false;
        }
        boolean[] erased = new boolean[k + m];
        int missingData = 0;
        if (erasures != null) {
            for (int idx : erasures) {
                if (idx < 0 || idx >= k + m) {
                    return false;
                }
                if (!erased[idx]) {
                    erased[idx] = true;
                    if (idx < k) {
                        missingData++;
                    }
                }
            }
        }
        if (missingData == 0) {
            return true;
        }
        int surviving = 0;
        for (int i = 0; i < k + m; i++) {
            if (!erased[i]) {
                surviving++;
            }
        }
        if (surviving < k) {
            return false;
        }

        int[] coding = createCodingMatrix(k, m);
        int[] subMatrix = new int[k * k];
        int[] survivorUnits = new int[k];
        int row = 0;
        for (int unit = 0; unit < k + m && row < k; unit++) {
            if (erased[unit]) {
                continue;
            }
            survivorUnits[row] = unit;
            if (unit < k) {
                subMatrix[row * k + unit] = 1;
            } else {
                int parityRow = unit - k;
                System.arraycopy(coding, parityRow * k, subMatrix, row * k, k);
            }
            row++;
        }

        int[] inv = invertMatrix(subMatrix, k);
        if (inv == null) {
            return false;
        }

        byte[][] restored = new byte[missingData][unitSize];
        int[] restoredIndices = new int[missingData];
        int rIdx = 0;
        for (int dataIdx = 0; dataIdx < k; dataIdx++) {
            if (!erased[dataIdx]) {
                continue;
            }
            restoredIndices[rIdx] = dataIdx;
            byte[] dst = restored[rIdx];
            for (int col = 0; col < k; col++) {
                int coeff = inv[dataIdx * k + col];
                if (coeff == 0) {
                    continue;
                }
                int srcOff = survivorUnits[col] * stride;
                if (coeff == 1) {
                    for (int b = 0; b < unitSize; b++) {
                        dst[b] ^= frameBuf[srcOff + b];
                    }
                } else {
                    int logC = LOG[coeff];
                    for (int b = 0; b < unitSize; b++) {
                        int v = frameBuf[srcOff + b] & 0xff;
                        if (v != 0) {
                            dst[b] ^= (byte) EXP[LOG[v] + logC];
                        }
                    }
                }
            }
            rIdx++;
        }

        for (int i = 0; i < missingData; i++) {
            System.arraycopy(restored[i], 0, frameBuf, restoredIndices[i] * stride, unitSize);
        }
        return true;
    }

    private static int[] invertMatrix(int[] mat, int n) {
        int[] work = Arrays.copyOf(mat, n * n);
        int[] inv = new int[n * n];
        for (int i = 0; i < n; i++) {
            inv[i * n + i] = 1;
        }

        for (int col = 0; col < n; col++) {
            int pivot = col;
            while (pivot < n && work[pivot * n + col] == 0) {
                pivot++;
            }
            if (pivot == n) {
                return null;
            }
            if (pivot != col) {
                for (int j = 0; j < n; j++) {
                    int t1 = work[col * n + j];
                    work[col * n + j] = work[pivot * n + j];
                    work[pivot * n + j] = t1;
                    int t2 = inv[col * n + j];
                    inv[col * n + j] = inv[pivot * n + j];
                    inv[pivot * n + j] = t2;
                }
            }
            int diag = work[col * n + col];
            if (diag != 1) {
                int invDiag = gfInv(diag);
                for (int j = 0; j < n; j++) {
                    work[col * n + j] = gfMul(work[col * n + j], invDiag);
                    inv[col * n + j] = gfMul(inv[col * n + j], invDiag);
                }
            }
            for (int r = 0; r < n; r++) {
                if (r == col) {
                    continue;
                }
                int factor = work[r * n + col];
                if (factor != 0) {
                    for (int j = 0; j < n; j++) {
                        work[r * n + j] ^= gfMul(factor, work[col * n + j]);
                        inv[r * n + j] ^= gfMul(factor, inv[col * n + j]);
                    }
                }
            }
        }
        return inv;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return EXP[LOG[a] + LOG[b]];
    }

    private static int gfInv(int a) {
        if (a == 0) {
            throw new ArithmeticException("GF(2^8) division by zero");
        }
        return EXP[255 - LOG[a]];
    }
}
