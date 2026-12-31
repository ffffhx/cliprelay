package com.limelight;


import com.limelight.binding.PlatformBinding;
import com.limelight.binding.audio.AndroidAudioRenderer;
import com.limelight.binding.input.ControllerHandler;
import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.binding.input.capture.InputCaptureManager;
import com.limelight.binding.input.capture.InputCaptureProvider;
import com.limelight.binding.input.touch.AbsoluteTouchContext;
import com.limelight.binding.input.touch.RelativeTouchContext;
import com.limelight.binding.input.touch.PhoneTouchContext;
import com.limelight.preferences.TouchMode;
import com.limelight.binding.input.driver.UsbDriverService;
import com.limelight.binding.input.evdev.EvdevListener;
import com.limelight.binding.input.touch.TouchContext;
import com.limelight.binding.input.virtual_controller.VirtualController;
import com.limelight.binding.video.CrashListener;
import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.binding.video.PerfOverlayListener;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.NvConnectionListener;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.input.ControllerPacket;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.GameGestures;
import com.limelight.ui.StreamView;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.SpinnerDialog;
import com.limelight.utils.UiHelper;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Rational;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.View.OnGenericMotionListener;
import android.view.View.OnSystemUiVisibilityChangeListener;
import android.view.View.OnTouchListener;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Locale;


