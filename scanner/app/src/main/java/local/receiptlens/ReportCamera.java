package local.receiptlens;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Uses the rear camera separately from receipt scanning. Nothing is written to the gallery. */
final class ReportCamera {
    private static final int LONG_EDGE = 1600;
    private final MainActivity host;
    private final Executor worker;
    private final AlertDialog dialog;
    private final PreviewView view;
    private final TextView status;
    private final Preview preview = new Preview.Builder().build();
    private final ImageCapture capture = new ImageCapture.Builder()
            .setResolutionSelector(new ResolutionSelector.Builder().setResolutionStrategy(
                    new ResolutionStrategy(new Size(LONG_EDGE, 1200),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .build();
    private ProcessCameraProvider provider;
    private Button shutter;
    private byte[] result;

    ReportCamera(MainActivity host, Executor worker, Consumer<byte[]> finished) {
        this.host = host;
        this.worker = worker;
        FrameLayout frame = new FrameLayout(host);
        frame.setBackgroundColor(0xff091217);
        view = new PreviewView(host);
        view.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        view.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        view.setContentDescription(host.getString(R.string.focus));
        int height = (int) (host.getResources().getDisplayMetrics().heightPixels * .59f);
        frame.addView(view, FrameLayout.LayoutParams.MATCH_PARENT, height);
        status = new TextView(host);
        status.setText(R.string.wait);
        status.setTextColor(0xfff7fcfd);
        status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(0xb0091217);
        frame.addView(status, FrameLayout.LayoutParams.MATCH_PARENT, height);
        dialog = new AlertDialog.Builder(host).setView(frame)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.incident_take, null).create();
        dialog.setOnDismissListener(d -> {
            view.getPreviewStreamState().removeObservers(host);
            if (provider != null) provider.unbind(preview, capture);
            finished.accept(result);
        });
    }

    void show() {
        dialog.show();
        shutter = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        shutter.setEnabled(false);
        shutter.setOnClickListener(v -> take());
        var future = ProcessCameraProvider.getInstance(host);
        future.addListener(() -> {
            if (!dialog.isShowing()) return;
            try {
                provider = future.get();
                preview.setSurfaceProvider(view.getSurfaceProvider());
                Camera camera = provider.bindToLifecycle(host, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture);
                view.setOnTouchListener((v, event) -> {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        var point = view.getMeteringPointFactory().createPoint(event.getX(), event.getY());
                        camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(point).build());
                        v.performClick();
                    }
                    return true;
                });
                view.getPreviewStreamState().observe(host, state -> {
                    if (dialog.isShowing() && state == PreviewView.StreamState.STREAMING) {
                        status.setVisibility(View.GONE);
                        shutter.setEnabled(true);
                        view.getPreviewStreamState().removeObservers(host);
                    }
                });
            } catch (Exception e) {
                failed();
            }
        }, ContextCompat.getMainExecutor(host));
    }

    private void take() {
        shutter.setEnabled(false);
        status.setText(R.string.incident_processing);
        status.setVisibility(View.VISIBLE);
        capture.takePicture(worker, new ImageCapture.OnImageCapturedCallback() {
            @Override public void onCaptureSuccess(ImageProxy image) {
                try (image) {
                    Bitmap pixels = image.toBitmap();
                    byte[] jpeg;
                    try {
                        jpeg = encode(pixels, image.getImageInfo().getRotationDegrees());
                    } finally {
                        pixels.recycle();
                    }
                    host.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        result = jpeg;
                        dismiss();
                    });
                } catch (RuntimeException e) {
                    host.runOnUiThread(ReportCamera.this::failed);
                }
            }

            @Override public void onError(ImageCaptureException error) {
                host.runOnUiThread(ReportCamera.this::failed);
            }
        });
    }

    static byte[] encode(Bitmap pixels, int rotation) {
        // Rotate the pixels before re-encoding so the receiver needs no EXIF metadata.
        float scale = Math.min(1f, (float) LONG_EDGE / Math.max(pixels.getWidth(), pixels.getHeight()));
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postRotate(rotation);
        Bitmap image = Bitmap.createBitmap(pixels, 0, 0, pixels.getWidth(), pixels.getHeight(), matrix, true);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.JPEG, 50, output)) throw new IllegalStateException();
            return output.toByteArray();
        } finally {
            if (image != pixels) image.recycle();
        }
    }

    private void failed() {
        if (!dialog.isShowing()) return;
        shutter.setEnabled(false);
        status.setText(R.string.incident_camera_error);
        status.setVisibility(View.VISIBLE);
    }

    void dismiss() {
        dialog.dismiss();
    }
}
