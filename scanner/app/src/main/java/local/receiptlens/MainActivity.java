package local.receiptlens;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Size;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.lifecycle.ViewModelProvider;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.core.TorchState;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class MainActivity extends ComponentActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PreviewView preview;
    private View guide, controls;
    private Button light, photo, action;
    private Button[] zoom;
    private TextView title, help, center;
    private ProcessCameraProvider provider;
    private Camera camera;
    private ImageAnalysis analyzer;
    private ReadGate gate;
    private volatile int generation;
    private boolean cameraRequested;
    private boolean resumeCamera;
    private boolean waitingForSettings;
    private volatile boolean showFoldHint;
    private LensModel model;
    private AccountPanels panels;
    private AppLanguage language;
    private ReportCamera reportCamera;
    private final OnBackPressedCallback toScanner = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            if (panels.closePinForm()) return;
            select(model.tab == LensModel.Tab.IRREGULARITY ? model.beforeIncident : LensModel.Tab.SCAN);
        }
    };

    private final ActivityResultLauncher<String> reportPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (model.tab != LensModel.Tab.IRREGULARITY || model.account == null) return;
                if (granted) takeReportPhoto();
                else new AlertDialog.Builder(this).setTitle(R.string.permission)
                        .setMessage(R.string.incident_camera_permission)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.settings, (dialog, which) ->
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName())))).show();
            });

    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (model.tab != LensModel.Tab.SCAN || model.scan != null) return;
                if (granted) startCamera();
                else showPermission();
            });

    private final ActivityResultLauncher<Intent> picker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Uri uri = result.getData() == null ? null : result.getData().getData();
                if (result.getResultCode() == RESULT_OK && uri != null) {
                    model.clearScan();
                    panels.render();
                    readPhoto(uri);
                }
                else if (model.scan != null) panels.render();
                else if (permitted()) startCamera();
                else showPermission();
            });

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        language = AppLanguage.read(base);
        // Android's date picker formats its header using the process locale.
        Locale.setDefault(language.locale);
        Configuration override = new Configuration();
        override.setLocale(language.locale);
        applyOverrideConfiguration(override);
    }

    void chooseLanguage(AppLanguage choice) {
        choice.save(this);
        if (choice != language) recreate();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (view, insets) -> {
            Insets i = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(i.left, i.top, i.right, i.bottom);
            return insets;
        });
        preview = findViewById(R.id.preview);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        guide = findViewById(R.id.guide);
        controls = findViewById(R.id.controls);
        center = findViewById(R.id.center);
        title = findViewById(R.id.title);
        help = findViewById(R.id.help);
        light = findViewById(R.id.light);
        action = findViewById(R.id.action);
        photo = findViewById(R.id.photo);
        zoom = new Button[]{findViewById(R.id.z1), findViewById(R.id.z2), findViewById(R.id.z3)};
        for (int index = 0; index < zoom.length; ++index) {
            float ratio = index + 1;
            zoom[index].setOnClickListener(v -> {
                if (camera != null) camera.getCameraControl().setZoomRatio(ratio);
            });
        }
        light.setOnClickListener(v -> {
            if (camera != null) camera.getCameraControl().enableTorch(!light.isSelected());
        });
        preview.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                focus(event.getX(), event.getY());
                view.performClick();
            }
            return true;
        });
        model = new ViewModelProvider(this).get(LensModel.class);
        panels = new AccountPanels(this, model, language);
        getOnBackPressedDispatcher().addCallback(this, toScanner);
        photo.setOnClickListener(v -> anotherPhoto());
        model.changes.observe(this, ignored -> render());
        render();
        if (model.tab != LensModel.Tab.SCAN || model.scan != null) return;
        showPermission();
        if (permitted()) startCamera();
        else if (state == null) permission.launch(Manifest.permission.CAMERA);
    }

    private void render() {
        toScanner.setEnabled(model.tab != LensModel.Tab.SCAN);
        if (model.tab == LensModel.Tab.REPORTS) model.ensureReport();
        panels.render();
    }

    void select(LensModel.Tab tab) {
        if (model.tab == tab || model.busy == LensModel.Job.LOGOUT || model.busy == LensModel.Job.CHANGE_PIN) return;
        if (tab == LensModel.Tab.IRREGULARITY) model.beforeIncident = model.tab;
        if (tab != LensModel.Tab.PROFILE) model.loginForIncident = false;
        if (model.tab == LensModel.Tab.SCAN) stopCamera();
        model.tab = tab;
        render();
        if (tab == LensModel.Tab.SCAN && model.scan == null) startCamera();
    }

    void takeReportPhoto() {
        if (model.tab != LensModel.Tab.IRREGULARITY || model.account == null || model.busy != null
                || reportCamera != null) return;
        if (!permitted()) {
            reportPermission.launch(Manifest.permission.CAMERA);
            return;
        }
        Irregularity original = model.draft;
        UjpClient.Profile owner = model.account;
        reportCamera = new ReportCamera(this, worker, jpeg -> {
            reportCamera = null;
            if (jpeg != null && model.account == owner && model.tab == LensModel.Tab.IRREGULARITY
                    && model.draft == original && model.busy == null) {
                panels.attachIncidentPhoto(jpeg);
            }
        });
        reportCamera.show();
    }

    void rescan() {
        if (model.busy == LensModel.Job.SUBMIT) return;
        model.clearScan();
        render();
        startCamera();
    }

    void anotherPhoto() {
        if (model.busy == LensModel.Job.SUBMIT) return;
        stopCamera();
        try {
            picker.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                    .putExtra(Intent.EXTRA_LOCAL_ONLY, true));
        } catch (android.content.ActivityNotFoundException ex) {
            model.clearScan();
            render();
            message(R.string.read_error, R.string.photo_help);
        }
    }

    private boolean permitted() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermission() {
        message(R.string.permission, R.string.allow);
        boolean deny = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        action.setText(deny ? R.string.settings : R.string.camera);
        action.setOnClickListener(v -> {
            if (deny) {
                waitingForSettings = true;
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } else permission.launch(Manifest.permission.CAMERA);
        });
    }

    private void message(int heading, int detail) {
        stopCamera();
        center.setText("");
        title.setText(heading);
        help.setText(detail);
        photo.setEnabled(true);
        photo.setSelected(false);
        action.setVisibility(View.VISIBLE);
        action.setSelected(true);
        action.setText(R.string.camera);
        action.setOnClickListener(v -> startCamera());
    }

    private void startCamera() {
        if (!permitted()) {
            showPermission();
            return;
        }
        stopCamera();
        cameraRequested = true;
        showFoldHint = false;
        int session = generation;
        title.setText(R.string.scan);
        help.setText(R.string.aim);
        center.setText(R.string.wait);
        action.setVisibility(View.GONE);
        photo.setEnabled(true);
        photo.setSelected(true);
        var future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (session != generation) return;
            try {
                provider = future.get();
                bind(session);
            } catch (Exception ex) {
                message(R.string.unavailable, R.string.camera_failed);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bind(int session) {
        Preview visible = new Preview.Builder().build();
        preview.setVisibility(View.VISIBLE);
        visible.setSurfaceProvider(preview.getSurfaceProvider());
        ResolutionSelector resolution = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(new ResolutionStrategy(new Size(1920, 1080),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build();
        analyzer = new ImageAnalysis.Builder().setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
        ReadGate reads = new ReadGate();
        gate = reads;
        MatrixReader reader = new MatrixReader();
        analyzer.setAnalyzer(worker, frame -> analyze(frame, session, reader, reads));
        camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, visible, analyzer);
        camera.getCameraInfo().getTorchState().observe(this, value ->
                light.setSelected(value != null && value == TorchState.ON));
        light.setEnabled(camera.getCameraInfo().hasFlashUnit());
        camera.getCameraInfo().getZoomState().observe(this, this::showZoom);
        center.setText("");
        guide.setVisibility(View.VISIBLE);
        controls.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        help.postDelayed(() -> {
            if (generation == session && !showFoldHint) help.setText(R.string.retry);
        }, 6000);
    }

    private void showZoom(ZoomState state) {
        if (state == null) return;
        for (int i = 0; i < zoom.length; ++i) {
            zoom[i].setEnabled(i + 1 <= state.getMaxZoomRatio() && i + 1 >= state.getMinZoomRatio());
            zoom[i].setSelected(Math.abs(state.getZoomRatio() - (i + 1)) < 0.05);
        }
    }

    private void focus(float x, float y) {
        if (camera == null) return;
        MeteringPoint point = preview.getMeteringPointFactory().createPoint(x, y);
        camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(point)
                .setAutoCancelDuration(3, TimeUnit.SECONDS).build());
        guide.animate().cancel();
        guide.setAlpha(0.3f);
        guide.animate().alpha(1f).setDuration(400).start();
    }

    private void analyze(ImageProxy frame, int session, MatrixReader reader, ReadGate reads) {
        try {
            if (session != generation) return;
            byte[] bytes = reader.read(frame);
            if (bytes == null) {
                if (reader.needsClearerView() && !showFoldHint) {
                    runOnUiThread(() -> {
                        if (generation != session || showFoldHint) return;
                        showFoldHint = true;
                        help.setText(R.string.fold_hint);
                    });
                }
                return;
            }
            boolean match = reads.accept(bytes, SystemClock.elapsedRealtime());
            BarcodeContent receipt = match ? new BarcodeContent(bytes, true, reader.wasCorrected()) : null;
            Arrays.fill(bytes, (byte) 0);
            runOnUiThread(() -> {
                if (generation != session) return;
                if (match) success(receipt);
                else {
                    help.setText(R.string.steady);
                    help.postDelayed(() -> {
                        if (generation == session)
                            help.setText(showFoldHint ? R.string.fold_hint : R.string.aim);
                    }, 1500);
                }
            });
        } catch (RuntimeException ex) {
            runOnUiThread(() -> {
                if (session == generation) message(R.string.unavailable, R.string.camera_failed);
            });
        } finally {
            frame.close();
        }
    }

    private void readPhoto(Uri uri) {
        stopCamera();
        int session = generation;
        photo.setEnabled(false);
        action.setVisibility(View.GONE);
        center.setText(R.string.loading);
        title.setText(R.string.scan);
        help.setText("");
        worker.execute(() -> {
            Bitmap image = null;
            try {
                image = loadBitmap(uri);
                MatrixReader reader = new MatrixReader();
                byte[] bytes = reader.read(image);
                BarcodeContent receipt = bytes == null ? null : new BarcodeContent(bytes, false, reader.wasCorrected());
                if (bytes != null) Arrays.fill(bytes, (byte) 0);
                runOnUiThread(() -> {
                    if (session != generation) return;
                    if (receipt != null) success(receipt);
                    else if (reader.needsClearerView()) message(R.string.unreadable, R.string.fold_hint);
                    else message(R.string.no_code, R.string.photo_help);
                });
            } catch (IOException | RuntimeException ex) {
                runOnUiThread(() -> {
                    if (session == generation) message(R.string.read_error, R.string.photo_help);
                });
            } finally {
                if (image != null) image.recycle();
            }
        });
    }

    private Bitmap loadBitmap(Uri uri) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException();
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        int longest = Math.max(options.outWidth, options.outHeight);
        while (longest / options.inSampleSize > 3000) options.inSampleSize *= 2;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            Bitmap bitmap = BitmapFactory.decodeStream(stream, null, options);
            if (bitmap == null) throw new IOException();
            return bitmap;
        }
    }

    private void success(BarcodeContent receipt) {
        stopCamera();
        model.clearScan();
        model.scan = receipt;
        render();
    }

    private void stopCamera() {
        generation++;
        cameraRequested = false;
        resumeCamera = false;
        if (analyzer != null) analyzer.clearAnalyzer();
        if (camera != null) {
            camera.getCameraInfo().getTorchState().removeObservers(this);
            camera.getCameraInfo().getZoomState().removeObservers(this);
        }
        if (provider != null) provider.unbindAll();
        analyzer = null;
        camera = null;
        if (gate != null) worker.execute(gate::clear);
        gate = null;
        preview.setVisibility(View.INVISIBLE);
        guide.setVisibility(View.INVISIBLE);
        controls.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onStop() {
        if (cameraRequested) {
            stopCamera();
            resumeCamera = true;
        }
        super.onStop();
    }

    @Override protected void onStart() {
        super.onStart();
        if ((waitingForSettings || resumeCamera) && model.tab == LensModel.Tab.SCAN && model.scan == null) {
            waitingForSettings = false;
            startCamera();
        }
    }

    @Override protected void onDestroy() {
        if (reportCamera != null) reportCamera.dismiss();
        stopCamera();
        worker.shutdown();
        super.onDestroy();
    }
}
