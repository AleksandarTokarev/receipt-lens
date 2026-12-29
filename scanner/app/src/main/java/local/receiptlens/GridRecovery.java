package local.receiptlens;

import java.util.Arrays;

/**
 * Resample a square Data Matrix when the locator found it but a single straight
 * grid was a poor fit. All distances in the displacement field are in cells.
 */
final class GridRecovery {
    // Bound the amount of image processing regardless of the camera resolution.
    static final int SIDE = 288;
    private static final int TILES = 6;
    private static final int[] SIZES = {
            10, 12, 14, 16, 18, 20, 22, 24, 26, 32, 36, 40, 44, 48, 52, 64, 72, 80, 88, 96
    };
    private static final double TURN = 2 * Math.PI;

    interface Decoder {
        byte[] decode(int[] cells, int size, int threshold);
    }

    private final int[] gray;
    private final double[] cos = new double[SIDE], sin = new double[SIDE];

    GridRecovery(int[] gray) {
        this.gray = gray;
    }

    // A detector that only sees the solid L has a rougher fourth corner. Track
    // both directions together instead of assuming a single fold direction.
    byte[] recoverMesh(Decoder decoder) {
        int size = estimateSize();
        if (size < 32 || size > 80) return null;
        frequency(size);
        // A straight shadow can look like a third solid edge. Resolve an
        // ambiguous orientation using the timing tracks and the decoder.
        int[] patch = gray;
        for (int turn = 0; turn < 4; ++turn) {
            byte[] result = new MeshRecovery(patch, size).recover(decoder, cos, sin);
            if (result != null) return result;
            if (turn == 3) break;
            int[] rotated = new int[patch.length];
            for (int y = 0; y < SIDE; ++y)
                for (int x = 0; x < SIDE; ++x)
                    rotated[y * SIDE + x] = patch[x * SIDE + SIDE - 1 - y];
            patch = rotated;
        }
        return null;
    }

    byte[] recover(Decoder decoder) {
        int size = estimateSize();
        if (size == 0) return null;
        frequency(size);
        // Work in narrow strips perpendicular to the bend. Try both fold directions.
        for (boolean vertical : new boolean[]{false, true}) {
            int across = Math.max(2, Math.round(size / 10f));
            int cols = vertical ? size / 2 : across;
            int rows = vertical ? across : size / 2;
            double[] dx = new double[cols * rows], dy = new double[cols * rows];
            measure(dx, dy, cols, rows, vertical);
            int[] cells = sampleCells(size, dx, dy, cols, rows);
            int[] sorted = cells.clone();
            Arrays.sort(sorted);
            int dark = sorted[cells.length / 10], light = sorted[cells.length * 9 / 10];
            if (light - dark < 24) continue;
            // A faint thermal mark can be much closer to the paper than the darkest ink.
            for (int percent : new int[]{80, 60, 45, 88}) {
                int threshold = dark + (light - dark) * percent / 100;
                byte[] result = decoder.decode(cells, size, threshold);
                if (result != null) return result;
            }
        }
        return null;
    }

    private void frequency(int size) {
        for (int i = 0; i < SIDE; ++i) {
            double angle = TURN * i * size / SIDE;
            cos[i] = Math.cos(angle);
            sin[i] = Math.sin(angle);
        }
    }

    // Edges line up at multiples of the cell pitch. Score their periodicity in
    // small tiles so a shift in one part of the paper cannot cancel another.
    private int estimateSize() {
        int[] horizontal = new int[TILES * SIDE], vertical = new int[TILES * SIDE];
        int tile = SIDE / TILES;
        int energy = 0;
        for (int y = 0; y < SIDE; y++) {
            for (int x = 0; x < SIDE; x++) {
                int i = y * SIDE + x;
                int gx = x > 0 ? Math.abs(gray[i] - gray[i - 1]) : 0;
                int gy = y > 0 ? Math.abs(gray[i] - gray[i - SIDE]) : 0;
                horizontal[y / tile * SIDE + x] += gx;
                vertical[x / tile * SIDE + y] += gy;
                energy += gx + gy;
            }
        }
        int best = 0;
        double highest = 0;
        for (int size : SIZES) {
            frequency(size);
            double score = strength(horizontal, tile) + strength(vertical, tile);
            if (score > highest) {
                highest = score;
                best = size;
            }
        }
        return highest > energy * 0.18 ? best : 0;
    }

