package local.receiptlens;

import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fallback for a damaged clock track. Look for connected ink on the two
 * solid sides of the L, without requiring the fourth corner to be visible.
 * Work on a subsampled image, then return corners in original crop coordinates.
 */
final class MatrixLocator {
    private int width, height, step;
    private int[] work = new int[0];
    private byte[] gray = new byte[0], ink = new byte[0];

    private void prepare(int w, int h) {
        step = Math.max(1, Math.round(Math.max(w, h) / 750f));
        width = (w + step - 1) / step;
        height = (h + step - 1) / step;
        if (gray.length < width * height) {
            gray = new byte[width * height];
            ink = new byte[gray.length];
        }
        if (work.length < (width + 1) * (height + 1))
            work = new int[(width + 1) * (height + 1)];
    }

    List<Point[]> find(Bitmap image) {
        prepare(image.getWidth(), image.getHeight());
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < height; ++y) {
            image.getPixels(row, 0, row.length, 0, y * step, row.length, 1);
            for (int x = 0; x < width; ++x)
                gray[y * width + x] = MatrixPatch.luminance(row[x * step]);
        }
        return locate();
    }

    List<Point[]> find(ImageProxy frame) {
        Rect r = frame.getCropRect();
        ImageProxy.PlaneProxy plane = frame.getPlanes()[0];
        ByteBuffer source = plane.getBuffer().duplicate();
        int stride = plane.getRowStride();
        if ((long) (r.bottom - 1) * stride + r.right > source.limit()) return Collections.emptyList();
        prepare(r.width(), r.height());
        byte[] row = new byte[r.width()];
        for (int y = 0; y < height; ++y) {
            source.position((r.top + y * step) * stride + r.left);
            source.get(row);
            for (int x = 0; x < width; ++x) gray[y * width + x] = row[x * step];
        }
        return locate();
    }

    // Local paper brightness varies sharply near creases and shadows.
    private void threshold() {
        int stride = width + 1;
        java.util.Arrays.fill(work, 0, stride, 0);
        for (int y = 0; y < height; ++y) {
            int sum = 0, i = (y + 1) * stride;
            work[i] = 0;
            for (int x = 0; x < width; ++x) {
                sum += gray[y * width + x] & 255;
                ++i;
                work[i] = sum + work[i - stride];
            }
        }
        for (int y = 0; y < height; ++y) {
            int y0 = Math.max(0, y - 9), y1 = Math.min(height, y + 10);
            int top = y0 * stride, bottom = y1 * stride;
            for (int x = 0; x < width; ++x) {
                int x0 = Math.max(0, x - 9), x1 = Math.min(width, x + 10);
                int sum = work[bottom + x1] - work[bottom + x0] - work[top + x1] + work[top + x0];
                int i = y * width + x;
                ink[i] = (byte) (((gray[i] & 255) + 12) * (x1 - x0) * (y1 - y0) < sum ? 1 : 0);
            }
        }
    }

    private List<Point[]> locate() {
        threshold();
        List<Point[]> found = new ArrayList<>();
        // Reuse the integral image buffer for the flood-fill queue.
        for (int start = 0; start < width * height; ++start) {
            if (ink[start] != 1) continue;
            int left = width, top = height, right = 0, bottom = 0;
            int count = 1;
            long sx = 0, sy = 0;
            ink[start] = 2;
            work[0] = start;
            for (int i = 0; i < count; ++i) {
                int x = work[i] % width, y = work[i] / width;
                sx += x;
                sy += y;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
                for (int row = Math.max(0, y - 1); row <= Math.min(height - 1, y + 1); ++row) {
                    int last = row * width + Math.min(width - 1, x + 1);
                    for (int j = row * width + Math.max(0, x - 1); j <= last; ++j) {
                        if (ink[j] == 1) {
                            ink[j] = 2;
                            work[count++] = j;
                        }
                    }
                }
            }
            int w = right - left + 1, h = bottom - top + 1;
            // A tilted L without the opposite corner can have a rectangular bounding box.
            if (Math.min(w, h) < 60 || Math.max(w, h) > 1.9 * Math.min(w, h)
                    || count < w * h * 0.08 || count > w * h * 0.8) continue;
            Point[] corners = outline(count, (double) sx / count, (double) sy / count);
            if (corners == null) continue;
            // Logos can have two solid sides too. Check their grid before
            // treating them as another code, but bound work on cluttered pages.
            if (found.size() == 4) return Collections.emptyList();
            found.add(corners);
        }
        return found;
    }

    private Point farthest(int count, double x, double y) {
        double max = -1;
        int best = 0;
        for (int i = 0; i < count; ++i) {
            double dx = work[i] % width - x, dy = work[i] / width - y;
            double distance = dx * dx + dy * dy;
            if (distance > max) {
                best = work[i];
                max = distance;
            }
        }
        return new Point(best % width, best / width);
    }

    private Point[] outline(int count, double cx, double cy) {
        Point a = farthest(count, cx, cy);
        Point c = farthest(count, a.x, a.y);
        int lo = 0, hi = 0, left = 0, right = 0;
        for (int i = 0; i < count; ++i) {
            int x = work[i] % width - a.x, y = work[i] / width - a.y;
            int cross = x * (c.y - a.y) - y * (c.x - a.x);
            if (cross > hi) { hi = cross; right = work[i]; }
            if (cross < lo) { lo = cross; left = work[i]; }
        }
        if (hi == 0 || lo == 0) return null;
        Point[] p = {a, new Point(right % width, right / width), c, new Point(left % width, left / width)};
        int best = -1, score = 0;
        for (int i = 0; i < 4; ++i) {
            Point origin = p[i], up = p[(i + 1) % 4], across = p[(i + 3) % 4];
            int ux = up.x - origin.x, uy = up.y - origin.y;
            int vx = across.x - origin.x, vy = across.y - origin.y;
            double u = Math.hypot(ux, uy), v = Math.hypot(vx, vy);
            if (Math.min(u, v) < 48 || Math.max(u, v) > 1.25 * Math.min(u, v)
                    || Math.abs(ux * vx + uy * vy) > 0.24 * u * v) continue;
            int support = edge(origin, up, across) + edge(origin, across, up);
            if (support >= 83 && support > score) { score = support; best = i; }
        }
        if (best < 0) return null;
        Point bl = p[best], tl = p[(best + 1) % 4], br = p[(best + 3) % 4];
        Point tr = new Point(tl.x + br.x - bl.x, tl.y + br.y - bl.y);
        if (tr.x < 0 || tr.y < 0 || tr.x >= width || tr.y >= height) return null;
        Point[] corners = {tl, tr, br, bl};
        for (Point pt : corners) { pt.x *= step; pt.y *= step; }
        return corners;
    }

    private int edge(Point start, Point end, Point inside) {
        int best = 0;
        for (int shift = 0; shift <= 2; ++shift) {
            int count = 0;
            for (int i = 0; i < 64; ++i) {
                float t = (i + 0.5f) / 64;
                int x = Math.round(start.x + t * (end.x - start.x) + shift * (inside.x - start.x) / 128f);
                int y = Math.round(start.y + t * (end.y - start.y) + shift * (inside.y - start.y) / 128f);
                if (x >= 0 && y >= 0 && x < width && y < height && ink[y * width + x] != 0) ++count;
            }
            best = Math.max(best, count);
        }
        return best;
    }
}
