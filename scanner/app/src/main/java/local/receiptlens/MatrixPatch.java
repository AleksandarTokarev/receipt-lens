package local.receiptlens;

import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;
import zxingcpp.BarcodeReader.Position;

/** Copy only the located region, and put the four corners into canonical order. */
final class MatrixPatch {
    private final Point[] corners;
    private final Rect bounds;

    private static Point[] points(Position position) {
        return new Point[]{position.getTopLeft(), position.getTopRight(),
                position.getBottomRight(), position.getBottomLeft()};
    }

    private MatrixPatch(Point[] corners, Rect crop, int rotation) {
        this.corners = corners;
        bounds = new Rect(crop.right, crop.bottom, crop.left, crop.top);
        for (int i = 0; i < corners.length; i++) {
            Point p = corners[i];
            // The native reader returns points in its rotated, cropped view.
            Point src = switch (rotation) {
                case 90 -> new Point(p.y, crop.height() - p.x);
                case 180 -> new Point(crop.width() - p.x, crop.height() - p.y);
                case 270 -> new Point(crop.width() - p.y, p.x);
                default -> new Point(p);
            };
            src.offset(crop.left, crop.top);
            corners[i] = src;
            bounds.left = Math.min(bounds.left, src.x);
            bounds.right = Math.max(bounds.right, src.x + 1);
            bounds.top = Math.min(bounds.top, src.y);
            bounds.bottom = Math.max(bounds.bottom, src.y + 1);
        }
        if (!bounds.intersect(crop)) bounds.setEmpty();
        for (Point p : corners) p.offset(-bounds.left, -bounds.top);
    }

    static boolean square(Position position) {
        return square(points(position));
    }

    private static boolean square(Point[] corners) {
        double shortest = Double.MAX_VALUE, longest = 0;
        for (int i = 0; i < 4; ++i) {
            Point p = corners[i], q = corners[(i + 1) % 4];
            double length = Math.hypot(p.x - q.x, p.y - q.y);
            shortest = Math.min(shortest, length);
            longest = Math.max(longest, length);
        }
        return shortest >= 45 && longest < shortest * 1.5;
    }

    private boolean usable() {
        return bounds.width() >= 2 && bounds.height() >= 2 && square(corners);
    }

    static int[] from(Bitmap image, Position position) {
        return from(image, points(position));
    }

    static byte luminance(int c) {
        return (byte) ((77 * ((c >> 16) & 255) + 150 * ((c >> 8) & 255) + 29 * (c & 255)) >> 8);
    }

    static int[] from(Bitmap image, Point[] corners) {
        MatrixPatch patch = new MatrixPatch(corners, new Rect(0, 0, image.getWidth(), image.getHeight()), 0);
        if (!patch.usable()) return null;
        Rect r = patch.bounds;
        int width = r.width();
        int[] row = new int[width];
        byte[] luma = new byte[width * r.height()];
        for (int y = 0; y < r.height(); ++y) {
            image.getPixels(row, 0, width, r.left, r.top + y, width, 1);
            for (int x = 0; x < width; ++x) luma[y * width + x] = luminance(row[x]);
        }
        return patch.normalize(luma);
    }

    static int[] from(ImageProxy frame, Position position) {
        return from(frame, points(position), frame.getImageInfo().getRotationDegrees());
    }

    static int[] from(ImageProxy frame, Point[] corners, int rotation) {
        MatrixPatch patch = new MatrixPatch(corners, frame.getCropRect(), rotation);
        if (!patch.usable()) return null;
        Rect r = patch.bounds;
        ImageProxy.PlaneProxy plane = frame.getPlanes()[0];
        // The Y plane of CameraX YUV_420_888 has one byte per pixel and may have row padding.
        ByteBuffer source = plane.getBuffer().duplicate();
        int stride = plane.getRowStride(), width = r.width();
        if ((long) (r.bottom - 1) * stride + r.right > source.limit()) return null;
        byte[] luma = new byte[width * r.height()];
        for (int y = 0; y < r.height(); ++y) {
            source.position((r.top + y) * stride + r.left);
            source.get(luma, y * width, width);
        }
        return patch.normalize(luma);
    }

    private int[] normalize(byte[] luma) {
        int side = GridRecovery.SIDE, width = bounds.width(), height = bounds.height();
        int[] gray = new int[side * side];
        Point tl = corners[0], tr = corners[1], br = corners[2], bl = corners[3];
        for (int y = 0; y < side; ++y) {
            double v = (y + 0.5) / side;
            double left = tl.x + v * (bl.x - tl.x), right = tr.x + v * (br.x - tr.x);
            double top = tl.y + v * (bl.y - tl.y), bottom = tr.y + v * (br.y - tr.y);
            for (int x = 0; x < side; ++x) {
                double u = (x + 0.5) / side;
                double sx = Math.max(0, Math.min(width - 1, left + u * (right - left)));
                double sy = Math.max(0, Math.min(height - 1, top + u * (bottom - top)));
                int ix = Math.min((int) sx, width - 2), iy = Math.min((int) sy, height - 2);
                double fx = sx - ix, fy = sy - iy;
                int i = iy * width + ix;
                double a = (1 - fx) * (luma[i] & 255) + fx * (luma[i + 1] & 255);
                double b = (1 - fx) * (luma[i + width] & 255) + fx * (luma[i + width + 1] & 255);
                gray[y * side + x] = (int) ((1 - fy) * a + fy * b + 0.5);
            }
        }
        return gray;
    }
}
