package local.receiptlens;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;

import androidx.camera.core.ImageInfo;
import androidx.camera.core.ImageProxy;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class MatrixReaderTest {
    private static final byte[] SAMPLE = "OFFLINE-DEMO-1234567890".getBytes(StandardCharsets.US_ASCII);

    // A second library writes generic test symbols. No tax data or original app code is used.
    private static void draw(Bitmap target, BarcodeFormat type, byte[] data, int x, int y,
                             int dark, int light, boolean rotate) throws Exception {
        BitMatrix bits = new MultiFormatWriter().encode(
                new String(data, StandardCharsets.ISO_8859_1), type, 280, 280);
        for (int i = 0; i < bits.getWidth(); ++i) {
            for (int j = 0; j < bits.getHeight(); ++j) {
                int value = bits.get(i, j) ? dark : light;
                target.setPixel(x + (rotate ? j : i), y + (rotate ? bits.getWidth() - 1 - i : j),
                        Color.rgb(value, value, value));
            }
        }
    }

    private static Bitmap background(int gray) {
        Bitmap image = Bitmap.createBitmap(960, 620, Bitmap.Config.ARGB_8888);
        image.eraseColor(Color.rgb(gray, gray, gray));
        return image;
    }

    @Test public void preservesArbitraryBytes() throws Exception {
        byte[] bytes = {0, 1, 2, 29, 127, -128, -116, -89, -4, -1, 65, 0, 10};
        Bitmap image = background(255);
        draw(image, BarcodeFormat.DATA_MATRIX, bytes, 340, 170, 0, 255, false);
        assertArrayEquals(bytes, new MatrixReader().read(image));
    }

    @Test public void rotatedFaintAndOffCenter() throws Exception {
        Bitmap image = background(219);
        draw(image, BarcodeFormat.DATA_MATRIX, SAMPLE, 50, 50, 153, 219, true);
        assertArrayEquals(SAMPLE, new MatrixReader().read(image));
    }

    @Test public void inverted() throws Exception {
        Bitmap image = background(10);
        draw(image, BarcodeFormat.DATA_MATRIX, SAMPLE, 50, 50, 250, 10, false);
        assertArrayEquals(SAMPLE, new MatrixReader().read(image));
    }

    @Test public void blankAndQrOnlyIgnored() throws Exception {
        Bitmap image = background(255);
        MatrixReader reader = new MatrixReader();
        assertNull(reader.read(image));
        draw(image, BarcodeFormat.QR_CODE, SAMPLE, 340, 170, 0, 255, false);
        assertNull(reader.read(image));
    }

    @Test public void ignoresAdjacentQrAndRejectsTwoMatrices() throws Exception {
        Bitmap image = background(255);
        draw(image, BarcodeFormat.QR_CODE, SAMPLE, 60, 170, 0, 255, false);
        draw(image, BarcodeFormat.DATA_MATRIX, SAMPLE, 605, 160, 0, 255, false);
        assertArrayEquals(SAMPLE, new MatrixReader().read(image));
        draw(image, BarcodeFormat.DATA_MATRIX, new byte[]{65, 66, 67}, 60, 170, 0, 255, false);
        assertNull(new MatrixReader().read(image));
    }

    private static <T> T stub(Class<T> type, Map<String, Object> values) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type},
                (proxy, method, args) -> {
                    if (!values.containsKey(method.getName())) throw new AssertionError(method);
                    return values.get(method.getName());
                }));
    }

    // Exercise the same cropped and padded Y plane the CameraX path receives.
    static ImageProxy cameraFrame(Bitmap image, int rotation) {
        int width = image.getWidth(), height = image.getHeight();
        int stride = width + 64;
        Rect crop = new Rect(12, 8, 12 + width, 8 + height);
        ByteBuffer yPlane = ByteBuffer.allocateDirect(stride * (height + 16));
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                int rgb = row[x];
                int brightness = (77 * Color.red(rgb) + 150 * Color.green(rgb) + 29 * Color.blue(rgb)) >> 8;
                yPlane.put((y + crop.top) * stride + crop.left + x, (byte) brightness);
            }
        }
        ImageProxy.PlaneProxy plane = stub(ImageProxy.PlaneProxy.class,
                Map.of("getBuffer", yPlane, "getRowStride", stride));
        return stub(ImageProxy.class, Map.of(
                "getFormat", ImageFormat.YUV_420_888,
                "getPlanes", new ImageProxy.PlaneProxy[]{plane},
                "getCropRect", crop,
                "getImageInfo", stub(ImageInfo.class, Map.of("getRotationDegrees", rotation))));
    }

    @Test public void cameraBufferWithPaddedRowsAndRotation() throws Exception {
        int width = 1280, height = 720, stride = 1344;
        ByteBuffer yPlane = ByteBuffer.allocateDirect(stride * height);
        BitMatrix bits = new MultiFormatWriter().encode(new String(SAMPLE, StandardCharsets.US_ASCII),
                BarcodeFormat.DATA_MATRIX, 300, 300);
        for (int row = 0; row < height; row++) {
            for (int col = 0; col < width; col++) {
                int x = col - 155, y = row - 150;
                boolean dark = x >= 0 && y >= 0 && x < 300 && y < 300 && bits.get(x, y);
                yPlane.put(row * stride + col, (byte) (dark ? 35 : 214));
            }
        }
        ImageProxy.PlaneProxy plane = stub(ImageProxy.PlaneProxy.class,
                Map.of("getBuffer", yPlane, "getRowStride", stride));
        ImageProxy frame = stub(ImageProxy.class, Map.of(
                "getFormat", ImageFormat.YUV_420_888,
                "getPlanes", new ImageProxy.PlaneProxy[]{plane},
                "getCropRect", new Rect(0, 0, width, height),
                "getImageInfo", stub(ImageInfo.class, Map.of("getRotationDegrees", 90))));
        MatrixReader reader = new MatrixReader();
        ReadGate gate = new ReadGate();
        byte[] first = reader.read(frame);
        assertArrayEquals(SAMPLE, first);
        assertFalse(gate.accept(first, 1000));
        assertTrue(gate.accept(reader.read(frame), 1090));
    }

    private static byte[] binarySample(int count) {
        byte[] bytes = new byte[count];
        for (int i = 0; i < count; ++i) bytes[i] = (byte) (128 + (i * 37) % 127);
        return bytes;
    }

    // Displace actual printed cells by up to nearly one cell, with weaker
    // ink on one side. The independent writer determines the symbol size.
    private static Bitmap folded(byte[] data, boolean vertical, boolean damaged) throws Exception {
        BitMatrix bits = new MultiFormatWriter().encode(
                new String(data, StandardCharsets.ISO_8859_1), BarcodeFormat.DATA_MATRIX, 1, 1);
        int n = bits.getWidth();
        assertEquals(n, bits.getHeight());
        int pitch = 7, margin = 35, side = n * pitch + 2 * margin;
        int[] pixels = new int[side * side];
        Arrays.fill(pixels, Color.rgb(228, 228, 228));
        for (int row = 0; row < n * pitch; row++) {
            for (int col = 0; col < n * pitch; col++) {
                double x = (col + 0.5) / pitch, y = (row + 0.5) / pitch;
                double t = (vertical ? x : y) / n;
                double shift = 0.83 * Math.sin(2 * Math.PI * t);
                if (vertical) x += shift;
                else y += shift;
                if (damaged && x > 2 && x < n - 2 && y > 2 && y < n - 2) continue;
                int ink = (int) (163 - 130 * t);
                if (bits.get((int) x, (int) y))
                    pixels[(row + margin) * side + col + margin] = Color.rgb(ink, ink, ink);
            }
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888);
    }

    // Faint clock tracks defeat the normal locator. The solid L still gives
    // enough information to follow a crease across a shadowed print.
    private static void wrinkled(Bitmap image, int left, int top, byte[] data) throws Exception {
        BitMatrix bits = new MultiFormatWriter().encode(
                new String(data, StandardCharsets.ISO_8859_1), BarcodeFormat.DATA_MATRIX, 1, 1);
        int n = bits.getWidth(), pitch = 7, side = n * pitch;
        int[] pixels = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                double u = (x + 0.5) / side, v = (y + 0.5) / side;
                int col = (int) (n * u + 0.65 * Math.sin(Math.PI * u) * Math.sin(Math.PI * 2 * v));
                int row = (int) (n * v - 0.57 * Math.sin(Math.PI * v));
                int background = (int) (231 - 108 * u);
                boolean faint = (row == 0 && col > 3) || (col == n - 1 && row < n - 4);
                int brightness = !bits.get(col, row) ? background : faint ? background - 5 : background / 4;
                pixels[y * side + x] = Color.rgb(brightness, brightness, brightness);
            }
        }
        image.setPixels(pixels, 0, side, left, top, side, side);
    }

    @Test public void findsWrinkledCodeNextToLogoAndConfirmsCameraReads() throws Exception {
        Bitmap image = background(231);
        byte[] expected = binarySample(136);
        wrinkled(image, 80, 130, expected);
        // A second L with no data is not a second receipt.
        for (int y = 0; y < 140; y++)
            for (int x = 0; x < 140; x++)
                if (x < 14 || y >= 126) image.setPixel(600 + x, 130 + y, Color.BLACK);
        MatrixReader reader = new MatrixReader();
        assertArrayEquals(expected, reader.read(image));
        assertTrue(reader.wasCorrected());
        ImageProxy frame = cameraFrame(image, 90);
        ReadGate gate = new ReadGate();
        byte[] first = reader.read(frame);
        assertArrayEquals(expected, first);
        assertFalse(gate.accept(first, 100));
        assertTrue(gate.accept(reader.read(frame), 260));
        image.recycle();
    }

    @Test public void twoWrinkledReceiptsAreAmbiguous() throws Exception {
        Bitmap image = background(231);
        wrinkled(image, 45, 130, binarySample(136));
        wrinkled(image, 525, 130, binarySample(136));
        MatrixReader reader = new MatrixReader();
        assertNull(reader.read(image));
        assertNull(reader.read(cameraFrame(image, 270)));
        image.recycle();
    }

    @Test public void recoversFadedFoldsInBothDirections() throws Exception {
        for (int count : new int[]{75, 136}) {
            for (boolean vertical : new boolean[]{true, false}) {
                byte[] expected = binarySample(count);
                Bitmap image = folded(expected, vertical, false);
                MatrixReader scanner = new MatrixReader();
                String note = "bytes=" + count + " vertical=" + vertical;
                assertArrayEquals(note, expected, scanner.read(image));
                assertTrue(note, scanner.wasCorrected());
                image.recycle();
            }
        }
    }

    @Test public void recoversCameraFramesWithAllRotationsAndRespectsGate() throws Exception {
        byte[] expected = binarySample(136);
        Bitmap image = folded(expected, false, false);
        MatrixReader scanner = new MatrixReader();
        for (int rotation : new int[]{0, 90, 180, 270}) {
            ImageProxy frame = cameraFrame(image, rotation);
            ReadGate gate = new ReadGate();
            byte[] bytes = scanner.read(frame);
            assertArrayEquals("rotation " + rotation, expected, bytes);
            assertTrue(scanner.wasCorrected());
            assertFalse(gate.accept(bytes, 100));
            assertTrue(gate.accept(scanner.read(frame), 240));
        }
        image.recycle();
    }

    @Test public void missingDataIsRejectedAndOrdinaryScansRemainFast() throws Exception {
        MatrixReader scanner = new MatrixReader();
        byte[] data = binarySample(136);
        assertArrayEquals(data, scanner.read(folded(data, false, false)));
        assertNull(scanner.read(folded(data, false, true)));
        assertFalse(scanner.wasCorrected());
        Bitmap plain = background(255);
        draw(plain, BarcodeFormat.DATA_MATRIX, SAMPLE, 330, 170, 5, 255, false);
        assertArrayEquals(SAMPLE, scanner.read(plain));
        assertFalse(scanner.wasCorrected());
    }
}
