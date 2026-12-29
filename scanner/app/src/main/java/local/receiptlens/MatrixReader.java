package local.receiptlens;

import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import zxingcpp.BarcodeReader;

/** No character conversion. A decoded symbol is not proof of a valid receipt. */
final class MatrixReader {
    private final BarcodeReader reader = new BarcodeReader();
    private final BarcodeReader gridReader = new BarcodeReader();
    private final MatrixLocator locator = new MatrixLocator();
    private int frames;
    private int nextSearch;
    enum Correction { NONE, FAILED, RECOVERED }
    private Correction correction = Correction.NONE;

    MatrixReader() {
        BarcodeReader.Options options = reader.getOptions();
        options.setFormats(Collections.singleton(BarcodeReader.Format.DATA_MATRIX));
        options.setTryRotate(true);
        options.setTryInvert(true);
        options.setTryDownscale(true);
        options.setMaxNumberOfSymbols(4);
        // Keep the four corners on decode failure. Never accept a failed payload.
        options.setReturnErrors(true);
        gridReader.getOptions().setFormats(Collections.singleton(BarcodeReader.Format.DATA_MATRIX));
        gridReader.getOptions().setPure(true);
        gridReader.getOptions().setBinarizer(BarcodeReader.Binarizer.FIXED_THRESHOLD);
    }

    boolean wasCorrected() { return correction == Correction.RECOVERED; }
    boolean needsClearerView() { return correction == Correction.FAILED; }

    byte[] read(ImageProxy frame) {
        correction = Correction.NONE;
        // Periodically run a more expensive pass. CameraX discards stale frames.
        boolean thorough = ++frames % 4 == 0;
        reader.getOptions().setTryHarder(thorough);
        reader.getOptions().setTryDenoise(thorough);
        List<BarcodeReader.Result> hits = distinct(reader.read(frame));
        if (!hits.isEmpty()) {
            if (!recoverable(hits)) return single(hits);
            byte[] data = recover(MatrixPatch.from(frame, hits.get(0).getPosition()));
            if (data != null) return data;
        }
        // Throttle full-frame searches on misses. After a successful search,
        // let the very next frame confirm the receipt through the normal gate.
        if (frames < nextSearch) return null;
        nextSearch = frames + 3;
        byte[] data = recoverMesh(locator.find(frame), points -> MatrixPatch.from(frame, points, 0));
        if (data != null) nextSearch = frames + 1;
        return data;
    }

    byte[] read(Bitmap bitmap) {
        correction = Correction.NONE;
        reader.getOptions().setTryHarder(true);
        reader.getOptions().setTryDenoise(true);
        Rect area = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
        List<BarcodeReader.Result> hits = distinct(reader.read(bitmap, area, 0));
        if (!hits.isEmpty() && !recoverable(hits)) return single(hits);
        if (!hits.isEmpty()) {
            byte[] result = recover(MatrixPatch.from(bitmap, hits.get(0).getPosition()));
            if (result != null) return result;
        }
        try {
            reader.getOptions().setBinarizer(BarcodeReader.Binarizer.GLOBAL_HISTOGRAM);
            hits = distinct(reader.read(bitmap, area, 0));
        } finally {
            reader.getOptions().setBinarizer(BarcodeReader.Binarizer.LOCAL_AVERAGE);
        }
        if (recoverable(hits)) {
            byte[] data = recover(MatrixPatch.from(bitmap, hits.get(0).getPosition()));
            if (data != null) return data;
        } else if (!hits.isEmpty()) {
            correction = Correction.NONE;
            return single(hits);
        }
        return recoverMesh(locator.find(bitmap), points -> MatrixPatch.from(bitmap, points));
    }

    // Different native passes may return both a checksum failure and a valid
    // read at the same four corners. Keep rejecting distinct physical codes.
    private static List<BarcodeReader.Result> distinct(List<BarcodeReader.Result> hits) {
        if (hits.size() < 2) return hits;
        // A tilted photo can produce a spurious, nearly flat outline where
        // the paper and background meet. Never discard a successful decode.
        hits = new ArrayList<>(hits);
        hits.removeIf(hit -> hit.getError() != null && !MatrixPatch.square(hit.getPosition()));
        if (hits.size() < 2) return hits;
        BarcodeReader.Result best = hits.get(0);
        BarcodeReader.Position a = best.getPosition();
        double tolerance = distance(a.getTopLeft(), a.getBottomRight()) * 0.07;
        for (int i = 1; i < hits.size(); ++i) {
            BarcodeReader.Result hit = hits.get(i);
            BarcodeReader.Position b = hit.getPosition();
            if (distance(a.getTopLeft(), b.getTopLeft()) > tolerance
                    || distance(a.getTopRight(), b.getTopRight()) > tolerance
                    || distance(a.getBottomLeft(), b.getBottomLeft()) > tolerance
                    || distance(a.getBottomRight(), b.getBottomRight()) > tolerance) return hits;
            if (hit.getError() == null) {
                if (best.getError() == null && !Arrays.equals(best.getBytes(), hit.getBytes())) return hits;
                best = hit;
            }
        }
        return Collections.singletonList(best);
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    private static boolean recoverable(List<BarcodeReader.Result> hits) {
        return hits.size() == 1 && hits.get(0).getFormat() == BarcodeReader.Format.DATA_MATRIX
                && hits.get(0).getError() != null;
    }

    private byte[] recover(int[] patch) {
        byte[] bytes = patch == null ? null : new GridRecovery(patch).recover(this::decodeGrid);
        correction = bytes == null ? Correction.FAILED : Correction.RECOVERED;
        return bytes;
    }

    private byte[] recoverMesh(List<Point[]> candidates, Function<Point[], int[]> normalize) {
        byte[] found = null;
        for (Point[] corners : candidates) {
            int[] patch = normalize.apply(corners);
            if (patch == null) continue;
            byte[] data = new GridRecovery(patch).recoverMesh(this::decodeGrid);
            if (data == null) continue;
            if (found != null) return null;
            found = data;
        }
        if (found != null) correction = Correction.RECOVERED;
        return found;
    }

    // Both recovery paths use the regular Data Matrix decoder and its error checks.
    private byte[] decodeGrid(int[] cells, int size, int threshold) {
        int[] pixels = new int[cells.length];
        for (int i = 0; i < cells.length; ++i)
            pixels[i] = cells[i] < threshold ? 0xff000000 : 0xffffffff;
        Bitmap image = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
        try {
            return single(gridReader.read(image, new Rect(0, 0, size, size), 0));
        } finally {
            image.recycle();
        }
    }

    private static byte[] single(List<BarcodeReader.Result> hits) {
        if (hits.size() != 1) return null;
        BarcodeReader.Result hit = hits.get(0);
        if (hit.getFormat() != BarcodeReader.Format.DATA_MATRIX || hit.getError() != null)
            return null;
        byte[] data = hit.getBytes();
        return data == null || data.length == 0 ? null : data;
    }
}