public class Game extends Activity implements SurfaceHolder.Callback,
        OnGenericMotionListener, OnTouchListener, NvConnectionListener, EvdevListener,
        OnSystemUiVisibilityChangeListener, GameGestures, StreamView.InputCallbacks,
        PerfOverlayListener, UsbDriverService.UsbDriverStateListener, View.OnKeyListener {
    private int lastButtonState = 0;

    // Mouse emulation uses two fingers; phone touch tracks all contacts separately.
    private final TouchContext[] touchContextMap = new TouchContext[2];
    private PhoneTouchContext phoneTouch;
    private com.limelight.binding.input.touch.DesktopNavigationTouch desktopNavigationTouch;
    private com.limelight.ui.RemoteDesktops remoteDesktops;
    private com.limelight.binding.input.touch.ModifierClickState modifierClick;
    private TouchMode touchMode;
    private TouchMode touchModeBeforeGamePointer;
    private com.limelight.binding.input.AutoKeyboardMonitor autoKeyboard;
    private com.limelight.ui.RemoteDisplays remoteDisplays;
    private com.limelight.ui.RemoteBitrate remoteBitrate;
    private com.limelight.ui.RemoteClipboard remoteClipboard;
    private com.limelight.ui.RemotePrivacy remotePrivacy;
    private boolean liveBitratePending;
    private boolean autoKeyboardShown;
    private boolean virtualKeyboardBack;
    private volatile boolean imageTransfer;
    private com.limelight.ui.ImagePasteRequest imagePaste = new com.limelight.ui.ImagePasteRequest();
    private boolean imageResumeReady;
    private com.limelight.ui.VoiceInputController voiceInput;
    private boolean returningToComputers;
    private boolean resumeInputAfterPip;
    private static final int IMAGE_TRANSFER = 701;
    private com.limelight.binding.input.ApplicationMonitor applicationMonitor;
    private long threeFingerDownTime = 0;

    private static final int REFERENCE_HORIZ_RES = 1280;
    private static final int REFERENCE_VERT_RES = 720;

    private static final int STYLUS_DOWN_DEAD_ZONE_DELAY = 100;
    private static final int STYLUS_DOWN_DEAD_ZONE_RADIUS = 20;

    private static final int STYLUS_UP_DEAD_ZONE_DELAY = 150;
    private static final int STYLUS_UP_DEAD_ZONE_RADIUS = 50;

    private static final int THREE_FINGER_TAP_THRESHOLD = 300;

    private ControllerHandler controllerHandler;
    private KeyboardTranslator keyboardTranslator;
    private VirtualController virtualController;
    private com.limelight.ui.DesktopToolbar.Controller desktopToolbar;

    private PreferenceConfiguration prefConfig;
    private com.limelight.nvstream.AdaptiveBitrateController adaptiveBitrate;
    private com.limelight.nvstream.CellularDataPolicy dataPolicy;
    private com.limelight.nvstream.StreamNetworkMonitor streamNetworkMonitor;
    private com.limelight.nvstream.CellularDataPolicy.NetworkType streamNetworkType;
    private int streamBitrateKbps;
    private int streamTargetFps;
    private final com.limelight.ui.StreamInfoDialog streamInfo = new com.limelight.ui.StreamInfoDialog();
    private volatile boolean networkRouteChanged, networkInputPaused;
    private volatile boolean nativeStreamTerminated;
    private boolean networkBudgetNotice, continuityWatching, recoveryFailurePending;
    private long streamNetworkHandle;
    private final com.limelight.nvstream.StreamContinuity continuity = new com.limelight.nvstream.StreamContinuity();
    private com.limelight.nvstream.StreamContinuity.RecoveryBudget recoveryBudget = new com.limelight.nvstream.StreamContinuity.RecoveryBudget();
    private final Runnable continuityMonitor = this::checkStreamContinuity;
    private final Runnable applyNetworkBudget = this::applyNetworkBudgetNow;

    private void applyNetworkBudgetNow() {
        if (connected && !bitrateRestarting && !imageTransfer &&
                currentBitrate() != streamBitrateKbps && !liveBitratePending) {
            adjustBitrate(currentBitrate());
        }
    }
    private final Handler bitrateHandler = new Handler(android.os.Looper.getMainLooper());
    private volatile boolean bitrateRestarting;
    private boolean bitrateRestartReady, activityResumed, rateWasAdjusted;

    /** Retain policy/cooldowns and controls only, never Activity or connection objects. */
    private static final class RetainedStreamState {
        com.limelight.nvstream.AdaptiveBitrateController policy;
        com.limelight.nvstream.StreamContinuity.RecoveryBudget recoveryBudget;
        com.limelight.ui.ImagePasteRequest imagePaste;
        boolean gameMode, expanded, adjusting, networkBudgetNotice;
        TouchMode touchMode;
    }

    private final Runnable bitrateMonitor = new Runnable() {
        @Override public void run() {
            if (!connected || adaptiveBitrate == null || bitrateRestarting || liveBitratePending || isFinishing()) return;
            if (networkInputPaused) {
                adaptiveBitrate.resetObservation();
                bitrateHandler.postDelayed(this, 1_000);
                return;
            }
            if (activityResumed && hasWindowFocus() && !isInPictureInPictureMode()) {
                int target = adaptiveBitrate.observe(decoderRenderer.getNetworkSample(), SystemClock.uptimeMillis());
                if (target > 0) {
                    adjustBitrate(target);
                    return;
                }
            } else {
                adaptiveBitrate.resetObservation();
            }
            bitrateHandler.postDelayed(this, 1_000);
        }
    };
    private SharedPreferences tombstonePrefs;

    private NvConnection conn;
    private SpinnerDialog spinner;
    private boolean displayedFailureDialog = false;
    private boolean connecting = false;
    private boolean connected = false;
    private boolean autoEnterPip = false;
    private boolean surfaceCreated = false;
    private boolean attemptedConnection = false;
    private int suppressPipRefCount = 0;
    private String pcName;
    private String appName;
    private NvApp app;
    private float desiredRefreshRate;

    private InputCaptureProvider inputCaptureProvider;
    private int modifierFlags = 0;
    private boolean grabbedInput = true;
    private boolean cursorVisible = false;
    private boolean waitingForAllModifiersUp = false;
    private int specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    private StreamView streamView;
    private long lastAbsTouchUpTime = 0;
    private long lastAbsTouchDownTime = 0;
    private float lastAbsTouchUpX, lastAbsTouchUpY;
    private float lastAbsTouchDownX, lastAbsTouchDownY;

    private boolean isHidingOverlays;
    private TextView notificationOverlayView;
    private int requestedNotificationOverlayVisibility = View.GONE;
    private TextView performanceOverlayView;

    private MediaCodecDecoderRenderer decoderRenderer;
    private boolean reportedCrash;

    private WifiManager.WifiLock highPerfWifiLock;
    private WifiManager.WifiLock lowLatencyWifiLock;

    private boolean connectedToUsbDriverService = false;
    private ServiceConnection usbDriverServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName componentName, IBinder iBinder) {
            UsbDriverService.UsbDriverBinder binder = (UsbDriverService.UsbDriverBinder) iBinder;
            binder.setListener(controllerHandler);
            binder.setStateListener(Game.this);
            binder.start();
            connectedToUsbDriverService = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName componentName) {
            connectedToUsbDriverService = false;
        }
    };

    public static final String EXTRA_HOST = "Host";
    public static final String EXTRA_PORT = "Port";
    public static final String EXTRA_HTTPS_PORT = "HttpsPort";
    public static final String EXTRA_APP_NAME = "AppName";
    public static final String EXTRA_APP_ID = "AppId";
    public static final String EXTRA_DIRECT_DESKTOP = "DirectDesktop";
    public static final String EXTRA_UNIQUEID = "UniqueId";
    public static final String EXTRA_PC_UUID = "UUID";
    public static final String EXTRA_PC_NAME = "PcName";
    public static final String EXTRA_APP_HDR = "HDR";
    public static final String EXTRA_SERVER_CERT = "ServerCert";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        UiHelper.setLocale(this);

        // We don't want a title bar
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        // Full-screen
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        // If we're going to use immersive mode, we want to have
        // the entire screen
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);

        // Listen for UI visibility events
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(this);

        // Change volume button behavior
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        // Inflate the content
        setContentView(R.layout.activity_game);

        // Start the spinner
        spinner = SpinnerDialog.displayDialog(this, getResources().getString(R.string.conn_establishing_title),
                getResources().getString(R.string.conn_establishing_msg), true);

        // Read the stream preferences
        prefConfig = PreferenceConfiguration.readPreferences(this);
        RetainedStreamState retained = (RetainedStreamState) getLastNonConfigurationInstance();
        if (retained != null && retained.recoveryBudget != null) recoveryBudget = retained.recoveryBudget;
        if (retained != null && retained.imagePaste != null) imagePaste = retained.imagePaste;
        dataPolicy = com.limelight.nvstream.CellularDataPolicy.forStream(prefConfig.bitrate,
                PreferenceConfiguration.getDefaultBitrate(prefConfig.width + "x" + prefConfig.height,
                        Integer.toString(prefConfig.fps)), prefConfig.adaptiveBitrate, prefConfig.cellularDataSaver);
        streamNetworkMonitor = new com.limelight.nvstream.StreamNetworkMonitor(this, this::onStreamNetworkChanged);
        streamNetworkType = streamNetworkMonitor.snapshot();
        streamNetworkHandle = streamNetworkMonitor.snapshotHandle();
        dataPolicy.update(streamNetworkType);
        if (prefConfig.adaptiveBitrate) {
            adaptiveBitrate = retained != null && retained.policy != null &&
                    retained.policy.getCeilingKbps() == dataPolicy.getCeilingKbps() ? retained.policy :
                    new com.limelight.nvstream.AdaptiveBitrateController(
                            dataPolicy.getInitialBitrateKbps(), dataPolicy.getCeilingKbps(), prefConfig.height);
        }
        rateWasAdjusted = retained != null && retained.adjusting;
        networkBudgetNotice = retained != null && retained.networkBudgetNotice;
        streamNetworkMonitor.start(bitrateHandler);
        if (rateWasAdjusted && spinner != null) {
            spinner.setMessage(getString(R.string.adaptive_bitrate_reconnecting, currentBitrate() / 1000.0));
        }
        tombstonePrefs = Game.this.getSharedPreferences("DecoderTombstone", 0);

        // Enter landscape unless we're on a square screen
        setPreferredOrientationForCurrentDisplay();

        if (prefConfig.stretchVideo || shouldIgnoreInsetsForResolution(prefConfig.width, prefConfig.height)) {
            // Allow the activity to layout under notches if the fill-screen option
            // was turned on by the user or it's a full-screen native resolution
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }

        // Listen for non-touch events on the game surface
        streamView = findViewById(R.id.surfaceView);
        streamView.setOnGenericMotionListener(this);
        streamView.setOnKeyListener(this);
        streamView.setInputCallbacks(this);

        // Listen for touch events on the background touch view to enable trackpad mode
        // to work on areas outside of the StreamView itself. We use a separate View
        // for this rather than just handling it at the Activity level, because that
        // allows proper touch splitting, which the OSC relies upon.
        View backgroundTouchView = findViewById(R.id.backgroundTouchView);
        backgroundTouchView.setOnTouchListener(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Request unbuffered input event dispatching for all input classes we handle here.
            // Without this, input events are buffered to be delivered in lock-step with VBlank,
            // artificially increasing input latency while streaming.
            streamView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
            backgroundTouchView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
        }

        notificationOverlayView = findViewById(R.id.notificationOverlay);

        performanceOverlayView = findViewById(R.id.performanceOverlay);

        inputCaptureProvider = InputCaptureManager.getInputCaptureProvider(this, this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            streamView.setOnCapturedPointerListener(new View.OnCapturedPointerListener() {
                @Override
                public boolean onCapturedPointer(View view, MotionEvent motionEvent) {
                    return handleMotionEvent(view, motionEvent);
                }
            });
        }

        // Warn the user if they're on a metered connection
        ConnectivityManager connMgr = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connMgr.isActiveNetworkMetered()) {
            displayTransientMessage(getResources().getString(R.string.conn_metered));
        }

        // Make sure Wi-Fi is fully powered up
        WifiManager wifiMgr = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        try {
            highPerfWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Moonlight High Perf Lock");
            highPerfWifiLock.setReferenceCounted(false);
            highPerfWifiLock.acquire();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                lowLatencyWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Moonlight Low Latency Lock");
                lowLatencyWifiLock.setReferenceCounted(false);
                lowLatencyWifiLock.acquire();
            }
        } catch (SecurityException e) {
            // Some Samsung Galaxy S10+/S10e devices throw a SecurityException from
            // WifiLock.acquire() even though we have android.permission.WAKE_LOCK in our manifest.
            e.printStackTrace();
        }

        appName = Game.this.getIntent().getStringExtra(EXTRA_APP_NAME);
        pcName = Game.this.getIntent().getStringExtra(EXTRA_PC_NAME);

        String host = Game.this.getIntent().getStringExtra(EXTRA_HOST);
        int port = Game.this.getIntent().getIntExtra(EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT);
        int httpsPort = Game.this.getIntent().getIntExtra(EXTRA_HTTPS_PORT, 0); // 0 is treated as unknown
        int appId = Game.this.getIntent().getIntExtra(EXTRA_APP_ID, StreamConfiguration.INVALID_APP_ID);
        String uniqueId = Game.this.getIntent().getStringExtra(EXTRA_UNIQUEID);
        boolean appSupportsHdr = Game.this.getIntent().getBooleanExtra(EXTRA_APP_HDR, false);
        byte[] derCertData = Game.this.getIntent().getByteArrayExtra(EXTRA_SERVER_CERT);

        app = new NvApp(appName != null ? appName : "app", appId, appSupportsHdr);

        X509Certificate serverCert = null;
        try {
            if (derCertData != null) {
                serverCert = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(derCertData));
            }
        } catch (CertificateException e) {
            e.printStackTrace();
        }

        if (appId == StreamConfiguration.INVALID_APP_ID && !getIntent().getBooleanExtra(EXTRA_DIRECT_DESKTOP, false)) {
            finish();
            return;
        }

        // Initialize the MediaCodec helper before creating the decoder
        GlPreferences glPrefs = GlPreferences.readPreferences(this);
        MediaCodecHelper.initialize(this, glPrefs.glRenderer);

        // Check if the user has enabled HDR
        boolean willStreamHdr = false;
        if (prefConfig.enableHdr) {
            // Start our HDR checklist
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Display display = getWindowManager().getDefaultDisplay();
                Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();

                // We must now ensure our display is compatible with HDR10
                if (hdrCaps != null) {
                    // getHdrCapabilities() returns null on Lenovo Lenovo Mirage Solo (vega), Android 8.0
                    for (int hdrType : hdrCaps.getSupportedHdrTypes()) {
                        if (hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10) {
                            willStreamHdr = true;
                            break;
                        }
                    }
                }

                if (!willStreamHdr) {
                    // Nope, no HDR for us :(
                    Toast.makeText(this, "Display does not support HDR10", Toast.LENGTH_LONG).show();
                }
            }
            else {
                Toast.makeText(this, "HDR requires Android 7.0 or later", Toast.LENGTH_LONG).show();
            }
        }

        // Check if the user has enabled performance stats overlay
        if (prefConfig.enablePerfOverlay) {
            performanceOverlayView.setVisibility(View.VISIBLE);
        }

        decoderRenderer = new MediaCodecDecoderRenderer(
                this,
                prefConfig,
                new CrashListener() {
                    @Override
                    public void notifyCrash(Exception e) {
                        // The MediaCodec instance is going down due to a crash
                        // let's tell the user something when they open the app again

                        // We must use commit because the app will crash when we return from this function
                        tombstonePrefs.edit().putInt("CrashCount", tombstonePrefs.getInt("CrashCount", 0) + 1).commit();
                        reportedCrash = true;
                    }
                },
                tombstonePrefs.getInt("CrashCount", 0),
                connMgr.isActiveNetworkMetered(),
                willStreamHdr,
                glPrefs.glRenderer,
                this);

        // Don't stream HDR if the decoder can't support it
        if (willStreamHdr && !decoderRenderer.isHevcMain10Hdr10Supported() && !decoderRenderer.isAv1Main10Supported()) {
            willStreamHdr = false;
            Toast.makeText(this, "Decoder does not support HDR10 profile", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if HEVC was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_HEVC && !decoderRenderer.isHevcSupported()) {
            Toast.makeText(this, "No HEVC decoder found", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if AV1 was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_AV1 && !decoderRenderer.isAv1Supported()) {
            Toast.makeText(this, "No AV1 decoder found", Toast.LENGTH_LONG).show();
        }

        // H.264 is always supported
        int supportedVideoFormats = MoonBridge.VIDEO_FORMAT_H264;
        if (decoderRenderer.isHevcSupported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265;
            if (willStreamHdr && decoderRenderer.isHevcMain10Hdr10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265_MAIN10;
            }
        }
        if (decoderRenderer.isAv1Supported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN8;
            if (willStreamHdr && decoderRenderer.isAv1Main10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN10;
            }
        }

        int gamepadMask = ControllerHandler.getAttachedControllerMask(this);
        if (!prefConfig.multiController) {
            // Always set gamepad 1 present for when multi-controller is
            // disabled for games that don't properly support detection
            // of gamepads removed and replugged at runtime.
            gamepadMask = 1;
        }
        modifierClick = new com.limelight.binding.input.touch.ModifierClickState(
                new com.limelight.binding.input.touch.ModifierClickState.Sink() {
                    public boolean hasModifiers() { return desktopToolbar.hasClickModifiers(); }
                    public void click(float x, float y) {
                        if (!connected || !hasWindowFocus()) return;
                        // Trackpad taps use the current cursor; direct/phone taps use the touched pixel.
                        if (touchMode != TouchMode.TRACKPAD) conn.sendMousePosition((short)x, (short)y,
                                (short)streamView.getWidth(), (short)streamView.getHeight());
                        desktopToolbar.clickWithModifiers(() -> {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                        });
                    }
                }, android.view.ViewConfiguration.get(this).getScaledTouchSlop(),
                android.view.ViewConfiguration.getLongPressTimeout());

        if (prefConfig.onscreenController) {
            // If we're using OSC, always set at least gamepad 1.
            gamepadMask |= 1;
        }

        // Set to the optimal mode for streaming
        float displayRefreshRate = prepareDisplayForRendering();
        LimeLog.info("Display refresh rate: "+displayRefreshRate);

        // If the user requested frame pacing using a capped FPS, we will need to change our
        // desired FPS setting here in accordance with the active display refresh rate.
        int roundedRefreshRate = Math.round(displayRefreshRate);
        int chosenFrameRate = prefConfig.fps;
        if (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS) {
            if (prefConfig.fps >= roundedRefreshRate) {
                if (prefConfig.fps > roundedRefreshRate + 3) {
                    // Use frame drops when rendering above the screen frame rate
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Using drop mode for FPS > Hz");
                } else if (roundedRefreshRate <= 49) {
                    // Let's avoid clearly bogus refresh rates and fall back to legacy rendering
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Bogus refresh rate: " + roundedRefreshRate);
                }
                else {
                    chosenFrameRate = roundedRefreshRate - 1;
                    LimeLog.info("Adjusting FPS target for screen to " + chosenFrameRate);
                }
            }
        }

        streamBitrateKbps = currentBitrate();
        streamTargetFps = chosenFrameRate;
        StreamConfiguration config = new StreamConfiguration.Builder()
                .setResolution(prefConfig.width, prefConfig.height)
                .setLaunchRefreshRate(prefConfig.fps)
                .setRefreshRate(chosenFrameRate)
                .setApp(app)
                .setBitrate(streamBitrateKbps)
                .setEnableSops(prefConfig.enableSops)
                .enableLocalAudioPlayback(prefConfig.playHostAudio)
                .setMaxPacketSize(1392)
                .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO) // NvConnection will perform LAN and VPN detection
                .setSupportedVideoFormats(supportedVideoFormats)
                .setAttachedGamepadMask(gamepadMask)
                .setClientRefreshRateX100((int)(displayRefreshRate * 100))
                .setAudioConfiguration(prefConfig.audioConfiguration)
                .setColorSpace(decoderRenderer.getPreferredColorSpace())
                .setColorRange(decoderRenderer.getPreferredColorRange())
                .setPersistGamepadsAfterDisconnect(!prefConfig.multiController)
                .build();

        // Initialize the connection
        conn = new NvConnection(getApplicationContext(),
                new ComputerDetails.AddressTuple(host, port),
                httpsPort, uniqueId, config,
                PlatformBinding.getCryptoProvider(this), serverCert);
        conn.setResumeOnly(rateWasAdjusted);
        conn.setDirectDesktop(getIntent().getBooleanExtra(EXTRA_DIRECT_DESKTOP, false));
        controllerHandler = new ControllerHandler(this, conn, this, prefConfig);
        keyboardTranslator = new KeyboardTranslator();

        InputManager inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        inputManager.registerInputDeviceListener(keyboardTranslator, null);

        // Initialize touch contexts
        touchMode = retained != null && retained.touchMode != null ? retained.touchMode : TouchMode.read(this);
        prefConfig.touchscreenTrackpad = touchMode == TouchMode.TRACKPAD;
        for (int i = 0; i < touchContextMap.length; i++) {
            if (!prefConfig.touchscreenTrackpad) {
                touchContextMap[i] = new AbsoluteTouchContext(conn, i, streamView);
            }
            else {
                touchContextMap[i] = new RelativeTouchContext(conn, i,
                        REFERENCE_HORIZ_RES, REFERENCE_VERT_RES,
                        streamView, prefConfig);
            }
        }

        try {
            NvHTTP controlHttp = new NvHTTP(new ComputerDetails.AddressTuple(host, port), httpsPort, uniqueId,
                    serverCert, PlatformBinding.getCryptoProvider(this));
            voiceInput = new com.limelight.ui.VoiceInputController(this, controlHttp, () -> {
                cancelDesktopTouches(); keyboardDismissed();
                if (desktopToolbar != null) desktopToolbar.hideVirtualKeyboard();
                ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
            }, state -> { if (desktopToolbar != null) desktopToolbar.setVoiceState(state); },
                    () -> connected && activityResumed && !networkInputPaused && !isFinishing() && !isDestroyed() && !isInPictureInPictureMode(),
                    text -> conn != null && conn.trySendUtf8Text(text));
            applicationMonitor = new com.limelight.binding.input.ApplicationMonitor(controlHttp, app -> {
                if (desktopToolbar != null && connected && activityResumed && hasWindowFocus()
                        && !isInPictureInPictureMode()) desktopToolbar.observeApplication(app);
            });
            remoteDisplays = new com.limelight.ui.RemoteDisplays(this, controlHttp,
                    () -> decoderRenderer.getLastRenderedFrameNumber(), new com.limelight.ui.RemoteDisplays.Controls() {
                public void pauseInput(boolean paused) {
                    if (paused) {
                        cancelDesktopTouches(); keyboardDismissed();
                        if (desktopToolbar != null) { desktopToolbar.releaseTouches(); desktopToolbar.hideVirtualKeyboard(); }
                        if (voiceInput != null) voiceInput.end(false);
                        ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                                .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
                    }
                    conn.setInputPaused(paused);
                }
                public void disconnect() { finish(); }
            });
            remoteClipboard = new com.limelight.ui.RemoteClipboard(this, controlHttp);
            remoteDesktops = new com.limelight.ui.RemoteDesktops(this, controlHttp, this::canNavigateDesktop,
                    (key, down, modifiers) -> conn.sendKeyboardInput((short)(0x8000 | key),
                            down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP, (byte)modifiers, (byte)0));
            remotePrivacy = new com.limelight.ui.RemotePrivacy(this, controlHttp, remoteDisplays::currentState);
            remoteBitrate = new com.limelight.ui.RemoteBitrate(controlHttp, remoteDisplays::currentState,
                    decoderRenderer::getLastRenderedFrameNumber);
            autoKeyboard = new com.limelight.binding.input.AutoKeyboardMonitor(
                    remoteDisplays::focus, action -> {
                if (!canAutoKeyboard()) return;
                InputMethodManager ime = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (action == com.limelight.binding.input.AutoKeyboardPolicy.SHOW) {
                    streamView.requestFocus();
                    autoKeyboardShown = ime.showSoftInput(streamView, InputMethodManager.SHOW_IMPLICIT);
                } else if (autoKeyboardShown) {
                    ime.hideSoftInputFromWindow(streamView.getWindowToken(), 0);
                    autoKeyboardShown = false;
                }
            });
        } catch (java.io.IOException ignored) { /* Manual keyboard remains available. */ }

        phoneTouch = new PhoneTouchContext(streamView, (type, id, x, y) ->
                conn.sendTouchEvent(type, id, x, y, 0, 0, 0, MoonBridge.LI_ROT_UNKNOWN), () -> {
            // Keep the saved preference, since a different computer may support touch.
            setTouchMode(TouchMode.DIRECT, false);
            Toast.makeText(this, R.string.touch_mode_unsupported, Toast.LENGTH_LONG).show();
        }, (x, y) -> { if (autoKeyboard != null && canAutoKeyboard()) autoKeyboard.tap(x, y); });
        phoneTouch.setScrollFeedback(new com.limelight.binding.input.touch.PhoneTouchFeedback(streamView));
        desktopNavigationTouch = new com.limelight.binding.input.touch.DesktopNavigationTouch(
                getResources().getDisplayMetrics().density, () -> {
                    cancelRemoteTouches(); keyboardDismissed(); threeFingerDownTime = 0;
                    if (desktopToolbar != null) desktopToolbar.releaseTouches();
                }, this::navigateDesktop);
        phoneTouch.setScrollSink(new com.limelight.binding.input.touch.PhoneScrollState.Sink() {
            public void position(float x, float y) {
                conn.sendMousePosition((short)Math.max(0, Math.min(streamView.getWidth(), x)),
                        (short)Math.max(0, Math.min(streamView.getHeight(), y)),
                        (short)streamView.getWidth(), (short)streamView.getHeight());
            }
            public void scroll(short vertical, short horizontal) {
                if (vertical != 0) conn.sendMouseHighResScroll(vertical);
                if (horizontal != 0) conn.sendMouseHighResHScroll(horizontal);
            }
            public void click(boolean right) {
                byte button = right ? MouseButtonPacket.BUTTON_RIGHT : MouseButtonPacket.BUTTON_LEFT;
                conn.sendMouseButtonDown(button); conn.sendMouseButtonUp(button);
            }
        });
        com.limelight.ui.GameInputState.KeySink syntheticKeys = (key, down, modifiers) ->
                conn.sendKeyboardInput((short)(0x8000 | key),
                        down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP, (byte)modifiers, (byte)0);
        com.limelight.ui.GameInputState zoomKeys = new com.limelight.ui.GameInputState(syntheticKeys);
        com.limelight.ui.GameInputState pageKeys = new com.limelight.ui.GameInputState(syntheticKeys);
        zoomKeys.setEnabled(true);
        pageKeys.setEnabled(true);
        phoneTouch.setPageSink(new com.limelight.binding.input.touch.PhonePageState.Sink() {
            public void position(float x, float y) {
                conn.sendMousePosition((short)Math.max(0, Math.min(streamView.getWidth(), x)),
                        (short)Math.max(0, Math.min(streamView.getHeight(), y)),
                        (short)streamView.getWidth(), (short)streamView.getHeight());
            }
            public void page(boolean pageDown) {
                if (!connected || !hasWindowFocus()) return;
                // Orca pages its terminal with plain Page Down / Page Up. Each tap
                // releases its key immediately, including on failure.
                try { pageKeys.update("page", pageDown ? 0x22 : 0x21); }
                finally { pageKeys.releaseAll(); }
            }
            public void click(boolean right) {
                byte button = right ? MouseButtonPacket.BUTTON_RIGHT : MouseButtonPacket.BUTTON_LEFT;
                conn.sendMouseButtonDown(button); conn.sendMouseButtonUp(button);
            }
        });
        phoneTouch.setPinchSink(new com.limelight.binding.input.touch.PhonePinchState.Sink() {
            public void position(float x, float y) {
                conn.sendMousePosition((short)Math.max(0, Math.min(streamView.getWidth(), x)),
                        (short)Math.max(0, Math.min(streamView.getHeight(), y)),
                        (short)streamView.getWidth(), (short)streamView.getHeight());
            }
            public void scroll(short vertical, short horizontal) {
                if (vertical != 0) conn.sendMouseHighResScroll(vertical);
                if (horizontal != 0) conn.sendMouseHighResHScroll(horizontal);
            }
            public void zoom(boolean in) {
                if (!connected || !hasWindowFocus()) return;
                // Orca routes Ctrl+= / Ctrl+- to the focused terminal's font size.
                // Each step releases all of its keys immediately, including on failure.
                try { zoomKeys.update("pinch", 0x11, in ? 0xBB : 0xBD); }
                finally { zoomKeys.releaseAll(); }
            }
        });

        // The toolbar captures the connection, so attach only after it and the
        // touch contexts have been initialized.
        desktopToolbar = com.limelight.ui.DesktopToolbar.attach(this, (FrameLayout) streamView.getParent(), conn,
                new com.limelight.ui.DesktopToolbar.Actions() {
                    @Override public void keyboard() { toggleKeyboard(); }
                    @Override public TouchMode touchMode() { return touchMode; }
                    @Override public void selectTouchMode(TouchMode mode) { setTouchMode(mode, true); }
                    @Override public void disconnect() { finish(); }
                    @Override public void home() { returnToComputers(); }
                    @Override public void image() { openImageTransfer(); }
                    @Override public void files() { openTransfer(com.limelight.files.FileTransferActivity.class, 702); }
                    @Override public void terminal() { openTransfer(com.limelight.terminal.TerminalActivity.class, 703); }
                    @Override public void displays() { if (remoteDisplays != null) remoteDisplays.showPicker(); }
                    @Override public void privacy() { if (remotePrivacy != null) remotePrivacy.show(); }
                    @Override public void clipboard() { if (remoteClipboard != null) remoteClipboard.show(); }
                    @Override public void pasteLocal(Runnable paste) {
                        if (remoteClipboard != null) remoteClipboard.pasteFromDevice(paste);
                        else Toast.makeText(Game.this, R.string.clipboard_failed, Toast.LENGTH_LONG).show();
                    }
                    @Override public void voiceSettings() { if (voiceInput != null) voiceInput.showOptions(); }
                    @Override public int voiceLabel() { return voiceInput != null ? voiceInput.buttonLabel() : R.string.voice_input; }
                    @Override public void voice() {
                        if (voiceInput != null && connected && activityResumed && !isInPictureInPictureMode()) voiceInput.toggle();
                        else Toast.makeText(Game.this, R.string.voice_failed, Toast.LENGTH_LONG).show();
                    }
                    @Override public void streamInfo() { showStreamInfo(); }
                    @Override public void scrollCompatibilityChanged(boolean enabled) {
                        phoneTouch.setScrollCompatibility(enabled);
                    }
                    @Override public void pinchCompatibilityChanged(boolean enabled) {
                        phoneTouch.setPinchCompatibility(enabled);
                    }
                    @Override public void pageCompatibilityChanged(boolean enabled) {
                        phoneTouch.setPageCompatibility(enabled);
                    }
                    @Override public void applicationChanged() {
                        if (voiceInput != null) voiceInput.end(true);
                        cancelDesktopTouches();
                        if (autoKeyboard != null) autoKeyboard.foregroundChanged();
                        if (desktopToolbar != null) desktopToolbar.releaseTouches();
                    }
                    @Override public void virtualKeyboardChanged(boolean visible) {
                        cancelDesktopTouches(); keyboardDismissed();
                        if (visible) {
                            ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                                    .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
                        }
                        if (virtualController != null) {
                            if (visible || (desktopToolbar != null && desktopToolbar.isGameMode())) virtualController.hide();
                            else virtualController.show();
                        }
                    }
                    @Override public void gamePointerModeChanged(boolean enabled) {
                        if (enabled) {
                            touchModeBeforeGamePointer = touchMode;
                            setTouchMode(TouchMode.DIRECT, false);
                        } else if (touchModeBeforeGamePointer != null) {
                            TouchMode previous = touchModeBeforeGamePointer;
                            touchModeBeforeGamePointer = null;
                            setTouchMode(previous, false);
                        }
                    }
                    @Override public void gameModeChanged(boolean enabled) {
                        cancelDesktopTouches();
                        keyboardDismissed();
                        if (enabled) {
                            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                                    .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
                        }
                        if (virtualController != null) {
                            if (enabled) virtualController.hide();
                            else virtualController.show();
                        }
                    }
                });

        if (prefConfig.onscreenController) {
            // create virtual onscreen controller
            virtualController = new VirtualController(controllerHandler,
                    (FrameLayout)streamView.getParent(),
                    this);
            virtualController.refreshLayout();
            virtualController.show();
            // Game controls must stay above the optional gamepad overlay.
            ((FrameLayout) streamView.getParent()).findViewById(R.id.gameControlsOverlay).bringToFront();
        }

        if (retained != null) {
            desktopToolbar.setGameMode(retained.gameMode);
            desktopToolbar.setExpanded(retained.expanded);
        }

        if (prefConfig.usbDriver) {
            // Start the USB driver
            bindService(new Intent(this, UsbDriverService.class),
                    usbDriverServiceConnection, Service.BIND_AUTO_CREATE);
        }

        if (!decoderRenderer.isAvcSupported()) {
            if (spinner != null) {
                spinner.dismiss();
                spinner = null;
            }

            // If we can't find an AVC decoder, we can't proceed
            Dialog.displayDialog(this, getResources().getString(R.string.conn_error_title),
                    "This device or ROM doesn't support hardware accelerated H.264 playback.", true);
            return;
        }

        // The connection will be started when the surface gets created
        streamView.getHolder().addCallback(this);
    }

    private void setPreferredOrientationForCurrentDisplay() {
        Display display = getWindowManager().getDefaultDisplay();

        // For semi-square displays, we use more complex logic to determine which orientation to use (if any)
        if (PreferenceConfiguration.isSquarishScreen(display)) {
            int desiredOrientation = Configuration.ORIENTATION_UNDEFINED;

            // OSC doesn't properly support portrait displays, so don't use it in portrait mode by default
            if (prefConfig.onscreenController) {
                desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
            }

            // For native resolution, we will lock the orientation to the one that matches the specified resolution
            if (PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height)) {
                if (prefConfig.width > prefConfig.height) {
                    desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
                }
                else {
                    desiredOrientation = Configuration.ORIENTATION_PORTRAIT;
                }
            }

            if (desiredOrientation == Configuration.ORIENTATION_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
            }
            else if (desiredOrientation == Configuration.ORIENTATION_PORTRAIT) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
            }
            else {
                // If we don't have a reason to lock to portrait or landscape, allow any orientation
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
            }
        }
        else {
            // For regular displays, we always request landscape
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.releaseTouches();

        // Set requested orientation for possible new screen size
        setPreferredOrientationForCurrentDisplay();

        if (virtualController != null) {
            // Refresh layout of OSC for possible new screen size
            virtualController.refreshLayout();
        }

        // Hide on-screen overlays in PiP mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (isInPictureInPictureMode()) {
                isHidingOverlays = true;
                if (desktopToolbar != null) desktopToolbar.setPictureInPicture(true);

                if (virtualController != null) {
                    virtualController.hide();
                }

                performanceOverlayView.setVisibility(View.GONE);
                notificationOverlayView.setVisibility(View.GONE);

                // Disable sensors while in PiP mode
                controllerHandler.disableSensors();

                // Update GameManager state to indicate we're in PiP (still gaming, but interruptible)
                UiHelper.notifyStreamEnteringPiP(this);
            }
            else {
                isHidingOverlays = false;
                if (desktopToolbar != null) desktopToolbar.setPictureInPicture(false);

                // Restore overlays to previous state when leaving PiP

                if (virtualController != null && (desktopToolbar == null || !desktopToolbar.isGameMode())) {
                    virtualController.show();
                }

                if (prefConfig.enablePerfOverlay) {
                    performanceOverlayView.setVisibility(View.VISIBLE);
                }

                notificationOverlayView.setVisibility(requestedNotificationOverlayVisibility);

                // Enable sensors again after exiting PiP
                controllerHandler.enableSensors();

                // Update GameManager state to indicate we're out of PiP (gaming, non-interruptible)
                UiHelper.notifyStreamExitingPiP(this);
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private PictureInPictureParams getPictureInPictureParams(boolean autoEnter) {
        PictureInPictureParams.Builder builder =
                new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(prefConfig.width, prefConfig.height))
                        .setSourceRectHint(new Rect(
                                streamView.getLeft(), streamView.getTop(),
                                streamView.getRight(), streamView.getBottom()));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter);
            builder.setSeamlessResizeEnabled(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (appName != null) {
                builder.setTitle(appName);
                if (pcName != null) {
                    builder.setSubtitle(pcName);
                }
            }
            else if (pcName != null) {
                builder.setTitle(pcName);
            }
        }

        return builder.build();
    }

    private void updatePipAutoEnter() {
        if (!prefConfig.enablePip) {
            return;
        }

        boolean autoEnter = connected && !returningToComputers && !isFinishing() && suppressPipRefCount == 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setPictureInPictureParams(getPictureInPictureParams(autoEnter));
        }
        else {
            autoEnterPip = autoEnter;
        }
    }

    public boolean isStreamConnected() {
        return connected && !isFinishing() && !isDestroyed();
    }

    public void resumeFromClipRelay(Context context) {
        streamView.post(() -> {
            if (isStreamConnected()) {
                context.startActivity(new Intent(getIntent()).setClass(context, Game.class)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        });
    }

    private void returnToComputers() {
        if (returningToComputers || !isStreamConnected() || bitrateRestarting || imageTransfer) return;
        returningToComputers = true;
        // Disable automatic PiP before returning to the list, including on
        // Android versions that enter PiP from onUserLeaveHint().
        updatePipAutoEnter();
        keyboardDismissed();
        ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
        if (desktopToolbar != null) desktopToolbar.releaseTouches();
        setInputGrabState(false);
        displayedFailureDialog = true;
        // Disconnect this client without quitting the host application. The home
        // resumes the host session when the user selects this computer again.
        stopConnection();
        startActivity(new Intent().setClassName(this, "com.cliprelay.app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    private void restoreInputAfterPip() {
        if (resumeInputAfterPip && connected && activityResumed && hasWindowFocus() && !isInPictureInPictureMode()) {
            resumeInputAfterPip = false;
            setInputGrabState(true);
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean inPip, Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        if (inPip && voiceInput != null) voiceInput.pause();
        if (desktopToolbar != null) desktopToolbar.setPictureInPicture(inPip);
        if (inPip) {
            keyboardDismissed();
            resumeInputAfterPip |= grabbedInput;
            setInputGrabState(false);
        } else restoreInputAfterPip();
        updateApplicationMonitor();
        if (!inPip) showRecoveryFailureIfVisible();
    }

    public void setMetaKeyCaptureState(boolean enabled) {
        // Android has native keyboard capture support starting in API 36.1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
            WindowManager.LayoutParams windowLayoutParams = getWindow().getAttributes();
            windowLayoutParams.setKeyboardCaptureEnabled(enabled);
            getWindow().setAttributes(windowLayoutParams);
        }
        else {
            // This uses custom APIs present on some Samsung devices to allow capture of
            // meta key events while streaming.
            try {
                Class<?> semWindowManager = Class.forName("com.samsung.android.view.SemWindowManager");
                Method getInstanceMethod = semWindowManager.getMethod("getInstance");
                Object manager = getInstanceMethod.invoke(null);

                if (manager != null) {
                    Class<?>[] parameterTypes = new Class<?>[2];
                    parameterTypes[0] = ComponentName.class;
                    parameterTypes[1] = boolean.class;
                    Method requestMetaKeyEventMethod = semWindowManager.getDeclaredMethod("requestMetaKeyEvent", parameterTypes);
                    requestMetaKeyEventMethod.invoke(manager, this.getComponentName(), enabled);
                }
                else {
                    LimeLog.warning("SemWindowManager.getInstance() returned null");
                }
            } catch (ClassNotFoundException ignored) {
            } catch (NoSuchMethodException e) {
                e.printStackTrace();
            } catch (InvocationTargetException e) {
                e.printStackTrace();
            } catch (IllegalAccessException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();

        // PiP is only supported on Oreo and later, and we don't need to manually enter PiP on
        // Android S and later. On Android R, we will use onPictureInPictureRequested() instead.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (autoEnterPip) {
                try {
                    // This has thrown all sorts of weird exceptions on Samsung devices
                    // running Oreo. Just eat them and close gracefully on leave, rather
                    // than crashing.
                    enterPictureInPictureMode(getPictureInPictureParams(false));
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.R)
    public boolean onPictureInPictureRequested() {
        // Enter PiP when requested unless we're on Android 12 which supports auto-enter.
        if (autoEnterPip && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterPictureInPictureMode(getPictureInPictureParams(false));
        }
        return true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (voiceInput != null) voiceInput.windowFocusChanged(hasFocus);
        updateApplicationMonitor();
        if (!hasFocus) { cancelDesktopTouches(); keyboardDismissed(); }
        if (desktopToolbar != null) desktopToolbar.setFocused(hasFocus);

        // We can't guarantee the state of modifiers keys which may have
        // lifted while focus was not on us. Clear the modifier state.
        this.modifierFlags = 0;

        // With Android native pointer capture, capture is lost when focus is lost,
        // so it must be requested again when focus is regained.
        inputCaptureProvider.onWindowFocusChanged(hasFocus);
        if (hasFocus) restoreInputAfterPip();
        if (hasFocus) pasteUploadedImage();
    }

    private boolean isRefreshRateEqualMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                refreshRate <= prefConfig.fps + 3;
    }

    private boolean isRefreshRateGoodMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                Math.round(refreshRate) % prefConfig.fps <= 3;
    }

    private boolean shouldIgnoreInsetsForResolution(int width, int height) {
        // Never ignore insets for non-native resolutions
        if (!PreferenceConfiguration.isNativeResolution(width, height)) {
            return false;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display display = getWindowManager().getDefaultDisplay();
            for (Display.Mode candidate : display.getSupportedModes()) {
                // Ignore insets if this is an exact match for the display resolution
                if ((width == candidate.getPhysicalWidth() && height == candidate.getPhysicalHeight()) ||
                        (height == candidate.getPhysicalWidth() && width == candidate.getPhysicalHeight())) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean mayReduceRefreshRate() {
        return prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS ||
                prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS ||
                (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_BALANCED && prefConfig.reduceRefreshRate);
    }

    private float prepareDisplayForRendering() {
        Display display = getWindowManager().getDefaultDisplay();
        WindowManager.LayoutParams windowLayoutParams = getWindow().getAttributes();
        float displayRefreshRate;

        // On M, we can explicitly set the optimal display mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode bestMode = display.getMode();
            boolean isNativeResolutionStream = PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height);
            boolean refreshRateIsGood = isRefreshRateGoodMatch(bestMode.getRefreshRate());
            boolean refreshRateIsEqual = isRefreshRateEqualMatch(bestMode.getRefreshRate());

            LimeLog.info("Current display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            for (Display.Mode candidate : display.getSupportedModes()) {
                boolean refreshRateReduced = candidate.getRefreshRate() < bestMode.getRefreshRate();
                boolean resolutionReduced = candidate.getPhysicalWidth() < bestMode.getPhysicalWidth() ||
                        candidate.getPhysicalHeight() < bestMode.getPhysicalHeight();
                boolean resolutionFitsStream = candidate.getPhysicalWidth() >= prefConfig.width &&
                        candidate.getPhysicalHeight() >= prefConfig.height;

                LimeLog.info("Examining display mode: "+candidate.getPhysicalWidth()+"x"+
                        candidate.getPhysicalHeight()+"x"+candidate.getRefreshRate());

                if (candidate.getPhysicalWidth() > 4096 && prefConfig.width <= 4096) {
                    // Avoid resolutions options above 4K to be safe
                    continue;
                }

                // On non-4K streams, we force the resolution to never change unless it's above
                // 60 FPS, which may require a resolution reduction due to HDMI bandwidth limitations,
                // or it's a native resolution stream.
                if (prefConfig.width < 3840 && prefConfig.fps <= 60 && !isNativeResolutionStream) {
                    if (display.getMode().getPhysicalWidth() != candidate.getPhysicalWidth() ||
                            display.getMode().getPhysicalHeight() != candidate.getPhysicalHeight()) {
                        continue;
                    }
                }

                // Make sure the resolution doesn't regress unless if it's over 60 FPS
                // where we may need to reduce resolution to achieve the desired refresh rate.
                if (resolutionReduced && !(prefConfig.fps > 60 && resolutionFitsStream)) {
                    continue;
                }

                if (mayReduceRefreshRate() && refreshRateIsEqual && !isRefreshRateEqualMatch(candidate.getRefreshRate())) {
                    // If we had an equal refresh rate and this one is not, skip it. In min latency
                    // mode, we want to always prefer the highest frame rate even though it may cause
                    // microstuttering.
                    continue;
                }
                else if (refreshRateIsGood) {
                    // We've already got a good match, so if this one isn't also good, it's not
                    // worth considering at all.
                    if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                        continue;
                    }

                    if (mayReduceRefreshRate()) {
                        // User asked for the lowest possible refresh rate, so don't raise it if we
                        // have a good match already
                        if (candidate.getRefreshRate() > bestMode.getRefreshRate()) {
                            continue;
                        }
                    }
                    else {
                        // User asked for the highest possible refresh rate, so don't reduce it if we
                        // have a good match already
                        if (refreshRateReduced) {
                            continue;
                        }
                    }
                }
                else if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                    // We didn't have a good match and this match isn't good either, so just don't
                    // reduce the refresh rate.
                    if (refreshRateReduced) {
                        continue;
                    }
                } else {
                    // We didn't have a good match and this match is good. Prefer this refresh rate
                    // even if it reduces the refresh rate. Lowering the refresh rate can be beneficial
                    // when streaming a 60 FPS stream on a 90 Hz device. We want to select 60 Hz to
                    // match the frame rate even if the active display mode is 90 Hz.
                }

                bestMode = candidate;
                refreshRateIsGood = isRefreshRateGoodMatch(candidate.getRefreshRate());
                refreshRateIsEqual = isRefreshRateEqualMatch(candidate.getRefreshRate());
            }

            LimeLog.info("Best display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            // Only apply new window layout parameters if we've actually changed the display mode
            if (display.getMode().getModeId() != bestMode.getModeId()) {
                // If we only changed refresh rate and we're on an OS that supports Surface.setFrameRate()
                // use that instead of using preferredDisplayModeId to avoid the possibility of triggering
                // bugs that can cause the system to switch from 4K60 to 4K24 on Chromecast 4K.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                        display.getMode().getPhysicalWidth() != bestMode.getPhysicalWidth() ||
                        display.getMode().getPhysicalHeight() != bestMode.getPhysicalHeight()) {
                    // Apply the display mode change
                    windowLayoutParams.preferredDisplayModeId = bestMode.getModeId();
                    getWindow().setAttributes(windowLayoutParams);
                }
                else {
                    LimeLog.info("Using setFrameRate() instead of preferredDisplayModeId due to matching resolution");
                }
            }
            else {
                LimeLog.info("Current display mode is already the best display mode");
            }

            displayRefreshRate = bestMode.getRefreshRate();
        }
        // On L, we can at least tell the OS that we want a refresh rate
        else {
            float bestRefreshRate = display.getRefreshRate();
            for (float candidate : display.getSupportedRefreshRates()) {
                LimeLog.info("Examining refresh rate: "+candidate);

                if (candidate > bestRefreshRate) {
                    // Ensure the frame rate stays around 60 Hz for <= 60 FPS streams
                    if (prefConfig.fps <= 60) {
                        if (candidate >= 63) {
                            continue;
                        }
                    }

                    bestRefreshRate = candidate;
                }
            }

            LimeLog.info("Selected refresh rate: "+bestRefreshRate);
            windowLayoutParams.preferredRefreshRate = bestRefreshRate;
            displayRefreshRate = bestRefreshRate;

            // Apply the refresh rate change
            getWindow().setAttributes(windowLayoutParams);
        }

        // Until Marshmallow, we can't ask for a 4K display mode, so we'll
        // need to hint the OS to provide one.
        boolean aspectRatioMatch = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            // We'll calculate whether we need to scale by aspect ratio. If not, we'll use
            // setFixedSize so we can handle 4K properly. The only known devices that have
            // >= 4K screens have exactly 4K screens, so we'll be able to hit this good path
            // on these devices. On Marshmallow, we can start changing to 4K manually but no
            // 4K devices run 6.0 at the moment.
            Point screenSize = new Point(0, 0);
            display.getSize(screenSize);

            double screenAspectRatio = ((double)screenSize.y) / screenSize.x;
            double streamAspectRatio = ((double)prefConfig.height) / prefConfig.width;
            if (Math.abs(screenAspectRatio - streamAspectRatio) < 0.001) {
                LimeLog.info("Stream has compatible aspect ratio with output display");
                aspectRatioMatch = true;
            }
        }

        if (prefConfig.stretchVideo || aspectRatioMatch) {
            // Set the surface to the size of the video
            streamView.getHolder().setFixedSize(prefConfig.width, prefConfig.height);
        }
        else {
            // Set the surface to scale based on the aspect ratio of the stream
            streamView.setDesiredAspectRatio((double)prefConfig.width / (double)prefConfig.height);
        }

        // Set the desired refresh rate that will get passed into setFrameRate() later
        desiredRefreshRate = displayRefreshRate;

        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            // TVs may take a few moments to switch refresh rates, and we can probably assume
            // it will be eventually activated.
            // TODO: Improve this
            return displayRefreshRate;
        }
        else {
            // Use the lower of the current refresh rate and the selected refresh rate.
            // The preferred refresh rate may not actually be applied (ex: Battery Saver mode).
            return Math.min(getWindowManager().getDefaultDisplay().getRefreshRate(), displayRefreshRate);
        }
    }

    @SuppressLint("InlinedApi")
    private final Runnable hideSystemUi = new Runnable() {
            @Override
            public void run() {
                // TODO: Do we want to use WindowInsetsController here on R+ instead of
                // SYSTEM_UI_FLAG_IMMERSIVE_STICKY? They seem to do the same thing as of S...

                // In multi-window mode on N+, we need to drop our layout flags or we'll
                // be drawing underneath the system UI.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode()) {
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
                }
                else {
                    // Use immersive mode
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                }
            }
    };

    private void hideSystemUi(int delay) {
        Handler h = getWindow().getDecorView().getHandler();
        if (h != null) {
            h.removeCallbacks(hideSystemUi);
            h.postDelayed(hideSystemUi, delay);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.N)
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode) {
        super.onMultiWindowModeChanged(isInMultiWindowMode);

        // In multi-window, we don't want to use the full-screen layout
        // flag. It will cause us to collide with the system UI.
        // This function will also be called for PiP so we can cover
        // that case here too.
        if (isInMultiWindowMode) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decoderRenderer.notifyVideoBackground();
        }
        else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decoderRenderer.notifyVideoForeground();
        }

        // Correct the system UI visibility flags
        hideSystemUi(50);
    }

    @Override
    protected void onDestroy() {
        if (voiceInput != null) voiceInput.close();
        streamInfo.dismiss();
        com.limelight.ui.LiveStreamSession.clear(this);
        if (applicationMonitor != null) applicationMonitor.close();
        if (autoKeyboard != null) autoKeyboard.close();
        if (remoteDisplays != null) remoteDisplays.close();
        if (remoteDesktops != null) remoteDesktops.close();
        if (remoteBitrate != null) remoteBitrate.close();
        if (remoteClipboard != null) remoteClipboard.close();
        if (remotePrivacy != null) remotePrivacy.close();
        if (streamNetworkMonitor != null) streamNetworkMonitor.close();
        bitrateHandler.removeCallbacksAndMessages(null);
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.setConnected(false);
        super.onDestroy();

        if (controllerHandler != null) {
            controllerHandler.destroy();
        }
        if (keyboardTranslator != null) {
            InputManager inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
            inputManager.unregisterInputDeviceListener(keyboardTranslator);
        }

        if (lowLatencyWifiLock != null) {
            lowLatencyWifiLock.release();
        }
        if (highPerfWifiLock != null) {
            highPerfWifiLock.release();
        }

        if (connectedToUsbDriverService) {
            // Unbind from the discovery service
            unbindService(usbDriverServiceConnection);
        }

        // Destroy the capture provider
        inputCaptureProvider.destroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        showRecoveryFailureIfVisible();
        if (imageResumeReady) {
            imageResumeReady = false;
            recreate();
            return;
        }
        updateApplicationMonitor();
        if (bitrateRestartReady) {
            bitrateRestartReady = false;
            recreate();
        } else if (connected && adaptiveBitrate != null) {
            bitrateHandler.removeCallbacks(bitrateMonitor);
            bitrateHandler.postDelayed(bitrateMonitor, 1_000);
        }
        if (desktopToolbar != null) desktopToolbar.setPaused(false);
        restoreInputAfterPip();
        pasteUploadedImage();
    }

    @Override
    protected void onPause() {
        if (voiceInput != null) voiceInput.pause();
        streamInfo.dismiss();
        keyboardDismissed();
        activityResumed = false;
        updateApplicationMonitor();
        bitrateHandler.removeCallbacks(bitrateMonitor);
        if (adaptiveBitrate != null) adaptiveBitrate.resetObservation();
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.setPaused(true);
        if (isFinishing()) {
            // Stop any further input device notifications before we lose focus (and pointer capture)
            if (controllerHandler != null) {
                controllerHandler.stop();
            }

            // Ungrab input to prevent further input device notifications
            setInputGrabState(false);
        }

        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();

        // The connection was stopped before opening the image picker. Keep the
        // Activity token so returning can recreate the same stream and controls.
        if (imageTransfer) return;

        SpinnerDialog.closeDialogs(this);
        Dialog.closeDialogs();

        if (virtualController != null) {
            virtualController.hide();
        }

        if (conn != null) {
            int videoFormat = decoderRenderer.getActiveVideoFormat();

            displayedFailureDialog = true;
            stopConnection();

            if (prefConfig.enableLatencyToast && !bitrateRestarting && !returningToComputers) {
                int averageEndToEndLat = decoderRenderer.getAverageEndToEndLatency();
                int averageDecoderLat = decoderRenderer.getAverageDecoderLatency();
                String message = null;
                if (averageEndToEndLat > 0) {
                    message = getResources().getString(R.string.conn_client_latency)+" "+averageEndToEndLat+" ms";
                    if (averageDecoderLat > 0) {
                        message += " ("+getResources().getString(R.string.conn_client_latency_hw)+" "+averageDecoderLat+" ms)";
                    }
                }
                else if (averageDecoderLat > 0) {
                    message = getResources().getString(R.string.conn_hardware_latency)+" "+averageDecoderLat+" ms";
                }

                // Add the video codec to the post-stream toast
                if (message != null) {
                    message += " [";

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
                        message += "H.264";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
                        message += "HEVC";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
                        message += "AV1";
                    }
                    else {
                        message += "UNKNOWN";
                    }

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_10BIT) != 0) {
                        message += " HDR";
                    }

                    message += "]";
                }

                if (message != null) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                }
            }

            // Clear the tombstone count if we terminated normally
            if (!reportedCrash && tombstonePrefs.getInt("CrashCount", 0) != 0) {
                tombstonePrefs.edit()
                        .putInt("CrashCount", 0)
                        .putInt("LastNotifiedCrashCount", 0)
                        .apply();
            }
        }

        // recreate() retains this Activity token. Finishing the old instance here
        // would also finish the new stream that is about to use the new bitrate.
        if (!isChangingConfigurations()) finish();
    }

    private void setInputGrabState(boolean grab) {
        if (!grab) cancelDesktopTouches();
        // Grab/ungrab the mouse cursor
        if (grab) {
            inputCaptureProvider.enableCapture();

            // Enabling capture may hide the cursor again, so
            // we will need to show it again.
            if (cursorVisible) {
                inputCaptureProvider.showCursor();
            }
        }
        else {
            inputCaptureProvider.disableCapture();
        }

        // Grab/ungrab system keyboard shortcuts
        setMetaKeyCaptureState(grab);

        grabbedInput = grab;
    }

    private void openImageTransfer() {
        openTransfer(ImageTransferActivity.class, IMAGE_TRANSFER);
    }

    private void openTransfer(Class<? extends android.app.Activity> destination, int requestCode) {
        if (!connected || imageTransfer || bitrateRestarting || isFinishing()) return;
        imageTransfer = true;
        displayedFailureDialog = true;
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.releaseTouches();
        setInputGrabState(false);
        stopConnection(() -> {
            if (!activityResumed || isFinishing() || isDestroyed()) {
                imageTransfer = false;
                finish();
                return;
            }
            try {
                Intent target = new Intent(this, destination).putExtras(getIntent());
                startActivityForResult(target, requestCode);
            } catch (RuntimeException error) {
                imageTransfer = false;
                recreate();
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == IMAGE_TRANSFER || request == 702 || request == 703) {
            imageTransfer = false;
            if (request == IMAGE_TRANSFER && result == RESULT_OK) imagePaste.uploaded();
            imageResumeReady = true;
        }
    }

    private void pasteUploadedImage() {
        if (!connected || isFinishing() || isDestroyed() || bitrateRestarting || imageTransfer ||
                networkRouteChanged || currentBitrate() != streamBitrateKbps) return;
        if (imagePaste.dispatch(connected, activityResumed, hasWindowFocus(), isInPictureInPictureMode(),
                (key, down, modifiers) -> conn.sendKeyboardInput((short)(0x8000 | key),
                        down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP, (byte)modifiers, (byte)0))) {
            Toast.makeText(this, R.string.image_pasted, Toast.LENGTH_SHORT).show();
        }
    }

    private final Runnable toggleGrab = new Runnable() {
        @Override
        public void run() {
            setInputGrabState(!grabbedInput);
        }
    };

    // Returns true if the key stroke was consumed
    private boolean handleSpecialKeys(int androidKeyCode, boolean down) {
        int modifierMask = 0;
        int nonModifierKeyCode = KeyEvent.KEYCODE_UNKNOWN;

        if (androidKeyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
            androidKeyCode == KeyEvent.KEYCODE_CTRL_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_CTRL;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_SHIFT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_ALT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_ALT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_META_LEFT ||
                androidKeyCode == KeyEvent.KEYCODE_META_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_META;
        }
        else {
            nonModifierKeyCode = androidKeyCode;
        }

        if (down) {
            this.modifierFlags |= modifierMask;
        }
        else {
            this.modifierFlags &= ~modifierMask;
        }

        // Handle the special combos on the key up
        if (waitingForAllModifiersUp || specialKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
            if (specialKeyCode == androidKeyCode) {
                // If this is a key up for the special key itself, eat that because the host never saw the original key down
                return true;
            }
            else if (modifierFlags != 0) {
                // While we're waiting for modifiers to come up, eat all key downs and allow all key ups to pass
                return down;
            }
            else {
                // When all modifiers are up, perform the special action
                switch (specialKeyCode) {
                    // Toggle input grab
                    case KeyEvent.KEYCODE_Z:
                        Handler h = getWindow().getDecorView().getHandler();
                        if (h != null) {
                            h.postDelayed(toggleGrab, 250);
                        }
                        break;

                    // Quit
                    case KeyEvent.KEYCODE_Q:
                        finish();
                        break;

                    // Toggle cursor visibility
                    case KeyEvent.KEYCODE_C:
                        if (!grabbedInput) {
                            inputCaptureProvider.enableCapture();
                            grabbedInput = true;
                        }
                        cursorVisible = !cursorVisible;
                        if (cursorVisible) {
                            inputCaptureProvider.showCursor();
                        } else {
                            inputCaptureProvider.hideCursor();
                        }
                        break;

                    default:
                        break;
                }

                // Reset special key state
                specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
                waitingForAllModifiersUp = false;
            }
        }
        // Check if Ctrl+Alt+Shift is down when a non-modifier key is pressed
        else if ((modifierFlags & (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT)) ==
                (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT) &&
                (down && nonModifierKeyCode != KeyEvent.KEYCODE_UNKNOWN)) {
            switch (androidKeyCode) {
                case KeyEvent.KEYCODE_Z:
                case KeyEvent.KEYCODE_Q:
                case KeyEvent.KEYCODE_C:
                    // Remember that a special key combo was activated, so we can consume all key
                    // events until the modifiers come up
                    specialKeyCode = androidKeyCode;
                    waitingForAllModifiersUp = true;
                    return true;

                default:
                    // This isn't a special combo that we consume on the client side
                    return false;
            }
        }

        // Not a special combo
        return false;
    }

    // We cannot simply use modifierFlags for all key event processing, because
    // some IMEs will not generate real key events for pressing Shift. Instead
    // they will simply send key events with isShiftPressed() returning true,
    // and we will need to send the modifier flag ourselves.
    private byte getModifierState(KeyEvent event) {
        // Start with the global modifier state to ensure we cover the case
        // detailed in https://github.com/moonlight-stream/moonlight-android/issues/840
        byte modifier = getModifierState();
        if (event.isShiftPressed()) {
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        if (event.isCtrlPressed()) {
            modifier |= KeyboardPacket.MODIFIER_CTRL;
        }
        if (event.isAltPressed()) {
            modifier |= KeyboardPacket.MODIFIER_ALT;
        }
        if (event.isMetaPressed()) {
            modifier |= KeyboardPacket.MODIFIER_META;
        }
        return applyKeySpecificModifiers(event.getKeyCode(), modifier);
    }

    private byte getModifierState(int keyCode) {
        return applyKeySpecificModifiers(keyCode, getModifierState());
    }

    private byte applyKeySpecificModifiers(int keyCode, byte modifier) {
        if (keyCode == KeyEvent.KEYCODE_PLUS) {
            // The host protocol has a single US =/+ virtual key, so Android's semantic plus key needs Shift.
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        return modifier;
    }

    private byte getModifierState() {
        return (byte) modifierFlags;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return handleKeyDown(event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean handleKeyDown(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && desktopToolbar != null
                && desktopToolbar.isVirtualKeyboardOpen() && !ControllerHandler.isGameControllerDevice(event.getDevice())
                && event.getSource() != InputDevice.SOURCE_MOUSE && event.getSource() != InputDevice.SOURCE_MOUSE_RELATIVE) {
            virtualKeyboardBack = true;
            return true;
        }
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click. This event WILL repeat if
        // the right mouse button is held down, so we ignore those.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;

        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonDown(event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            // Let this method take duplicate key down events
            if (handleSpecialKeys(event.getKeyCode(), true)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            // We'll send it as a raw key event if we have a key mapping, otherwise we'll send it
            // as UTF-8 text (if it's a printable character).
            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // Make sure it has a valid Unicode representation and it's not a dead character
                // (which we don't support). If those are true, we can send it as UTF-8 text.
                //
                // NB: We need to be sure this happens before the getRepeatCount() check because
                // UTF-8 events don't auto-repeat on the host side.
                int unicodeChar = event.getUnicodeChar();
                if ((unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0) {
                    conn.sendUtf8Text(""+(char)unicodeChar);
                    return true;
                }

                return false;
            }

            // Eat repeat down events
            if (event.getRepeatCount() > 0) {
                return true;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_DOWN, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        }

        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        return handleKeyUp(event) || super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean handleKeyUp(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && virtualKeyboardBack) {
            virtualKeyboardBack = false;
            if (desktopToolbar != null) desktopToolbar.hideVirtualKeyboard();
            return true;
        }
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;
        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonUp(event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            if (handleSpecialKeys(event.getKeyCode(), false)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // If we sent this event as UTF-8 on key down, also report that it was handled
                // when we get the key up event for it.
                int unicodeChar = event.getUnicodeChar();
                return (unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_UP, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        }

        return true;
    }

    @Override
    public boolean onKeyMultiple(int keyCode, int repeatCount, KeyEvent event) {
        return handleKeyMultiple(event) || super.onKeyMultiple(keyCode, repeatCount, event);
    }

    private boolean handleKeyMultiple(KeyEvent event) {
        // We can receive keys from a software keyboard that don't correspond to any existing
        // KEYCODE value. Android will give those to us as an ACTION_MULTIPLE KeyEvent.
        //
        // Despite the fact that the Android docs say this is unused since API level 29, these
        // events are still sent as of Android 13 for the above case.
        //
        // For other cases of ACTION_MULTIPLE, we will not report those as handled so hopefully
        // they will be passed to us again as regular singular key events.
        if (event.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN || event.getCharacters() == null) {
            return false;
        }

        conn.sendUtf8Text(event.getCharacters());
        return true;
    }

    private TouchContext getTouchContext(int actionIndex)
    {
        if (actionIndex < touchContextMap.length) {
            return touchContextMap[actionIndex];
        }
        else {
            return null;
        }
    }

    @Override
    public void toggleKeyboard() {
        if (desktopToolbar != null) desktopToolbar.hideVirtualKeyboard();
        keyboardDismissed();
        LimeLog.info("Toggling keyboard overlay");
        InputMethodManager inputManager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        inputManager.toggleSoftInput(0, 0);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if ((requestCode == com.limelight.ui.RemoteVoiceInput.PERMISSION || requestCode == com.limelight.ui.PhoneSpeechInput.PERMISSION) && voiceInput != null) {
            boolean granted = results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            streamView.postDelayed(() -> {
                if (voiceInput != null) voiceInput.permissionResult(requestCode, granted, connected && activityResumed
                        && !isFinishing() && !isDestroyed() && !isInPictureInPictureMode());
            }, 200);
        }
    }

    private boolean canAutoKeyboard() {
        return connected && activityResumed && hasWindowFocus() && !isFinishing() && !isDestroyed()
                && (voiceInput == null || !voiceInput.isActive())
                && !isInPictureInPictureMode() && touchMode == TouchMode.PHONE
                && desktopToolbar != null && !desktopToolbar.isGameMode() && !desktopToolbar.isVirtualKeyboardOpen();
    }

    @Override public void onBackPressed() {
        if (voiceInput != null && voiceInput.isActive()) { voiceInput.end(false); return; }
        if (desktopToolbar != null && desktopToolbar.hideVirtualKeyboard()) return;
        if (connected) returnToComputers();
        else super.onBackPressed();
    }

    private void updateApplicationMonitor() {
        updateContinuityMonitoring();
        if (remotePrivacy != null) remotePrivacy.setActive(connected && activityResumed && !isFinishing() && !isInPictureInPictureMode());
        if (remoteClipboard != null) remoteClipboard.setActive(connected && activityResumed && !isFinishing() && !isInPictureInPictureMode());
        if (remoteDisplays != null) {
            remoteDisplays.setMonitoring(connected && !isFinishing());
            remoteDisplays.setActive(connected && activityResumed && !isFinishing() && !isInPictureInPictureMode());
        }
        if (applicationMonitor != null) applicationMonitor.setActive(connected && activityResumed
                && hasWindowFocus() && !isFinishing() && !isInPictureInPictureMode());
        if (remoteDesktops != null) remoteDesktops.prepare();
    }

    @Override public void keyboardDismissed() {
        if (autoKeyboard != null) autoKeyboard.cancel();
        autoKeyboardShown = false;
    }

    private byte getLiTouchTypeFromEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                return MoonBridge.LI_TOUCH_EVENT_DOWN;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if ((event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    return MoonBridge.LI_TOUCH_EVENT_CANCEL;
                }
                else {
                    return MoonBridge.LI_TOUCH_EVENT_UP;
                }

            case MotionEvent.ACTION_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_MOVE;

            case MotionEvent.ACTION_CANCEL:
                // ACTION_CANCEL applies to *all* pointers in the gesture, so it maps to CANCEL_ALL
                // rather than CANCEL. For a single pointer cancellation, that's indicated via
                // FLAG_CANCELED on a ACTION_POINTER_UP.
                // https://developer.android.com/develop/ui/views/touch-and-input/gestures/multi
                return MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL;

            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_HOVER;

            case MotionEvent.ACTION_HOVER_EXIT:
                return MoonBridge.LI_TOUCH_EVENT_HOVER_LEAVE;

            case MotionEvent.ACTION_BUTTON_PRESS:
            case MotionEvent.ACTION_BUTTON_RELEASE:
                return MoonBridge.LI_TOUCH_EVENT_BUTTON_ONLY;

            default:
               return -1;
        }
    }

    private float[] getStreamViewRelativeNormalizedXY(View view, MotionEvent event, int pointerIndex) {
        float normalizedX = event.getX(pointerIndex);
        float normalizedY = event.getY(pointerIndex);

        // For the containing background view, we must subtract the origin
        // of the StreamView to get video-relative coordinates.
        if (view != streamView) {
            normalizedX -= streamView.getX();
            normalizedY -= streamView.getY();
        }

        normalizedX = Math.max(normalizedX, 0.0f);
        normalizedY = Math.max(normalizedY, 0.0f);

        normalizedX = Math.min(normalizedX, streamView.getWidth());
        normalizedY = Math.min(normalizedY, streamView.getHeight());

        normalizedX /= streamView.getWidth();
        normalizedY /= streamView.getHeight();

        return new float[] { normalizedX, normalizedY };
    }

    private static float normalizeValueInRange(float value, InputDevice.MotionRange range) {
        return (value - range.getMin()) / range.getRange();
    }

    private static float getPressureOrDistance(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                // Hover events report distance
                if (dev != null) {
                    InputDevice.MotionRange distanceRange = dev.getMotionRange(MotionEvent.AXIS_DISTANCE, event.getSource());
                    if (distanceRange != null) {
                        return normalizeValueInRange(event.getAxisValue(MotionEvent.AXIS_DISTANCE, pointerIndex), distanceRange);
                    }
                }
                return 0.0f;

            default:
                // Other events report pressure
                return event.getPressure(pointerIndex);
        }
    }

    private static short getRotationDegrees(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) != null) {
                short rotationDegrees = (short) Math.toDegrees(event.getOrientation(pointerIndex));
                if (rotationDegrees < 0) {
                    rotationDegrees += 360;
                }
                return rotationDegrees;
            }
        }
        return MoonBridge.LI_ROT_UNKNOWN;
    }

    private static float[] polarToCartesian(float r, float theta) {
        return new float[] { (float)(r * Math.cos(theta)), (float)(r * Math.sin(theta)) };
    }

    private static float cartesianToR(float[] point) {
        return (float)Math.sqrt(Math.pow(point[0], 2) + Math.pow(point[1], 2));
    }

    private float[] getStreamViewNormalizedContactArea(MotionEvent event, int pointerIndex) {
        float orientation;

        // If the orientation is unknown, we'll just assume it's at a 45 degree angle and scale it by
        // X and Y scaling factors evenly.
        if (event.getDevice() == null || event.getDevice().getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) == null) {
            orientation = (float)(Math.PI / 4);
        }
        else {
            orientation = event.getOrientation(pointerIndex);
        }

        float contactAreaMajor, contactAreaMinor;
        switch (event.getActionMasked()) {
            // Hover events report the tool size
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                contactAreaMajor = event.getToolMajor(pointerIndex);
                contactAreaMinor = event.getToolMinor(pointerIndex);
                break;

            // Other events report contact area
            default:
                contactAreaMajor = event.getTouchMajor(pointerIndex);
                contactAreaMinor = event.getTouchMinor(pointerIndex);
                break;
        }

        // The contact area major axis is parallel to the orientation, so we simply convert
        // polar to cartesian coordinates using the orientation as theta.
        float[] contactAreaMajorCartesian = polarToCartesian(contactAreaMajor, orientation);

        // The contact area minor axis is perpendicular to the contact area major axis (and thus
        // the orientation), so rotate the orientation angle by 90 degrees.
        float[] contactAreaMinorCartesian = polarToCartesian(contactAreaMinor, (float)(orientation + (Math.PI / 2)));

        // Normalize the contact area to the stream view size
        contactAreaMajorCartesian[0] = Math.min(Math.abs(contactAreaMajorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMinorCartesian[0] = Math.min(Math.abs(contactAreaMinorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMajorCartesian[1] = Math.min(Math.abs(contactAreaMajorCartesian[1]), streamView.getHeight()) / streamView.getHeight();
        contactAreaMinorCartesian[1] = Math.min(Math.abs(contactAreaMinorCartesian[1]), streamView.getHeight()) / streamView.getHeight();

        // Convert the normalized values back into polar coordinates
        return new float[] { cartesianToR(contactAreaMajorCartesian), cartesianToR(contactAreaMinorCartesian) };
    }

    private boolean sendPenEventForPointer(View view, MotionEvent event, byte eventType, byte toolType, int pointerIndex) {
        byte penButtons = 0;
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_PRIMARY;
        }
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_SECONDARY;
        }

        byte tiltDegrees = MoonBridge.LI_TILT_UNKNOWN;
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_TILT, event.getSource()) != null) {
                tiltDegrees = (byte)Math.toDegrees(event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex));
            }
        }

        float[] normalizedCoords = getStreamViewRelativeNormalizedXY(view, event, pointerIndex);
        float[] normalizedContactArea = getStreamViewNormalizedContactArea(event, pointerIndex);
        return conn.sendPenEvent(eventType, toolType, penButtons,
                normalizedCoords[0], normalizedCoords[1],
                getPressureOrDistance(event, pointerIndex),
                normalizedContactArea[0], normalizedContactArea[1],
                getRotationDegrees(event, pointerIndex), tiltDegrees) != MoonBridge.LI_ERR_UNSUPPORTED;
    }

    private static byte convertToolTypeToStylusToolType(MotionEvent event, int pointerIndex) {
        switch (event.getToolType(pointerIndex)) {
            case MotionEvent.TOOL_TYPE_ERASER:
                return MoonBridge.LI_TOOL_TYPE_ERASER;
            case MotionEvent.TOOL_TYPE_STYLUS:
                return MoonBridge.LI_TOOL_TYPE_PEN;
            default:
                return MoonBridge.LI_TOOL_TYPE_UNKNOWN;
        }
    }

    private boolean trySendPenEvent(View view, MotionEvent event) {
        byte eventType = getLiTouchTypeFromEvent(event);
        if (eventType < 0) {
            return false;
        }

        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Move events may impact all active pointers
            boolean handledStylusEvent = false;
            for (int i = 0; i < event.getPointerCount(); i++) {
                byte toolType = convertToolTypeToStylusToolType(event, i);
                if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                    // Not a stylus pointer, so skip it
                    continue;
                }
                else {
                    // This pointer is a stylus, so we'll report that we handled this event
                    handledStylusEvent = true;
                }

                if (!sendPenEventForPointer(view, event, eventType, toolType, i)) {
                    // Pen events aren't supported by the host
                    return false;
                }
            }
            return handledStylusEvent;
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            // Cancel impacts all active pointers
            return conn.sendPenEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, MoonBridge.LI_TOOL_TYPE_UNKNOWN, (byte)0,
                    0, 0, 0, 0, 0,
                    MoonBridge.LI_ROT_UNKNOWN, MoonBridge.LI_TILT_UNKNOWN) != MoonBridge.LI_ERR_UNSUPPORTED;
        }
        else {
            // Up, Down, and Hover events are specific to the action index
            byte toolType = convertToolTypeToStylusToolType(event, event.getActionIndex());
            if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                // Not a stylus event
                return false;
            }
            return sendPenEventForPointer(view, event, eventType, toolType, event.getActionIndex());
        }
    }

    // Returns true if the event was consumed
    // NB: View is only present if called from a view callback
    private boolean handleMotionEvent(View view, MotionEvent event) {
        if (bitrateRestarting) return true;
        // Pass through mouse/touch/joystick input if we're not grabbing
        if (!grabbedInput) {
            return false;
        }

        int eventSource = event.getSource();
        int deviceSources = event.getDevice() != null ? event.getDevice().getSources() : 0;
        if ((eventSource & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            if (controllerHandler.handleMotionEvent(event)) {
                return true;
            }
        }
        else if ((deviceSources & InputDevice.SOURCE_CLASS_JOYSTICK) != 0 && controllerHandler.tryHandleTouchpadEvent(event)) {
            return true;
        }
        else if ((eventSource & InputDevice.SOURCE_CLASS_POINTER) != 0 ||
                 (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 ||
                 eventSource == InputDevice.SOURCE_MOUSE_RELATIVE)
        {
            // This case is for mice and non-finger touch devices
            if (eventSource == InputDevice.SOURCE_MOUSE ||
                    (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 || // SOURCE_TOUCHPAD
                    eventSource == InputDevice.SOURCE_MOUSE_RELATIVE ||
                    (event.getPointerCount() >= 1 &&
                            (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)) ||
                    eventSource == 12290) // 12290 = Samsung DeX mode desktop mouse
            {
                int buttonState = event.getButtonState();
                int changedButtons = buttonState ^ lastButtonState;

                // The DeX touchpad on the Fold 4 sends proper right click events using BUTTON_SECONDARY,
                // but doesn't send BUTTON_PRIMARY for a regular click. Instead it sends ACTION_DOWN/UP,
                // so we need to fix that up to look like a sane input event to process it correctly.
                if (eventSource == 12290) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        buttonState |= MotionEvent.BUTTON_PRIMARY;
                    }
                    else if (event.getAction() == MotionEvent.ACTION_UP) {
                        buttonState &= ~MotionEvent.BUTTON_PRIMARY;
                    }
                    else {
                        // We may be faking the primary button down from a previous event,
                        // so be sure to add that bit back into the button state.
                        buttonState |= (lastButtonState & MotionEvent.BUTTON_PRIMARY);
                    }

                    changedButtons = buttonState ^ lastButtonState;
                }

                // Ignore mouse input if we're not capturing from our input source
                if (!inputCaptureProvider.isCapturingActive()) {
                    // We return true here because otherwise the events may end up causing
                    // Android to synthesize d-pad events.
                    return true;
                }

                // Always update the position before sending any button events. If we're
                // dealing with a stylus without hover support, our position might be
                // significantly different than before.
                if (inputCaptureProvider.eventHasRelativeMouseAxes(event)) {
                    // Send the deltas straight from the motion event
                    short deltaX = (short)inputCaptureProvider.getRelativeAxisX(event);
                    short deltaY = (short)inputCaptureProvider.getRelativeAxisY(event);

                    if (deltaX != 0 || deltaY != 0) {
                        if (prefConfig.absoluteMouseMode) {
                            // NB: view may be null, but we can unconditionally use streamView because we don't need to adjust
                            // relative axis deltas for the position of the streamView within the parent's coordinate system.
                            conn.sendMouseMoveAsMousePosition(deltaX, deltaY, (short)streamView.getWidth(), (short)streamView.getHeight());
                        }
                        else {
                            conn.sendMouseMove(deltaX, deltaY);
                        }
                    }
                }
                else if ((eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0) {
                    // If this input device is not associated with the view itself (like a trackpad),
                    // we'll convert the device-specific coordinates to use to send the cursor position.
                    // This really isn't ideal but it's probably better than nothing.
                    //
                    // Trackpad on newer versions of Android (Oreo and later) should be caught by the
                    // relative axes case above. If we get here, we're on an older version that doesn't
                    // support pointer capture.
                    InputDevice device = event.getDevice();
                    if (device != null) {
                        InputDevice.MotionRange xRange = device.getMotionRange(MotionEvent.AXIS_X, eventSource);
                        InputDevice.MotionRange yRange = device.getMotionRange(MotionEvent.AXIS_Y, eventSource);

                        // All touchpads coordinate planes should start at (0, 0)
                        if (xRange != null && yRange != null && xRange.getMin() == 0 && yRange.getMin() == 0) {
                            int xMax = (int)xRange.getMax();
                            int yMax = (int)yRange.getMax();

                            // Touchpads must be smaller than (65535, 65535)
                            if (xMax <= Short.MAX_VALUE && yMax <= Short.MAX_VALUE) {
                                conn.sendMousePosition((short)event.getX(), (short)event.getY(),
                                                       (short)xMax, (short)yMax);
                            }
                        }
                    }
                }
                else if (view != null && trySendPenEvent(view, event)) {
                    // If our host supports pen events, send it directly
                    return true;
                }
                else if (view != null) {
                    // Otherwise send absolute position based on the view for SOURCE_CLASS_POINTER
                    updateMousePosition(view, event);
                }

                if (event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                    // Send the vertical scroll packet
                    conn.sendMouseHighResScroll((short)(event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120));
                    conn.sendMouseHighResHScroll((short)(event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 120));
                }

                if ((changedButtons & MotionEvent.BUTTON_PRIMARY) != 0) {
                    if ((buttonState & MotionEvent.BUTTON_PRIMARY) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                    }
                }

                // Mouse secondary or stylus primary is right click (stylus down is left click)
                if ((changedButtons & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                    }
                }

                // Mouse tertiary or stylus secondary is middle click
                if ((changedButtons & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                }

                if (prefConfig.mouseNavButtons) {
                    if ((changedButtons & MotionEvent.BUTTON_BACK) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_BACK) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X1);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X1);
                        }
                    }

                    if ((changedButtons & MotionEvent.BUTTON_FORWARD) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_FORWARD) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X2);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X2);
                        }
                    }
                }

                // Handle stylus presses
                if (event.getPointerCount() == 1 && event.getActionIndex() == 0) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                    else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                }

                lastButtonState = buttonState;
            }
            // This case is for fingers
            else
            {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && remoteDesktops != null) remoteDesktops.cancel();
                if (desktopNavigationTouch != null && desktopNavigationTouch.onTouch(event, canNavigateDesktop())) return true;
                if (handleModifierClick(view, event)) return true;
                if (touchMode == TouchMode.PHONE) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN && autoKeyboard != null) autoKeyboard.cancel();
                    // Native touch does not reinterpret a third finger as a keyboard shortcut.
                    // Cancellation and pointer IDs are handled together, outside mouse contexts.
                    if (!connected || !hasWindowFocus()) {
                        phoneTouch.cancel();
                        return true;
                    }
                    return phoneTouch.onTouch(view, event);
                }
                if (virtualController != null &&
                        (virtualController.getControllerMode() == VirtualController.ControllerMode.MoveButtons ||
                         virtualController.getControllerMode() == VirtualController.ControllerMode.ResizeButtons)) {
                    // Ignore presses when the virtual controller is being configured
                    return true;
                }

                // If this is the parent view, we'll offset our coordinates to appear as if they
                // are relative to the StreamView like our StreamView touch events are.
                float xOffset, yOffset;
                if (view != streamView && !prefConfig.touchscreenTrackpad) {
                    xOffset = -streamView.getX();
                    yOffset = -streamView.getY();
                }
                else {
                    xOffset = 0.f;
                    yOffset = 0.f;
                }

                int actionIndex = event.getActionIndex();

                int eventX = (int)(event.getX(actionIndex) + xOffset);
                int eventY = (int)(event.getY(actionIndex) + yOffset);

                // Special handling for 3 finger gesture
                if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN &&
                        event.getPointerCount() == 3) {
                    // Three fingers down
                    threeFingerDownTime = event.getEventTime();

                    // Cancel the first and second touches to avoid
                    // erroneous events
                    for (TouchContext aTouchContext : touchContextMap) {
                        aTouchContext.cancelTouch();
                    }

                    return true;
                }

                TouchContext context = getTouchContext(actionIndex);
                if (context == null) {
                    return false;
                }

                switch (event.getActionMasked())
                {
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_DOWN:
                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount());
                    }
                    context.touchDownEvent(eventX, eventY, event.getEventTime(), true);
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP:
                    if (event.getPointerCount() == 1 &&
                            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || (event.getFlags() & MotionEvent.FLAG_CANCELED) == 0)) {
                        // All fingers up
                        if (event.getEventTime() - threeFingerDownTime < THREE_FINGER_TAP_THRESHOLD) {
                            // This is a 3 finger tap to bring up the keyboard
                            toggleKeyboard();
                            return true;
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                        context.cancelTouch();
                    }
                    else {
                        context.touchUpEvent(eventX, eventY, event.getEventTime());
                    }

                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount() - 1);
                    }
                    if (actionIndex == 0 && event.getPointerCount() > 1 && !context.isCancelled()) {
                        // The original secondary touch now becomes primary
                        context.touchDownEvent(
                                (int)(event.getX(1) + xOffset),
                                (int)(event.getY(1) + yOffset),
                                event.getEventTime(), false);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    // ACTION_MOVE is special because it always has actionIndex == 0
                    // We'll call the move handlers for all indexes manually

                    // First process the historical events
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        for (TouchContext aTouchContextMap : touchContextMap) {
                            if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                            {
                                aTouchContextMap.touchMoveEvent(
                                        (int)(event.getHistoricalX(aTouchContextMap.getActionIndex(), i) + xOffset),
                                        (int)(event.getHistoricalY(aTouchContextMap.getActionIndex(), i) + yOffset),
                                        event.getHistoricalEventTime(i));
                            }
                        }
                    }

                    // Now process the current values
                    for (TouchContext aTouchContextMap : touchContextMap) {
                        if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                        {
                            aTouchContextMap.touchMoveEvent(
                                    (int)(event.getX(aTouchContextMap.getActionIndex()) + xOffset),
                                    (int)(event.getY(aTouchContextMap.getActionIndex()) + yOffset),
                                    event.getEventTime());
                        }
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    for (TouchContext aTouchContext : touchContextMap) {
                        aTouchContext.cancelTouch();
                        aTouchContext.setPointerCount(0);
                    }
                    break;
                default:
                    return false;
                }
            }

            // Handled a known source
            return true;
        }

        // Unknown class
        return false;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return handleMotionEvent(null, event) || super.onGenericMotionEvent(event);

    }

    private void updateMousePosition(View touchedView, MotionEvent event) {
        // X and Y are already relative to the provided view object
        float eventX, eventY;

        // For our StreamView itself, we can use the coordinates unmodified.
        if (touchedView == streamView) {
            eventX = event.getX(0);
            eventY = event.getY(0);
        }
        else {
            // For the containing background view, we must subtract the origin
            // of the StreamView to get video-relative coordinates.
            eventX = event.getX(0) - streamView.getX();
            eventY = event.getY(0) - streamView.getY();
        }

        if (event.getPointerCount() == 1 && event.getActionIndex() == 0 &&
                (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS))
        {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_HOVER_ENTER:
                case MotionEvent.ACTION_HOVER_EXIT:
                case MotionEvent.ACTION_HOVER_MOVE:
                    if (event.getEventTime() - lastAbsTouchUpTime <= STYLUS_UP_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchUpX, 2) + Math.pow(eventY - lastAbsTouchUpY, 2)) <= STYLUS_UP_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch up and hover or touch down to allow more precise double-clicking
                        return;
                    }
                    break;

                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (event.getEventTime() - lastAbsTouchDownTime <= STYLUS_DOWN_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchDownX, 2) + Math.pow(eventY - lastAbsTouchDownY, 2)) <= STYLUS_DOWN_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch down and move or touch up to allow more precise double-clicking
                        return;
                    }
                    break;
            }
        }

        // We may get values slightly outside our view region on ACTION_HOVER_ENTER and ACTION_HOVER_EXIT.
        // Normalize these to the view size. We can't just drop them because we won't always get an event
        // right at the boundary of the view, so dropping them would result in our cursor never really
        // reaching the sides of the screen.
        eventX = Math.min(Math.max(eventX, 0), streamView.getWidth());
        eventY = Math.min(Math.max(eventY, 0), streamView.getHeight());

        conn.sendMousePosition((short)eventX, (short)eventY, (short)streamView.getWidth(), (short)streamView.getHeight());
    }

    @Override
    public boolean onGenericMotion(View view, MotionEvent event) {
        return handleMotionEvent(view, event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            // Tell the OS not to buffer input events for us
            //
            // NB: This is still needed even when we call the newer requestUnbufferedDispatch()!
            view.requestUnbufferedDispatch(event);
        }

        return handleMotionEvent(view, event);
    }

    @Override
    public void stageStarting(final String stage) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (spinner != null) {
                    spinner.setMessage(getResources().getString(R.string.conn_starting) + " " + stage);
                }
            }
        });
    }

    @Override
    public void stageComplete(String stage) {
    }

    private void showStreamInfo() {
        if (!connected || isFinishing() || isDestroyed()) return;
        cancelDesktopTouches();
        keyboardDismissed();
        if (desktopToolbar != null) {
            desktopToolbar.releaseTouches();
            desktopToolbar.hideVirtualKeyboard();
        }
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
        streamInfo.show(this, () -> decoderRenderer == null ? null : decoderRenderer.getStreamStatistics(),
                () -> getString(R.string.stream_info_targets, prefConfig.width, prefConfig.height,
                        streamTargetFps, getString(adaptiveBitrate != null ?
                                R.string.stream_info_automatic : R.string.stream_info_manual),
                        streamBitrateKbps / 1000.0,
                        getString(dataPolicy.isSavingData() ? R.string.stream_info_on : R.string.stream_info_off)));
    }

    private int currentBitrate() {
        return adaptiveBitrate != null ? adaptiveBitrate.getBitrateKbps() : dataPolicy.getCeilingKbps();
    }

    private void updateContinuityMonitoring() {
        boolean watch = connected && !bitrateRestarting && !imageTransfer && !isFinishing() &&
                (activityResumed || isInPictureInPictureMode());
        if (watch == continuityWatching) return;
        continuityWatching = watch;
        bitrateHandler.removeCallbacks(continuityMonitor);
        if (watch) {
            continuity.activate(SystemClock.uptimeMillis(), decoderRenderer.getLastRenderedFrameNumber());
            bitrateHandler.post(continuityMonitor);
        } else continuity.suspend();
    }

    private void checkStreamContinuity() {
        if (!continuityWatching || !connected || nativeStreamTerminated || bitrateRestarting || isFinishing() || isDestroyed()) return;
        com.limelight.binding.video.RenderedFrameTracker.Presentation frame = decoderRenderer.getLastPresentation();
        boolean captureConfirmed = remoteDisplays != null && remoteDisplays.readyAfterNetworkPause(continuity.pausedAt(), frame.frame);
        com.limelight.nvstream.StreamContinuity.Action action = continuity.observe(
                SystemClock.uptimeMillis(), frame.frame, frame.receivedAtMs, captureConfirmed);
        networkRouteChanged = continuity.routePending();
        setNetworkInputPaused(continuity.inputPaused());
        if (action == com.limelight.nvstream.StreamContinuity.Action.RECONNECT) {
            LimeLog.info("Stream stopped presenting fresh frames; recovering the connection");
            reconnectForBitrate(currentBitrate(), true);
            return;
        }
        bitrateHandler.postDelayed(continuityMonitor, 250);
    }

    private void setNetworkInputPaused(boolean paused) {
        if (networkInputPaused == paused) return;
        networkInputPaused = paused;
        if (paused) {
            cancelDesktopTouches(); keyboardDismissed();
            if (desktopToolbar != null) { desktopToolbar.releaseTouches(); desktopToolbar.hideVirtualKeyboard(); }
            if (voiceInput != null) voiceInput.end(false);
            ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(streamView.getWindowToken(), 0);
        }
        conn.setInputPaused(com.limelight.nvstream.InputPause.NETWORK, paused);
        if (activityResumed && !isInPictureInPictureMode()) Toast.makeText(this,
                paused ? R.string.stream_recovery_waiting : R.string.stream_recovery_resumed, Toast.LENGTH_SHORT).show();
    }

    private void showRecoveryFailureIfVisible() {
        if (!recoveryFailurePending || !activityResumed || isInPictureInPictureMode() || isFinishing() || isDestroyed()) return;
        recoveryFailurePending = false;
        new android.app.AlertDialog.Builder(this).setTitle(R.string.stream_recovery_title)
                .setMessage(R.string.stream_recovery_failed).setCancelable(false)
                .setPositiveButton(R.string.stream_recovery_retry, (dialog, which) -> {
                    recoveryBudget.reset(); bitrateRestarting = true; recreate();
                }).setNegativeButton(R.string.desktop_disconnect, (dialog, which) -> finish()).show();
    }

    private void onStreamNetworkChanged(com.limelight.nvstream.CellularDataPolicy.NetworkType type, long networkHandle) {
        if (isFinishing() || isDestroyed()) return;
        bitrateHandler.removeCallbacks(applyNetworkBudget);
        int oldCeiling = dataPolicy.getCeilingKbps();
        boolean changedNetworkType = streamNetworkType != type;
        boolean changedNetwork = streamNetworkHandle != networkHandle;
        streamNetworkHandle = networkHandle;
        streamNetworkType = type;
        dataPolicy.update(type);
        if (changedNetwork || changedNetworkType || oldCeiling != dataPolicy.getCeilingKbps()) {
            // Congestion observations from the old network are no longer useful.
            if (adaptiveBitrate != null) {
                adaptiveBitrate = new com.limelight.nvstream.AdaptiveBitrateController(
                        type == com.limelight.nvstream.CellularDataPolicy.NetworkType.UNKNOWN ?
                                Math.min(currentBitrate(), dataPolicy.getInitialBitrateKbps()) : dataPolicy.getInitialBitrateKbps(),
                        dataPolicy.getCeilingKbps(), prefConfig.height);
                if (connected) adaptiveBitrate.onConnected(SystemClock.uptimeMillis());
            }
            networkBudgetNotice |= oldCeiling != dataPolicy.getCeilingKbps();
        }
        if (changedNetwork) {
            networkRouteChanged = true;
            long frame = decoderRenderer == null ? 0 : decoderRenderer.getLastRenderedFrameNumber();
            continuity.networkChanged(SystemClock.uptimeMillis(), frame, networkHandle != 0);
            if (connected && continuity.inputPaused()) setNetworkInputPaused(true);
            if (com.limelight.computers.EmbeddedNetwork.isAddress(getIntent().getStringExtra(EXTRA_HOST)) &&
                    com.limelight.computers.EmbeddedNetwork.provider != null) {
                try { com.limelight.computers.EmbeddedNetwork.provider.restore(getApplicationContext()); }
                catch (RuntimeException error) { LimeLog.warning("Unable to request channel recovery"); }
            }
        }
        if (networkRouteChanged || currentBitrate() != streamBitrateKbps) {
            LimeLog.info("Stream network: " + type + "; bitrate limit " + dataPolicy.getCeilingKbps() + " Kbps");
            // Coalesce capability updates from a single Wi-Fi/mobile handover.
            bitrateHandler.postDelayed(applyNetworkBudget, 700);
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        RetainedStreamState state = new RetainedStreamState();
        state.policy = adaptiveBitrate;
        state.recoveryBudget = recoveryBudget;
        state.imagePaste = imagePaste;
        state.adjusting = bitrateRestarting;
        state.networkBudgetNotice = networkBudgetNotice;
        state.touchMode = touchModeBeforeGamePointer != null ? touchModeBeforeGamePointer : touchMode;
        if (desktopToolbar != null) {
            state.gameMode = desktopToolbar.isGameMode();
            state.expanded = desktopToolbar.isExpanded();
        }
        return state;
    }

    private void adjustBitrate(int bitrateKbps) {
        if (!connected || bitrateRestarting || liveBitratePending || isFinishing() || isDestroyed()) return;
        if (remoteBitrate == null) { reconnectForBitrate(bitrateKbps); return; }
        liveBitratePending = true;
        if (!remoteBitrate.request(bitrateKbps, (result, actualBudget) -> {
            liveBitratePending = false;
            if (!connected || bitrateRestarting || isFinishing() || isDestroyed()) return;
            switch (result) {
                case APPLIED:
                    streamBitrateKbps = actualBudget;
                    if (adaptiveBitrate != null) adaptiveBitrate.resetObservation();
                    LimeLog.info("Live bitrate applied at " + actualBudget + " Kbps without reconnecting");
                    break;
                case REJECTED:
                    if (actualBudget >= 500 && actualBudget <= 150000) streamBitrateKbps = actualBudget;
                    if (adaptiveBitrate != null) adaptiveBitrate.onRateRejected(streamBitrateKbps, SystemClock.uptimeMillis());
                    LimeLog.warning("Live bitrate request rejected; keeping the current connection");
                    break;
                case UNSUPPORTED:
                case UNCONFIRMED:
                    // Legacy encoders and an unconfirmed network request retain
                    // the established reconnect recovery path.
                    reconnectForBitrate(currentBitrate(), networkRouteChanged);
                    return;
            }
            if (networkRouteChanged || currentBitrate() != bitrateKbps) bitrateHandler.post(applyNetworkBudget);
            if (adaptiveBitrate != null) {
                bitrateHandler.removeCallbacks(bitrateMonitor);
                bitrateHandler.postDelayed(bitrateMonitor, 1_000);
            }
        })) {
            liveBitratePending = false;
            reconnectForBitrate(currentBitrate(), networkRouteChanged);
        }
    }

    private void reconnectForBitrate(int bitrateKbps) {
        reconnectForBitrate(bitrateKbps, false);
    }

    private void reconnectForBitrate(int bitrateKbps, boolean recoverRoute) {
        if (!connected || bitrateRestarting || isFinishing() || isDestroyed()) return;
        if (recoverRoute && !recoveryBudget.take(SystemClock.uptimeMillis())) {
            displayedFailureDialog = true;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            setInputGrabState(false);
            stopConnection(() -> { recoveryFailurePending = true; showRecoveryFailureIfVisible(); });
            return;
        }
        bitrateRestarting = true;
        displayedFailureDialog = true;
        LimeLog.info("Adaptive bitrate: reconnect at " + bitrateKbps + " Kbps; resolution and FPS unchanged");
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.releaseTouches();
        setInputGrabState(false);
        if (!isInPictureInPictureMode()) {
            spinner = SpinnerDialog.displayDialog(this,
                    getString(recoverRoute ? R.string.stream_recovery_title : R.string.adaptive_bitrate_adjusting),
                    recoverRoute ? getString(R.string.stream_recovery_connecting) : getString(R.string.adaptive_bitrate_reconnecting, bitrateKbps / 1000.0), true);
        }
        if (recoverRoute && com.limelight.computers.EmbeddedNetwork.provider != null) {
            try { com.limelight.computers.EmbeddedNetwork.provider.restore(getApplicationContext()); }
            catch (RuntimeException error) { LimeLog.warning("Unable to request channel recovery"); }
        }
        stopConnection(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (recoverRoute) {
                new Thread(() -> {
                    ComputerDetails route = null;
                    try {
                        route = com.limelight.computers.StreamRouteRecovery.select(getApplicationContext(),
                                getIntent().getStringExtra(EXTRA_PC_UUID), getIntent().getStringExtra(EXTRA_UNIQUEID));
                    } catch (Exception error) { LimeLog.warning("Stream route recovery did not find a reachable computer"); }
                    final ComputerDetails selected = route;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (selected != null) {
                            getIntent().putExtra(EXTRA_HOST, selected.activeAddress.address)
                                    .putExtra(EXTRA_PORT, selected.activeAddress.port)
                                    .putExtra(EXTRA_HTTPS_PORT, selected.httpsPort);
                        }
                        completeBitrateRestart();
                    });
                }, "ClipRelay stream route recovery").start();
            } else completeBitrateRestart();
        });
    }

    private void completeBitrateRestart() {
        if (isFinishing() || isDestroyed()) return;
        // Recreate inside the existing task, including PiP; keep the same card.
        if (activityResumed || isInPictureInPictureMode()) recreate();
        else bitrateRestartReady = true;
    }

    private void stopConnection() { stopConnection(null); }

    private void stopConnection(Runnable afterStop) {
        if (remoteDesktops != null) remoteDesktops.close();
        if (remoteClipboard != null) remoteClipboard.close();
        if (remotePrivacy != null) remotePrivacy.close();
        continuityWatching = false;
        continuity.suspend();
        bitrateHandler.removeCallbacks(continuityMonitor);
        if (remoteDisplays != null) remoteDisplays.close();
        if (remoteBitrate != null) remoteBitrate.close();
        liveBitratePending = false;
        if (voiceInput != null) voiceInput.pause();
        streamInfo.dismiss();
        resumeInputAfterPip = false;
        com.limelight.ui.LiveStreamSession.clear(this);
        if (applicationMonitor != null) applicationMonitor.setActive(false);
        keyboardDismissed();
        bitrateHandler.removeCallbacks(bitrateMonitor);
        bitrateHandler.removeCallbacks(applyNetworkBudget);
        cancelDesktopTouches();
        if (desktopToolbar != null) desktopToolbar.setConnected(false);
        if (connecting || connected) {
            connecting = connected = false;
            updatePipAutoEnter();

            controllerHandler.stop();

            // Update GameManager state to indicate we're no longer in game
            UiHelper.notifyStreamEnded(this);

            // Stop may take a few hundred ms to do some network I/O to tell
            // the server we're going away and clean up. Let it run in a separate
            // thread to keep things smooth for the UI. Inside moonlight-common,
            // we prevent another thread from starting a connection before and
            // during the process of stopping this one.
            new Thread() {
                public void run() {
                    conn.stop();
                    if (afterStop != null) runOnUiThread(afterStop);
                }
            }.start();
        }
    }

    private boolean handleModifierClick(View source, MotionEvent event) {
        if (modifierClick == null) return false;
        float x = event.getX(), y = event.getY();
        if (source != streamView) { x -= streamView.getX(); y -= streamView.getY(); }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            boolean inside = x >= 0 && y >= 0 && x < streamView.getWidth() && y < streamView.getHeight();
            if (!connected || !hasWindowFocus() || !modifierClick.down(event.getPointerId(0), x, y,
                    event.getEventTime(), inside)) return false;
            if (autoKeyboard != null) autoKeyboard.cancel();
            return true;
        }
        if (!modifierClick.isCaptured()) return false;
        if (!connected || !hasWindowFocus() || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            modifierClick.cancel();
        }
        if (action == MotionEvent.ACTION_MOVE) {
            // An out-and-back movement is a drag, even when delivered in a batched event.
            for (int i = 0; i < event.getHistorySize(); i++) {
                modifierClick.move(event.getPointerId(0), x + event.getHistoricalX(0, i) - event.getX(),
                        y + event.getHistoricalY(0, i) - event.getY());
            }
            modifierClick.move(event.getPointerId(0), x, y);
        }
        if (action == MotionEvent.ACTION_UP) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) modifierClick.cancel();
            modifierClick.up(event.getPointerId(0), x, y, event.getEventTime());
        }
        return true;
    }

    private void cancelDesktopTouches() {
        if (desktopNavigationTouch != null) desktopNavigationTouch.cancel();
        if (remoteDesktops != null) remoteDesktops.cancel();
        cancelRemoteTouches();
    }

    private void cancelRemoteTouches() {
        if (modifierClick != null) modifierClick.cancel();
        if (phoneTouch != null) phoneTouch.cancel();
        for (TouchContext touch : touchContextMap) if (touch != null) touch.cancelTouch();
    }

    private boolean canNavigateDesktop() {
        return connected && activityResumed && grabbedInput && hasWindowFocus() && !networkInputPaused
                && !bitrateRestarting && !imageTransfer && !isFinishing() && !isDestroyed() && !isInPictureInPictureMode()
                && desktopToolbar != null && !desktopToolbar.isGameMode() && !desktopToolbar.hasClickModifiers()
                && (remoteDisplays == null || !remoteDisplays.isSwitching());
    }

    private void navigateDesktop(int action) {
        if (!canNavigateDesktop()) return;
        switch (action) {
            case com.limelight.binding.input.touch.DesktopNavigationGesture.DESKTOP_PREVIOUS:
            case com.limelight.binding.input.touch.DesktopNavigationGesture.DESKTOP_NEXT:
                if (remoteDesktops != null) remoteDesktops.switchRelative(
                        action == com.limelight.binding.input.touch.DesktopNavigationGesture.DESKTOP_NEXT ? 1 : -1);
                break;
            case com.limelight.binding.input.touch.DesktopNavigationGesture.DISPLAY_PREVIOUS:
            case com.limelight.binding.input.touch.DesktopNavigationGesture.DISPLAY_NEXT:
                if (remoteDisplays != null) remoteDisplays.switchRelative(
                        action == com.limelight.binding.input.touch.DesktopNavigationGesture.DISPLAY_NEXT ? 1 : -1);
                break;
            case com.limelight.binding.input.touch.DesktopNavigationGesture.KEYBOARD_TAP:
                if (touchMode != TouchMode.PHONE) toggleKeyboard();
                break;
        }
    }

    private void setTouchMode(TouchMode mode, boolean persist) {
        keyboardDismissed();
        cancelDesktopTouches();
        threeFingerDownTime = 0;
        touchMode = mode;
        prefConfig.touchscreenTrackpad = mode == TouchMode.TRACKPAD;
        for (int i = 0; i < touchContextMap.length; i++) {
            touchContextMap[i] = prefConfig.touchscreenTrackpad
                    ? new RelativeTouchContext(conn, i, REFERENCE_HORIZ_RES, REFERENCE_VERT_RES, streamView, prefConfig)
                    : new AbsoluteTouchContext(conn, i, streamView);
        }
        if (persist) mode.save(this);
    }

    @Override
    public void stageFailed(final String stage, final int portFlags, final int errorCode) {
        // Perform a connection test if the failure could be due to a blocked port
        // This does network I/O, so don't do it on the main thread.
        final boolean embedded = com.limelight.computers.EmbeddedNetwork.isAddress(getIntent().getStringExtra(EXTRA_HOST));
        // Public GameStream port probes say nothing about an app-owned tunnel.
        final int portTestResult = embedded ? MoonBridge.ML_TEST_RESULT_INCONCLUSIVE :
                MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER, 443, portFlags);

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (spinner != null) {
                    spinner.dismiss();
                    spinner = null;
                }

                if (!displayedFailureDialog) {
                    displayedFailureDialog = true;
                    LimeLog.severe(stage + " failed: " + errorCode);

                    // If video initialization failed and the surface is still valid, display extra information for the user
                    if (stage.contains("video") && streamView.getHolder().getSurface().isValid()) {
                        Toast.makeText(Game.this, getResources().getText(R.string.video_decoder_init_failed), Toast.LENGTH_LONG).show();
                    }

                    String dialogText = getResources().getString(R.string.conn_error_msg) + " " + stage +" (error "+errorCode+")";

                    if (portFlags != 0) {
                        dialogText += "\n\n" + (embedded ? getString(R.string.embedded_stream_retry) :
                                getString(R.string.check_ports_msg) + "\n" + MoonBridge.stringifyPortFlags(portFlags, "\n"));
                    }

                    if (portTestResult != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && portTestResult != 0)  {
                        dialogText += "\n\n" + getResources().getString(R.string.nettest_text_blocked);
                    }

                    Dialog.displayDialog(Game.this, getResources().getString(R.string.conn_error_title), dialogText, true);
                }
            }
        });
    }

    @Override
    public void connectionTerminated(final int errorCode) {
        nativeStreamTerminated = true;
        if (bitrateRestarting || imageTransfer) return;
        if ((networkRouteChanged || networkInputPaused || errorCode == MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC ||
                errorCode == MoonBridge.ML_ERROR_NO_VIDEO_FRAME) && errorCode != MoonBridge.ML_ERROR_GRACEFUL_TERMINATION &&
                errorCode != MoonBridge.ML_ERROR_PROTECTED_CONTENT && errorCode != MoonBridge.ML_ERROR_FRAME_CONVERSION) {
            runOnUiThread(() -> {
                if (connected && !bitrateRestarting && !imageTransfer && !isFinishing() && !isDestroyed())
                    reconnectForBitrate(currentBitrate(), true);
            });
            return;
        }
        // Perform a connection test if the failure could be due to a blocked port
        // This does network I/O, so don't do it on the main thread.
        final int portFlags = MoonBridge.getPortFlagsFromTerminationErrorCode(errorCode);
        final boolean embedded = com.limelight.computers.EmbeddedNetwork.isAddress(getIntent().getStringExtra(EXTRA_HOST));
        final int portTestResult = embedded ? MoonBridge.ML_TEST_RESULT_INCONCLUSIVE :
                MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER,443, portFlags);

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                // Let the display go to sleep now
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

                // Stop processing controller input
                controllerHandler.stop();

                // Ungrab input
                setInputGrabState(false);

                if (!displayedFailureDialog) {
                    displayedFailureDialog = true;
                    LimeLog.severe("Connection terminated: " + errorCode);
                    stopConnection();

                    // Display the error dialog if it was an unexpected termination.
                    // Otherwise, just finish the activity immediately.
                    if (errorCode != MoonBridge.ML_ERROR_GRACEFUL_TERMINATION) {
                        String message;

                        if (portTestResult != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && portTestResult != 0) {
                            // If we got a blocked result, that supersedes any other error message
                            message = getResources().getString(R.string.nettest_text_blocked);
                        }
                        else {
                            switch (errorCode) {
                                case MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC:
                                    message = getResources().getString(R.string.no_video_received_error);
                                    break;

                                case MoonBridge.ML_ERROR_NO_VIDEO_FRAME:
                                    message = getResources().getString(R.string.no_frame_received_error);
                                    break;

                                case MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION:
                                case MoonBridge.ML_ERROR_PROTECTED_CONTENT:
                                    message = getResources().getString(R.string.early_termination_error);
                                    break;

                                case MoonBridge.ML_ERROR_FRAME_CONVERSION:
                                    message = getResources().getString(R.string.frame_conversion_error);
                                    break;

                                default:
                                    String errorCodeString;
                                    // We'll assume large errors are hex values
                                    if (Math.abs(errorCode) > 1000) {
                                        errorCodeString = Integer.toHexString(errorCode);
                                    }
                                    else {
                                        errorCodeString = Integer.toString(errorCode);
                                    }
                                    message = getResources().getString(R.string.conn_terminated_msg) + "\n\n" +
                                            getResources().getString(R.string.error_code_prefix) + " " + errorCodeString;
                                    break;
                            }
                        }

                        if (portFlags != 0) {
                            message += "\n\n" + (embedded ? getString(R.string.embedded_stream_retry) :
                                    getString(R.string.check_ports_msg) + "\n" + MoonBridge.stringifyPortFlags(portFlags, "\n"));
                        }

                        Dialog.displayDialog(Game.this, getResources().getString(R.string.conn_terminated_title),
                                message, true);
                    }
                    else {
                        finish();
                    }
                }
            }
        });
    }

    @Override
    public void connectionStatusUpdate(final int connectionStatus) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (prefConfig.disableWarnings || bitrateRestarting || isFinishing() || isDestroyed()) {
                    return;
                }

                if (connectionStatus == MoonBridge.CONN_STATUS_POOR) {
                    if (adaptiveBitrate != null && currentBitrate() > adaptiveBitrate.getFloorKbps()) {
                        notificationOverlayView.setText(getString(R.string.adaptive_bitrate_poor, currentBitrate() / 1000.0));
                    }
                    else if (currentBitrate() > 5000) {
                        notificationOverlayView.setText(getResources().getString(R.string.slow_connection_msg));
                    }
                    else {
                        notificationOverlayView.setText(getResources().getString(R.string.poor_connection_msg));
                    }

                    requestedNotificationOverlayVisibility = View.VISIBLE;
                }
                else if (connectionStatus == MoonBridge.CONN_STATUS_OKAY) {
                    requestedNotificationOverlayVisibility = View.GONE;
                }

                if (!isHidingOverlays) {
                    notificationOverlayView.setVisibility(requestedNotificationOverlayVisibility);
                }
            }
        });
    }

    @Override
    public void connectionStarted() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed() || displayedFailureDialog) {
                    stopConnection();
                    return;
                }
                // Reconnect to exactly this resolved session after a bitrate/network change.
                getIntent().putExtra(EXTRA_APP_ID, app.getAppId())
                        .putExtra(EXTRA_APP_NAME, app.getAppName())
                        .putExtra(EXTRA_APP_HDR, app.isHdrSupported())
                        .putExtra(EXTRA_DIRECT_DESKTOP, false);
                appName = app.getAppName();
                if (spinner != null) {
                    spinner.dismiss();
                    spinner = null;
                }

                connected = true;
                com.limelight.ui.LiveStreamSession.connected(Game.this);
                updateApplicationMonitor();
                connecting = false;
                if (adaptiveBitrate != null) {
                    adaptiveBitrate.onConnected(SystemClock.uptimeMillis());
                    bitrateHandler.removeCallbacks(bitrateMonitor);
                    bitrateHandler.postDelayed(bitrateMonitor, 1_000);
                }
                if (dataPolicy.isSavingData()) {
                    Toast.makeText(Game.this, R.string.cellular_data_saver_active, Toast.LENGTH_SHORT).show();
                } else if (networkBudgetNotice) {
                    Toast.makeText(Game.this, R.string.cellular_data_saver_restored, Toast.LENGTH_SHORT).show();
                } else if (rateWasAdjusted) {
                    Toast.makeText(Game.this, getString(R.string.adaptive_bitrate_changed,
                            currentBitrate() / 1000.0), Toast.LENGTH_SHORT).show();
                }
                networkBudgetNotice = false;
                if (desktopToolbar != null) desktopToolbar.setConnected(true);
                if (isInPictureInPictureMode()) {
                    if (desktopToolbar != null) desktopToolbar.setPictureInPicture(true);
                    setInputGrabState(false);
                    resumeInputAfterPip = true;
                }
                // A network change can arrive while the native handshake is still running.
                bitrateHandler.post(applyNetworkBudget);
                pasteUploadedImage();
                updatePipAutoEnter();

                // Hide the mouse cursor now after a short delay.
                // Doing it before dismissing the spinner seems to be undone
                // when the spinner gets displayed. On Android Q, even now
                // is too early to capture. We will delay a second to allow
                // the spinner to dismiss before capturing.
                Handler h = new Handler();
                h.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (connected && !bitrateRestarting && !isFinishing() && !isDestroyed()
                                && activityResumed && hasWindowFocus() && !isInPictureInPictureMode()) setInputGrabState(true);
                    }
                }, 500);

                // Keep the display on
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

                // Update GameManager state to indicate we're in game
                UiHelper.notifyStreamConnected(Game.this);

                hideSystemUi(1000);
            }
        });

        // Report this shortcut being used (off the main thread to prevent ANRs)
        ComputerDetails computer = new ComputerDetails();
        computer.name = pcName;
        computer.uuid = Game.this.getIntent().getStringExtra(EXTRA_PC_UUID);
        ShortcutHelper shortcutHelper = new ShortcutHelper(this);
        shortcutHelper.reportComputerShortcutUsed(computer);
        if (appName != null) {
            // This may be null if launched from the "Resume Session" PC context menu item
            shortcutHelper.reportGameLaunched(computer, app);
        }
    }

    @Override
    public void displayMessage(final String message) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(Game.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    public void displayTransientMessage(final String message) {
        if (!prefConfig.disableWarnings) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(Game.this, message, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    @Override
    public void rumble(short controllerNumber, short lowFreqMotor, short highFreqMotor) {
        LimeLog.info(String.format((Locale)null, "Rumble on gamepad %d: %04x %04x", controllerNumber, lowFreqMotor, highFreqMotor));

        controllerHandler.handleRumble(controllerNumber, lowFreqMotor, highFreqMotor);
    }

    @Override
    public void rumbleTriggers(short controllerNumber, short leftTrigger, short rightTrigger) {
        LimeLog.info(String.format((Locale)null, "Rumble on gamepad triggers %d: %04x %04x", controllerNumber, leftTrigger, rightTrigger));

        controllerHandler.handleRumbleTriggers(controllerNumber, leftTrigger, rightTrigger);
    }

    @Override
    public void setHdrMode(boolean enabled, byte[] hdrMetadata) {
        LimeLog.info("Display HDR mode: " + (enabled ? "enabled" : "disabled"));
        decoderRenderer.setHdrMode(enabled, hdrMetadata);
    }

    @Override
    public void setMotionEventState(short controllerNumber, byte motionType, short reportRateHz) {
        controllerHandler.handleSetMotionEventState(controllerNumber, motionType, reportRateHz);
    }

    @Override
    public void setControllerLED(short controllerNumber, byte r, byte g, byte b) {
        controllerHandler.handleSetControllerLED(controllerNumber, r, g, b);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (!surfaceCreated) {
            throw new IllegalStateException("Surface changed before creation!");
        }

        if (!attemptedConnection) {
            attemptedConnection = true;
            connecting = true;

            // Update GameManager state to indicate we're "loading" while connecting
            UiHelper.notifyStreamConnecting(Game.this);

            decoderRenderer.setRenderTarget(holder);
            conn.start(new AndroidAudioRenderer(Game.this, prefConfig.enableAudioFx),
                    decoderRenderer, Game.this);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        float desiredFrameRate;

        surfaceCreated = true;

        // Android will pick the lowest matching refresh rate for a given frame rate value, so we want
        // to report the true FPS value if refresh rate reduction is enabled. We also report the true
        // FPS value if there's no suitable matching refresh rate. In that case, Android could try to
        // select a lower refresh rate that avoids uneven pull-down (ex: 30 Hz for a 60 FPS stream on
        // a display that maxes out at 50 Hz).
        if (mayReduceRefreshRate() || desiredRefreshRate < prefConfig.fps) {
            desiredFrameRate = prefConfig.fps;
        }
        else {
            // Otherwise, we will pretend that our frame rate matches the refresh rate we picked in
            // prepareDisplayForRendering(). This will usually be the highest refresh rate that our
            // frame rate evenly divides into, which ensures the lowest possible display latency.
            desiredFrameRate = desiredRefreshRate;
        }

        // Tell the OS about our frame rate to allow it to adapt the display refresh rate appropriately
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // We want to change frame rate even if it's not seamless, since prepareDisplayForRendering()
            // will not set the display mode on S+ if it only differs by the refresh rate. It depends
            // on us to trigger the frame rate switch here.
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS);
        }
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
        }

        // Disable producer throttling on the underlying surface for reduced latency
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            holder.getSurface().setProducerThrottlingEnabled(false);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (!surfaceCreated) {
            throw new IllegalStateException("Surface destroyed before creation!");
        }

        if (attemptedConnection) {
            // Let the decoder know immediately that the surface is gone
            decoderRenderer.prepareForStop();

            if (connected) {
                stopConnection();
            }
        }
    }

    @Override
    public void mouseMove(int deltaX, int deltaY) {
        conn.sendMouseMove((short) deltaX, (short) deltaY);
    }

    @Override
    public void mouseButtonEvent(int buttonId, boolean down) {
        byte buttonIndex;

        switch (buttonId)
        {
        case EvdevListener.BUTTON_LEFT:
            buttonIndex = MouseButtonPacket.BUTTON_LEFT;
            break;
        case EvdevListener.BUTTON_MIDDLE:
            buttonIndex = MouseButtonPacket.BUTTON_MIDDLE;
            break;
        case EvdevListener.BUTTON_RIGHT:
            buttonIndex = MouseButtonPacket.BUTTON_RIGHT;
            break;
        case EvdevListener.BUTTON_X1:
            buttonIndex = MouseButtonPacket.BUTTON_X1;
            break;
        case EvdevListener.BUTTON_X2:
            buttonIndex = MouseButtonPacket.BUTTON_X2;
            break;
        default:
            LimeLog.warning("Unhandled button: "+buttonId);
            return;
        }

        if (down) {
            conn.sendMouseButtonDown(buttonIndex);
        }
        else {
            conn.sendMouseButtonUp(buttonIndex);
        }
    }

    @Override
    public void mouseVScroll(byte amount) {
        conn.sendMouseScroll(amount);
    }

    @Override
    public void mouseHScroll(byte amount) {
        conn.sendMouseHScroll(amount);
    }

    @Override
    public void keyboardEvent(boolean buttonDown, short keyCode) {
        short keyMap = keyboardTranslator.translate(keyCode, -1);
        if (keyMap != 0) {
            // handleSpecialKeys() takes the Android keycode
            if (handleSpecialKeys(keyCode, buttonDown)) {
                return;
            }

            if (buttonDown) {
                conn.sendKeyboardInput(keyMap, KeyboardPacket.KEY_DOWN, getModifierState(keyCode), (byte)0);
            }
            else {
                conn.sendKeyboardInput(keyMap, KeyboardPacket.KEY_UP, getModifierState(keyCode), (byte)0);
            }
        }
    }

    @Override
    public void onSystemUiVisibilityChange(int visibility) {
        // Don't do anything if we're not connected
        if (!connected) {
            return;
        }

        // This flag is set for all devices
        if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
            hideSystemUi(2000);
        }
        else if ((visibility & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) {
            hideSystemUi(2000);
        }
    }

    @Override
    public void onPerfUpdate(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                performanceOverlayView.setText(text);
                if (adaptiveBitrate != null) {
                    performanceOverlayView.append("\n" + getString(R.string.adaptive_bitrate_stats,
                            streamBitrateKbps / 1000.0));
                }
                if (dataPolicy.isSavingData()) performanceOverlayView.append("\n" +
                        getString(R.string.cellular_data_saver_active));
            }
        });
    }

    @Override
    public void onUsbPermissionPromptStarting() {
        // Disable PiP auto-enter while the USB permission prompt is on-screen. This prevents
        // us from entering PiP while the user is interacting with the OS permission dialog.
        suppressPipRefCount++;
        updatePipAutoEnter();
    }

    @Override
    public void onUsbPermissionPromptCompleted() {
        suppressPipRefCount--;
        updatePipAutoEnter();
    }

    @Override
    public boolean onKey(View view, int keyCode, KeyEvent keyEvent) {
        switch (keyEvent.getAction()) {
            case KeyEvent.ACTION_DOWN:
                return handleKeyDown(keyEvent);
            case KeyEvent.ACTION_UP:
                return handleKeyUp(keyEvent);
            case KeyEvent.ACTION_MULTIPLE:
                return handleKeyMultiple(keyEvent);
            default:
                return false;
        }
    }
}
