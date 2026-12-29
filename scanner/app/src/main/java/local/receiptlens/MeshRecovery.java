package local.receiptlens;

import static local.receiptlens.GridRecovery.SIDE;

/** Follow the local pitch of a wrinkled symbol from its two solid edges. */
final class MeshRecovery {
    // The corner of a connected ink region falls just inside the printed edge.
    private static final double EDGE_OFFSET = -0.15;
    private final int[] gray;
    private final int n;
    private final double pitch;

    MeshRecovery(int[] gray, int size) {
        this.gray = gray;
        n = size;
        pitch = (double) SIDE / n;
    }

    byte[] recover(GridRecovery.Decoder decoder, double[] cos, double[] sin) {
        double[] ax = new double[n * n], bx = new double[n * n];
        double[] ay = new double[n * n], by = new double[n * n];
        for (int y = 0; y < SIDE; ++y) {
            for (int x = 0; x < SIDE; ++x) {
                int k = y * SIDE + x, i = (y * n / SIDE) * n + x * n / SIDE;
                int gx = x == 0 ? 0 : Math.abs(gray[k] - gray[k - 1]);
                int gy = y == 0 ? 0 : Math.abs(gray[k] - gray[k - SIDE]);
                ax[i] += gx * cos[x];
                bx[i] += gx * sin[x];
                ay[i] += gy * cos[y];
                by[i] += gy * sin[y];
            }
        }

        for (double sigma : new double[]{2, 1.6}) {
            double[] dx = offsets(ax, bx, sigma), dy = offsets(ay, by, sigma);
            // Follow the left edge upwards and the top edge to the right first.
            // This also tracks the skew of the estimated top-right corner.
            for (int y = n - 1; y >= 0; --y) {
                for (int x = 0; x < n; ++x) {
                    int i = y * n + x;
                    double previous = x > 0 ? dx[i - 1] : y < n - 1 ? dx[i + n] : EDGE_OFFSET;
                    dx[i] += Math.rint(previous - dx[i]);
                }
            }
            for (int i = 0; i < n * n; ++i) {
                double previous = i >= n ? dy[i - n] : i > 0 ? dy[i - 1] : EDGE_OFFSET;
                dy[i] += Math.rint(previous - dy[i]);
            }
            // A slight inward offset avoids faded leading edges on thermal print.
            for (double shift : new double[]{0.08, 0}) {
                int[] values = contrast(sample(dx, dy, shift));
                if (values == null) continue;
                for (int threshold : new int[]{140, 115, 128, 108, 158}) {
                    int[] grid = checkFinder(values, threshold);
                    if (grid == null) continue;
                    byte[] data = decoder.decode(grid, n, threshold);
                    if (data != null) return data;
                }
            }
        }
        return null;
    }

    private double[] offsets(double[] a, double[] b, double sigma) {
        int radius = (int) Math.ceil(3 * sigma);
        double[] kernel = new double[radius + 1];
        for (int i = 0; i <= radius; ++i) kernel[i] = Math.exp(-i * i / (2 * sigma * sigma));
        double[] x = smooth(a, kernel), y = smooth(b, kernel);
        for (int i = 0; i < x.length; ++i) x[i] = Math.atan2(y[i], x[i]) / (2 * Math.PI);
        return x;
    }

    private double[] smooth(double[] input, double[] kernel) {
        // Two one-dimensional passes. Transposing each pass keeps reads contiguous.
        for (int pass = 0; pass < 2; ++pass) {
            double[] output = new double[input.length];
            for (int y = 0; y < n; ++y) {
                for (int x = 0; x < n; ++x) {
                    int first = Math.max(0, x - kernel.length + 1), end = Math.min(n, x + kernel.length);
                    double sum = 0;
                    for (int j = first; j < end; ++j)
                        sum += input[y * n + j] * kernel[Math.abs(j - x)];
                    output[x * n + y] = sum;
                }
            }
            input = output;
        }
        return input;
    }

    private int[] sample(double[] dx, double[] dy, double shift) {
        int[] cells = new int[n * n];
        for (int i = 0; i < cells.length; ++i) {
            double x = (i % n + 0.5 + dx[i]) * pitch - 0.5;
            double y = (i / n + 0.5 + dy[i] + shift) * pitch - 0.5;
            x = Math.max(1, Math.min(SIDE - 3, x));
            y = Math.max(1, Math.min(SIDE - 3, y));
            int pos = (int) y * SIDE + (int) x;
            double fx = x - (int) x, fy = y - (int) y, sum = 0;
            for (int row = -1; row <= 1; ++row) {
                for (int col = -1; col <= 1; ++col) {
                    int k = pos + row * SIDE + col;
                    sum += (1 - fy) * ((1 - fx) * gray[k] + fx * gray[k + 1])
                            + fy * ((1 - fx) * gray[k + SIDE] + fx * gray[k + SIDE + 1]);
                }
            }
            cells[i] = (int) Math.round(sum / 9);
        }
        return cells;
    }

    private int[] contrast(int[] samples) {
        int[] values = new int[samples.length];
        int visible = 0;
        for (int i = 0; i < samples.length; ++i) {
            int x = i % n, y = i / n, lo = 255, hi = 0;
            for (int row = Math.max(0, y - 1); row <= Math.min(n - 1, y + 1); ++row) {
                for (int col = Math.max(0, x - 1); col <= Math.min(n - 1, x + 1); ++col) {
                    int v = samples[row * n + col];
                    lo = Math.min(lo, v);
                    hi = Math.max(hi, v);
                }
            }
            if (hi - lo >= 24) ++visible;
            values[i] = hi - lo < 12 ? samples[i] : (samples[i] - lo) * 255 / (hi - lo);
        }
        return visible > samples.length * 0.7 ? values : null;
    }

    private int[] checkFinder(int[] values, int threshold) {
        int region = n / (n <= 52 ? 2 : 4);
        int checked = 0, errors = 0;
        int[] grid = values.clone();
        for (int y = 0; y < n; ++y) {
            for (int x = 0; x < n; ++x) {
                int u = x % region, v = y % region;
                if (u != 0 && u != region - 1 && v != 0 && v != region - 1) continue;
                boolean dark = u == 0 || v == region - 1 || (v == 0 && x % 2 == 0)
                        || (u == region - 1 && y % 2 == 1);
                int i = y * n + x;
                ++checked;
                if ((values[i] < threshold) != dark) ++errors;
                // The pure reader locates a symbol again. Give it a clean outer
                // finder only. No data or error-correction module is replaced.
                if (x == 0 || y == 0 || x == n - 1 || y == n - 1) grid[i] = dark ? 0 : 255;
            }
        }
        return errors * 5 <= checked ? grid : null;
    }
}
