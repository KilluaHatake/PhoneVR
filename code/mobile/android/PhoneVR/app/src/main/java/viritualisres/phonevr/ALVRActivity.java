/* (C)2023 */
package viritualisres.phonevr;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.BatteryManager;
import android.os.Build.VERSION;
import android.os.Build.VERSION_CODES;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import java.io.File;
import java.util.Objects;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class ALVRActivity extends AppCompatActivity
        implements PopupMenu.OnMenuItemClickListener, BatteryLevelListener {

    static {
        System.loadLibrary("native-lib-alvr");
    }

    private static final String TAG = ALVRActivity.class.getSimpleName() + "-Java";

    // Permission request codes
    private static final int PERMISSIONS_REQUEST_CODE = 2;

    private GLSurfaceView glView;
    private LinearLayout trackingGuideOverlay;
    private TextView trackingGuideTitleLeft;
    private TextView trackingGuideTitleRight;
    private TextView trackingGuideStatusLeft;
    private TextView trackingGuideStatusRight;
    private View trackingGuideCardLeft;
    private View trackingGuideCardRight;
    private final Handler calibHandler = new Handler(Looper.getMainLooper());
    private boolean calibAutoDismissScheduled = false;
    private boolean gyroBiasSavedThisSession = false;
    private boolean arcoreEnabled = false;
    private boolean seatedMode = false;
    private int calibCountdownSec = 0;

    private final Runnable calibCountdownRunnable =
            new Runnable() {
                @Override
                public void run() {
                    if (trackingGuideOverlay == null
                            || trackingGuideOverlay.getVisibility() != View.VISIBLE) {
                        return;
                    }
                    if (calibCountdownSec > 0) {
                        String text =
                                "Place phone in headset...\nStarting in "
                                        + calibCountdownSec
                                        + "s\nVol +/- or tap to skip";
                        trackingGuideStatusLeft.setText(text);
                        trackingGuideStatusRight.setText(text);
                        calibCountdownSec--;
                        calibHandler.postDelayed(this, 1000);
                    } else {
                        setCalibrationActiveNative(true);
                        calibHandler.post(calibPollRunnable);
                    }
                }
            };

    private final Runnable calibPollRunnable =
            new Runnable() {
                @Override
                public void run() {
                    if (trackingGuideOverlay == null
                            || trackingGuideOverlay.getVisibility() != View.VISIBLE) {
                        return;
                    }
                    float[] s = getCalibrationStatusNative();
                    if (s != null && s.length >= 12) {
                        boolean biasReady = s[0] > 0.5f;
                        boolean arEnabled = s[1] > 0.5f;
                        boolean arTracking = s[2] > 0.5f;
                        float yawSpan = s[3];
                        boolean lookedDown = s[4] > 0.5f;
                        boolean lookedUp = s[5] > 0.5f;
                        boolean floorFound = s[6] > 0.5f;
                        int surfaces = (int) s[7];
                        float area = s[8];

                        if (biasReady && !gyroBiasSavedThisSession) {
                            gyroBiasSavedThisSession = true;
                            getSharedPreferences(SettingsActivity.PREFS, MODE_PRIVATE)
                                    .edit()
                                    .putBoolean("gyro_bias_saved", true)
                                    .putFloat("gyro_bias_x", s[9])
                                    .putFloat("gyro_bias_y", s[10])
                                    .putFloat("gyro_bias_z", s[11])
                                    .apply();
                        }

                        boolean allDone;
                        String text;
                        if (seatedMode) {
                            boolean yawDone = yawSpan >= 60f;
                            boolean nodDone = lookedDown && lookedUp;
                            allDone = biasReady && (!arEnabled || arTracking) && yawDone && nodDone;
                            text =
                                    (biasReady ? "[✓]" : "[ ]")
                                            + " Hold still briefly (gyro bias)\n"
                                            + (arEnabled
                                                    ? (arTracking ? "[✓]" : "[ ]")
                                                            + " ARCore lock (move head gently)\n"
                                                    : "[✓] ARCore disabled (3DoF mode)\n")
                                            + (yawDone ? "[✓]" : "[ ]")
                                            + String.format(
                                                    " Look left & right (%.0f / 60 deg)\n", yawSpan)
                                            + (nodDone ? "[✓]" : "[ ]")
                                            + " Nod up & down\n"
                                            + (allDone
                                                    ? "Done! Closing..."
                                                    : "Vol +/- or tap to close");
                        } else {
                            boolean yawDone = yawSpan >= 90f;
                            boolean floorDone = lookedDown && (!arEnabled || floorFound);
                            allDone =
                                    biasReady
                                            && (!arEnabled || arTracking)
                                            && yawDone
                                            && floorDone
                                            && lookedUp;
                            text =
                                    (biasReady ? "[✓]" : "[ ]")
                                            + " Hold still briefly (gyro bias)\n"
                                            + (arEnabled
                                                    ? (arTracking ? "[✓]" : "[ ]")
                                                            + " ARCore lock (move slowly, good"
                                                            + " light)\n"
                                                    : "[✓] ARCore disabled (3DoF mode)\n")
                                            + (yawDone ? "[✓]" : "[ ]")
                                            + String.format(
                                                    " Look left & right (%.0f / 90 deg)\n", yawSpan)
                                            + (floorDone ? "[✓]" : "[ ]")
                                            + (arEnabled
                                                    ? String.format(
                                                            " Look down at floor (%d surfaces,"
                                                                    + " %.1f m²)\n",
                                                            surfaces, area)
                                                    : " Look down at floor\n")
                                            + (lookedUp ? "[✓]" : "[ ]")
                                            + " Look up at ceiling\n"
                                            + (allDone
                                                    ? "Done! Closing..."
                                                    : "Vol +/- or tap to close");
                        }
                        trackingGuideStatusLeft.setText(text);
                        trackingGuideStatusRight.setText(text);

                        if (allDone && !calibAutoDismissScheduled) {
                            calibAutoDismissScheduled = true;
                            calibHandler.postDelayed(ALVRActivity.this::stopCalibrationGuide, 1500);
                            return;
                        }
                    }
                    calibHandler.postDelayed(this, 250);
                }
            };

    private final BatteryMonitor bMonitor = new BatteryMonitor(this);

    public static class BatteryMonitor extends BroadcastReceiver {
        private final BatteryLevelListener listener;

        public BatteryMonitor(BatteryLevelListener listener) {
            this.listener = listener;
        }

        public void startMonitoring(Context context) {
            // Register BroadcastReceiver to monitor battery level changes
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            context.registerReceiver(this, filter);
        }

        public void stopMonitoring(Context context) {
            // Unregister the BroadcastReceiver
            context.unregisterReceiver(this);
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            if (Objects.equals(intent.getAction(), Intent.ACTION_BATTERY_CHANGED)) {
                // Get the current battery level and scale
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);

                // Calculate the battery percentage as a float value between 0 and 1
                float batteryPercentage = (float) level / scale;

                // Get the charging state
                int chargingState = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
                boolean isCharging =
                        chargingState == BatteryManager.BATTERY_PLUGGED_AC
                                || chargingState == BatteryManager.BATTERY_PLUGGED_USB
                                || chargingState == BatteryManager.BATTERY_PLUGGED_WIRELESS;

                // Notify the listener with the current battery percentage and charging state
                if (listener != null) {
                    listener.onBatteryLevelChanged(batteryPercentage, isCharging);
                }
            }
        }
    }

    @Override
    public void onCreate(Bundle savedInstance) {
        super.onCreate(savedInstance);
        Log.d(TAG, "onCreate ALVRActivity");

        // Render into the display cutout area so the stereo center is physically centered.
        if (VERSION.SDK_INT >= VERSION_CODES.P) {
            WindowManager.LayoutParams cutoutLayout = getWindow().getAttributes();
            cutoutLayout.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(cutoutLayout);
        }

        Display display = getWindowManager().getDefaultDisplay();
        DisplayMetrics displayMetrics = new DisplayMetrics();
        display.getRealMetrics(displayMetrics);
        int width = displayMetrics.widthPixels;
        int height = displayMetrics.heightPixels;

        // Collect all supported refresh rates so ALVR can negotiate a matching fixed rate.
        float[] refreshRates = getSupportedRefreshRates(display);
        Log.i(TAG, "Current refresh rate: " + display.getRefreshRate());

        // Options chosen on the Settings screen (InitActivity -> Settings).
        SharedPreferences appSettings = getSharedPreferences(SettingsActivity.PREFS, MODE_PRIVATE);
        boolean enableARCore =
                appSettings.getBoolean(
                        SettingsActivity.KEY_ARCORE_ENABLED,
                        SettingsActivity.DEFAULT_ARCORE_ENABLED);
        Log.i(TAG, "ARCore enabled in settings: " + enableARCore);
        // Never start ARCore when it is known to be missing on this phone, even if the setting was
        // saved as on (e.g. on another phone via backup, or before ARCore was uninstalled).
        if (enableARCore
                && SettingsActivity.isArCoreKnownMissing(SettingsActivity.checkArCore(this))) {
            enableARCore = false;
            Log.i(TAG, "ARCore is not available on this phone; using rotation-only tracking");
        }

        initializeNative(width, height, refreshRates, enableARCore);
        File extDir = getExternalFilesDir(null);
        if (extDir != null) {
            setDiagDirNative(extDir.getAbsolutePath());
        }
        if (appSettings.getBoolean("gyro_bias_saved", false)) {
            setSavedGyroBiasNative(
                    appSettings.getFloat("gyro_bias_x", 0f),
                    appSettings.getFloat("gyro_bias_y", 0f),
                    appSettings.getFloat("gyro_bias_z", 0f));
        }
        this.arcoreEnabled = enableARCore;
        setDisplayRotationNative(display.getRotation());
        setPassthroughNative(
                appSettings.getFloat(
                        SettingsActivity.KEY_PASSTHROUGH_ZOOM,
                        SettingsActivity.DEFAULT_PASSTHROUGH_ZOOM),
                appSettings.getFloat(
                        SettingsActivity.KEY_PASSTHROUGH_SHIFT,
                        SettingsActivity.DEFAULT_PASSTHROUGH_SHIFT));
        setStreamFovScaleNative(
                appSettings.getFloat(
                        SettingsActivity.KEY_FOV_SCALE, SettingsActivity.DEFAULT_FOV_SCALE));
        setFloorModeNative(
                appSettings.getInt(
                        SettingsActivity.KEY_FLOOR_MODE, SettingsActivity.DEFAULT_FLOOR_MODE));
        this.seatedMode =
                appSettings.getBoolean(
                        SettingsActivity.KEY_SEATED_MODE, SettingsActivity.DEFAULT_SEATED_MODE);
        setSeatedModeNative(this.seatedMode);
        setUpscalingNative(
                appSettings.getBoolean(
                        SettingsActivity.KEY_UPSCALING_ENABLED,
                        SettingsActivity.DEFAULT_UPSCALING_ENABLED));
        boolean lowLatencyDecoder =
                appSettings.getBoolean(
                        SettingsActivity.KEY_LOW_LATENCY_DECODER,
                        SettingsActivity.DEFAULT_LOW_LATENCY_DECODER);
        // Android's standard "low-latency" decoder key only exists from Android 11 (API 30).
        setLowLatencyDecoderNative(
                lowLatencyDecoder, lowLatencyDecoder && VERSION.SDK_INT >= VERSION_CODES.R);

        setContentView(R.layout.activity_vr);
        glView = findViewById(R.id.surface_view);
        glView.setEGLContextClientVersion(3);
        Renderer renderer = new Renderer();
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);

        setImmersiveSticky();
        View decorView = getWindow().getDecorView();
        decorView.setOnSystemUiVisibilityChangeListener(
                (visibility) -> {
                    if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                        setImmersiveSticky();
                    }
                });

        // Forces screen to max brightness.
        // get setting max_brightness boolean and set brightness to max if required
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        if (prefs.getBoolean("max_brightness", true)) {
            WindowManager.LayoutParams layout = getWindow().getAttributes();
            layout.screenBrightness = 1.f;
            getWindow().setAttributes(layout);
        }

        // Prevents screen from dimming/locking.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        trackingGuideOverlay = findViewById(R.id.tracking_guide_overlay);
        trackingGuideTitleLeft = findViewById(R.id.tracking_guide_title_left);
        trackingGuideTitleRight = findViewById(R.id.tracking_guide_title_right);
        String guideTitle = this.seatedMode ? "Seated Calibration" : "Standing Calibration";
        trackingGuideTitleLeft.setText(guideTitle);
        trackingGuideTitleRight.setText(guideTitle);
        trackingGuideStatusLeft = findViewById(R.id.tracking_guide_status_left);
        trackingGuideStatusRight = findViewById(R.id.tracking_guide_status_right);
        trackingGuideCardLeft = findViewById(R.id.tracking_guide_card_left);
        trackingGuideCardRight = findViewById(R.id.tracking_guide_card_right);
        trackingGuideCardLeft.setOnClickListener(v -> stopCalibrationGuide());
        trackingGuideCardRight.setOnClickListener(v -> stopCalibrationGuide());
        if (this.arcoreEnabled && !appSettings.getBoolean("tracking_calibrated", false)) {
            startCalibrationGuide();
        }
    }

    @Override
    public void onBatteryLevelChanged(float batteryPercentage, boolean isPlugged) {
        sendBatteryLevel(batteryPercentage, isPlugged);
        Log.d(TAG, "Battery level changed: " + batteryPercentage + ", isPlugged in? :" + isPlugged);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(TAG, "Pausing ALVR Activity");
        calibHandler.removeCallbacksAndMessages(null);
        glView.onPause();
        pauseNative();
        bMonitor.stopMonitoring(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, "Resuming ALVR Activity");

        if (VERSION.SDK_INT < VERSION_CODES.Q && !isReadExternalStorageEnabled()) {
            final String[] permissions = new String[] {Manifest.permission.READ_EXTERNAL_STORAGE};
            ActivityCompat.requestPermissions(this, permissions, PERMISSIONS_REQUEST_CODE);

            return;
        }

        resumeNative();
        glView.onResume();
        bMonitor.startMonitoring(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "Destroying ALVR Activity");
        calibHandler.removeCallbacksAndMessages(null);
        destroyNative();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            setImmersiveSticky();
        }
    }

    private class Renderer implements GLSurfaceView.Renderer {
        @Override
        public void onSurfaceCreated(GL10 gl10, EGLConfig eglConfig) {
            surfaceCreatedNative();
        }

        @Override
        public void onSurfaceChanged(GL10 gl10, int width, int height) {
            setScreenResolutionNative(width, height);
        }

        @Override
        public void onDrawFrame(GL10 gl10) {
            renderNative();
        }
    }

    // Called from activity_vr.xml
    public void closeSample(View view) {
        Log.d(TAG, "Leaving VR sample");
        finish();
    }

    // Called from activity_vr.xml
    public void showSettings(View view) {
        PopupMenu popup = new PopupMenu(this, view);
        MenuInflater inflater = popup.getMenuInflater();
        inflater.inflate(R.menu.settings_menu, popup.getMenu());

        MenuItem toggleBrightness = popup.getMenu().findItem(R.id.max_brightness_toggle);
        // get setting max_brightness boolean from settings
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        boolean isChecked = prefs.getBoolean("max_brightness", true);
        toggleBrightness.setChecked(isChecked);

        popup.setOnMenuItemClickListener(this);
        popup.show();
    }

    private void startCalibrationGuide() {
        if (trackingGuideOverlay == null) {
            return;
        }
        calibAutoDismissScheduled = false;
        calibHandler.removeCallbacksAndMessages(null);
        calibCountdownSec = 10;
        trackingGuideOverlay.setVisibility(View.VISIBLE);
        calibHandler.post(calibCountdownRunnable);
    }

    private void stopCalibrationGuide() {
        calibHandler.removeCallbacksAndMessages(null);
        calibAutoDismissScheduled = false;
        calibCountdownSec = 0;
        if (trackingGuideOverlay != null) {
            trackingGuideOverlay.setVisibility(View.GONE);
        }
        getSharedPreferences(SettingsActivity.PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean("tracking_calibrated", true)
                .apply();
        setCalibrationActiveNative(false);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (trackingGuideOverlay != null
                && trackingGuideOverlay.getVisibility() == View.VISIBLE
                && (keyCode == KeyEvent.KEYCODE_VOLUME_UP
                        || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            stopCalibrationGuide();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.switch_viewer) {
            switchViewerNative();
            return true;
        } else if (item.getItemId() == R.id.calibrate_tracking) {
            startCalibrationGuide();
            return true;
        } else if (item.getItemId() == R.id.switch_server) {
            // remove alvr_server prefs
            SharedPreferences.Editor editor = getSharedPreferences("prefs", MODE_PRIVATE).edit();
            editor.remove("alvr_server");
            editor.apply();

            // start InitActivity and clear back history
            Intent intent = new Intent(this, InitActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(intent);
        } else if (item.getItemId() == R.id.max_brightness_toggle) {
            // Save app setting boolean max_brightness == true
            item.setChecked(!item.isChecked());
            SharedPreferences.Editor editor = getSharedPreferences("settings", MODE_PRIVATE).edit();
            editor.putBoolean("max_brightness", item.isChecked());
            editor.apply();
            return true;
        }
        return false;
    }

    private boolean isReadExternalStorageEnabled() {
        return ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (VERSION.SDK_INT < VERSION_CODES.Q && !isReadExternalStorageEnabled()) {
            Toast.makeText(this, R.string.read_storage_permission, Toast.LENGTH_LONG).show();
            if (!ActivityCompat.shouldShowRequestPermissionRationale(
                    this, Manifest.permission.READ_EXTERNAL_STORAGE)) {
                // Permission denied with checking "Do not ask again". Note that in Android R
                // "Do not ask again" is not available anymore.
                Intent intent = new Intent();
                intent.setAction(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(intent);
            }
            finish();
        }
    }

    private void setImmersiveSticky() {
        getWindow()
                .getDecorView()
                .setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private float[] getSupportedRefreshRates(Display display) {
        if (VERSION.SDK_INT >= VERSION_CODES.M) {
            Display.Mode[] modes = display.getSupportedModes();
            if (modes != null && modes.length > 0) {
                java.util.ArrayList<Float> rates = new java.util.ArrayList<>();
                for (Display.Mode mode : modes) {
                    float rate = mode.getRefreshRate();
                    boolean exists = false;
                    for (float existing : rates) {
                        if (Math.abs(existing - rate) < 0.5f) {
                            exists = true;
                            break;
                        }
                    }
                    if (!exists) {
                        rates.add(rate);
                    }
                }
                if (!rates.isEmpty()) {
                    float[] result = new float[rates.size()];
                    for (int i = 0; i < rates.size(); i++) {
                        result[i] = rates.get(i);
                    }
                    return result;
                }
            }
        }
        return new float[] {display.getRefreshRate()};
    }

    public void setPreferredRefreshRate(float targetFps) {
        runOnUiThread(
                () -> {
                    WindowManager.LayoutParams layout = getWindow().getAttributes();
                    layout.preferredRefreshRate = targetFps;
                    if (VERSION.SDK_INT >= VERSION_CODES.M) {
                        Display display = getWindowManager().getDefaultDisplay();
                        Display.Mode current = display.getMode();
                        Display.Mode bestMode = null;
                        float bestDiff = 2.0f;
                        for (Display.Mode mode : display.getSupportedModes()) {
                            if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                                    && mode.getPhysicalHeight() == current.getPhysicalHeight()) {
                                float diff = Math.abs(mode.getRefreshRate() - targetFps);
                                if (diff < bestDiff) {
                                    bestDiff = diff;
                                    bestMode = mode;
                                }
                            }
                        }
                        if (bestMode != null) {
                            layout.preferredDisplayModeId = bestMode.getModeId();
                        }
                    }
                    getWindow().setAttributes(layout);
                });
    }

    private native void initializeNative(
            int screenWidth, int screenHeight, float[] screenRefreshRates, boolean enableARCore);

    private native void setStreamFovScaleNative(float scale);

    private native void setDisplayRotationNative(int rotation);

    private native void setPassthroughNative(float zoom, float shiftDown);

    private native void setFloorModeNative(int mode);

    private native void setSeatedModeNative(boolean enabled);

    private native void setUpscalingNative(boolean enabled);

    private native void setLowLatencyDecoderNative(boolean qcomKey, boolean androidKey);

    private native void destroyNative();

    private native void resumeNative();

    private native void pauseNative();

    private native void surfaceCreatedNative();

    private native void setScreenResolutionNative(int width, int height);

    private native void renderNative();

    private native void switchViewerNative();

    private native void sendBatteryLevel(float level, boolean plugged);

    private native void setDiagDirNative(String dirPath);

    private native void setSavedGyroBiasNative(float bx, float by, float bz);

    private native void setCalibrationActiveNative(boolean active);

    private native float[] getCalibrationStatusNative();
}
