package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.FormatException;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera QR scanner for FluxShell pairing URIs. Uses the platform camera plus ZXing core. */
public final class FluxSyncScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    public interface Callback {
        void onScanned(String text);
        void onCancelled();
    }

    private static volatile Callback pendingCallback;
    private static final int REQUEST_CAMERA = 9173;

    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private Camera camera;
    private int previewWidth, previewHeight;
    private volatile boolean decoding;
    private long lastAttempt;
    private boolean resumed, surfaceReady, permissionRequested;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();

    static void launch(Activity activity, Callback callback) {
        pendingCallback = callback;
        activity.startActivity(new Intent(activity, FluxSyncScanActivity.class));
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0D0F);
        surfaceView = new SurfaceView(this);
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(20), dp(12), dp(12));
        TextView close = new TextView(this);
        close.setText("‹");
        close.setTextSize(30);
        close.setTextColor(0xFFE9F0ED);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(tr("Закрыть","Close"));
        close.setOnClickListener(v -> cancel());
        top.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = new TextView(this);
        title.setText(tr("Сканирование QR-кода","Scan QR code"));
        title.setTextSize(19);
        title.setTextColor(0xFFE9F0ED);
        title.setPadding(dp(8), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        setContentView(root);
        if (!permissionGranted() && Build.VERSION.SDK_INT >= 23) {
            permissionRequested = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String tr(String ru, String en) { return FluxSftpUi.tr(ru, en); }

    private boolean permissionGranted() {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CAMERA) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (resumed && surfaceReady) openCamera();
        } else {
            Toast.makeText(this, tr("Нужно разрешение камеры","Camera permission is required"), Toast.LENGTH_LONG).show();
            cancel();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (permissionGranted() && surfaceReady && camera == null) openCamera();
    }

    @Override protected void onPause() {
        resumed = false;
        releaseCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        releaseCamera();
        decoder.shutdownNow();
        super.onDestroy();
    }

    private void openCamera() {
        if (camera != null || surfaceHolder == null || !surfaceReady) return;
        try {
            int cameraId = 0;
            int count = Camera.getNumberOfCameras();
            for (int i = 0; i < count; i++) {
                Camera.CameraInfo info = new Camera.CameraInfo();
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { cameraId = i; break; }
            }
            camera = Camera.open(cameraId);
            Camera.Parameters params = camera.getParameters();
            List<Integer> formats = params.getSupportedPreviewFormats();
            if (formats != null && formats.contains(android.graphics.ImageFormat.NV21))
                params.setPreviewFormat(android.graphics.ImageFormat.NV21);
            Camera.Size chosen = null;
            List<Camera.Size> sizes = params.getSupportedPreviewSizes();
            if (sizes != null) {
                long best = Long.MAX_VALUE;
                for (Camera.Size size : sizes) {
                    if (size.width > 1600 || size.height > 1600) continue;
                    long area = (long) size.width * size.height;
                    long diff = Math.abs(area - 1280L * 720L);
                    if (diff < best) { best = diff; chosen = size; }
                }
            }
            if (chosen != null) {
                previewWidth = chosen.width;
                previewHeight = chosen.height;
                params.setPreviewSize(previewWidth, previewHeight);
            } else {
                previewWidth = params.getPreviewSize().width;
                previewHeight = params.getPreviewSize().height;
            }
            List<String> focus = params.getSupportedFocusModes();
            if (focus != null) {
                if (focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                else if (focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO))
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
            }
            camera.setParameters(params);
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(surfaceHolder);
            int bufferSize = previewWidth * previewHeight * 3 / 2;
            camera.addCallbackBuffer(new byte[bufferSize]);
            camera.setPreviewCallbackWithBuffer(this);
            camera.startPreview();
        } catch (Exception e) {
            releaseCamera();
            Toast.makeText(this, tr("Камера недоступна","Camera unavailable"), Toast.LENGTH_LONG).show();
            cancel();
        }
    }

    private void releaseCamera() {
        if (camera != null) {
            try { camera.setPreviewCallbackWithBuffer(null); } catch (Exception ignored) {}
            try { camera.stopPreview(); } catch (Exception ignored) {}
            try { camera.release(); } catch (Exception ignored) {}
            camera = null;
        }
        decoding = false;
    }

    @Override public void onPreviewFrame(byte[] data, Camera camera) {
        try {
            if (data == null || camera == null) return;
            if (decoding) return;
            long now = System.currentTimeMillis();
            if (now - lastAttempt < 250) return;
            lastAttempt = now;
            final int width = previewWidth, height = previewHeight;
            if (width <= 0 || height <= 0 || data.length < width * height) return;
            final byte[] luminance = Arrays.copyOf(data, width * height);
            decoding = true;
            decoder.execute(() -> decodeFrame(luminance, width, height));
        } finally {
            if (camera != null) {
                int size = previewWidth * previewHeight * 3 / 2;
                if (data != null && data.length >= size) camera.addCallbackBuffer(data);
            }
        }
    }

    private void decodeFrame(byte[] luminance, int width, int height) {
        try {
            String text = decode(luminance, width, height);
            if (text == null) {
                byte[] rotated = rotate90(luminance, width, height);
                text = decode(rotated, height, width);
            }
            if (text != null) {
                final String found = text;
                runOnUiThread(() -> complete(found));
            }
        } catch (Exception ignored) {
        } finally {
            decoding = false;
        }
    }

    private static String decode(byte[] luminance, int width, int height) {
        try {
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new QRCodeReader().decode(bitmap);
            String text = result.getText();
            if (text != null && FluxSyncCrypto.PairingQr.parse(text) != null) return text;
        } catch (NotFoundException | ChecksumException | FormatException ignored) {}
        return null;
    }

    private static byte[] rotate90(byte[] source, int width, int height) {
        byte[] out = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                out[x * height + (height - 1 - y)] = source[y * width + x];
            }
        }
        return out;
    }

    private void complete(String text) {
        if (isFinishing()) return;
        Callback cb = pendingCallback;
        pendingCallback = null;
        if (cb != null) cb.onScanned(text);
        finish();
    }

    private void cancel() {
        if (isFinishing()) return;
        Callback cb = pendingCallback;
        pendingCallback = null;
        if (cb != null) cb.onCancelled();
        finish();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (resumed && permissionGranted()) openCamera();
    }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        releaseCamera();
    }

    @Override public void onBackPressed() { cancel(); }
}