    private double strength(int[] values, int tile) {
        double sum = 0;
        for (int start = 0; start < values.length; start += tile) {
            double a = 0, b = 0;
            for (int j = 0; j < tile; j++) {
                int k = start % SIDE + j;
                a += cos[k] * values[start + j];
                b += sin[k] * values[start + j];
            }
            sum += Math.sqrt(a * a + b * b);
        }
        return sum;
    }

    // The phase of these edge sums gives the local offset modulo one cell.
    // Start at the solid finder edge, following nearby shifts continuously.
    private void measure(double[] dx, double[] dy, int cols, int rows, boolean vertical) {
        for (int row = rows - 1; row >= 0; row--) {
            for (int col = 0; col < cols; col++) {
                double ax = 0, bx = 0, ay = 0, by = 0;
                int endX = (col + 1) * SIDE / cols, endY = (row + 1) * SIDE / rows;
                for (int y = row * SIDE / rows; y < endY; y++) {
                    for (int x = col * SIDE / cols; x < endX; x++) {
                        int i = y * SIDE + x;
                        int gx = x > 0 ? Math.abs(gray[i] - gray[i - 1]) : 0;
                        int gy = y > 0 ? Math.abs(gray[i] - gray[i - SIDE]) : 0;
                        ax += gx * cos[x];
                        bx += gx * sin[x];
                        ay += gy * cos[y];
                        by += gy * sin[y];
                    }
                }
                int i = row * cols + col;
                int previous = vertical ? (col == 0 ? -1 : i - 1) : (row == rows - 1 ? -1 : i + cols);
                dx[i] = offset(ax, bx, previous < 0 ? 0 : dx[previous]);
                dy[i] = offset(ay, by, previous < 0 ? 0 : dy[previous]);
            }
        }
    }

    private static double offset(double a, double b, double previous) {
        if (a == 0 && b == 0) return previous;
        double local = Math.atan2(b, a) / TURN;
        return local + Math.rint(previous - local);
    }

    private int[] sampleCells(int size, double[] dx, double[] dy, int cols, int rows) {
        int[] samples = new int[size * size];
        double pitch = (double) SIDE / size;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double u = (x + 0.5) * cols / size - 0.5;
                double v = (y + 0.5) * rows / size - 0.5;
                double cx = x + 0.5 + interpolate(dx, cols, rows, u, v);
                double cy = y + 0.5 + interpolate(dy, cols, rows, u, v);
                int sum = 0;
                for (int j = -1; j <= 1; ++j) {
                    for (int i = -1; i <= 1; ++i) {
                        int px = clamp((int) ((cx + i * 0.14) * pitch), SIDE);
                        int py = clamp((int) ((cy + j * 0.14) * pitch), SIDE);
                        sum += gray[py * SIDE + px];
                    }
                }
                samples[y * size + x] = (sum + 4) / 9;
            }
        }
        return samples;
    }

    private static int clamp(int i, int length) {
        return Math.min(Math.max(i, 0), length - 1);
    }

    private static double interpolate(double[] a, int cols, int rows, double x, double y) {
        double left = Math.floor(x), top = Math.floor(y);
        int x0 = clamp((int) left, cols), x1 = clamp((int) left + 1, cols);
        int y0 = clamp((int) top, rows) * cols, y1 = clamp((int) top + 1, rows) * cols;
        double fx = x - left, fy = y - top;
        return (1 - fy) * ((1 - fx) * a[y0 + x0] + fx * a[y0 + x1])
                + fy * ((1 - fx) * a[y1 + x0] + fx * a[y1 + x1]);
    }
}
