package com.prashant977.orbit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.animation.ValueAnimator;
import android.graphics.PixelFormat;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.Toast;

/**
 * Floating Orbit orb, using the repo's own state artwork
 * (assets/orbit-states.png, extracted by scripts/extract-orb-assets.py).
 * Drag to move, tap to interrupt Orbit and talk, long-press to hide/stop (also stops
 * wake-word listening). Only started after overlay permission is granted.
 * State animation mirrors the Swift BuddyView: idle breathes, listening
 * pulses, thinking shimmers, asking (amber) stays still, speaking bounces.
 */
public class OverlayService extends Service {

    public static final String ACTION_RESIZE = "com.prashant977.orbit.RESIZE_ORB";
    public static final String ACTION_HIGHLIGHT = "com.prashant977.orbit.HIGHLIGHT";
    public static final String ACTION_CURSOR = "com.prashant977.orbit.CURSOR";
    public static final String ACTION_CAPTION = "com.prashant977.orbit.CAPTION";
    public static final String ACTION_CAPTIONS_OFF = "com.prashant977.orbit.CAPTIONS_OFF";
    public static final String EXTRA_CAPTION = "caption_text";
    public static final String EXTRA_X2 = "cursor_x2";
    public static final String EXTRA_Y2 = "cursor_y2";
    public static final String EXTRA_DURATION = "cursor_duration";
    public static final String EXTRA_X = "hl_x";
    public static final String EXTRA_Y = "hl_y";
    public static final String EXTRA_W = "hl_w";
    public static final String EXTRA_H = "hl_h";
    public static final String EXTRA_LABEL = "hl_label";
    private static volatile boolean running;
    public static boolean isRunning() { return running; }

    private WindowManager windowManager;
    private ImageView orb;
    private ValueAnimator pulse;
    private final com.prashant977.orbit.engine.OrbStateBus.Listener stateListener =
            this::applyState;
    private WindowManager.LayoutParams params;
    private android.widget.TextView highlightView;
    private android.widget.TextView cursorView;
    private android.widget.TextView captionView;
    private final android.os.Handler captionHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable captionHideRunnable;
    private ValueAnimator cursorAnimator;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (prefs, key) -> {
                if (OrbitPrefs.KEY_ORB_SIZE_DP.equals(key)) applyOrbSize();
                if ("orb_captions".equals(key)
                        && !OrbitPrefs.captionsEnabled(OverlayService.this)) {
                    hideCaption();
                }
            };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        startAsForeground();
        if (orb == null) showOrb();
        applyOrbSize();
        if (intent != null && ACTION_RESIZE.equals(intent.getAction())) {
            return START_STICKY;
        }
        if (intent != null && ACTION_CURSOR.equals(intent.getAction())) {
            showCursor(intent.getIntExtra(EXTRA_X, 0),
                    intent.getIntExtra(EXTRA_Y, 0),
                    intent.getIntExtra(EXTRA_X2, -1),
                    intent.getIntExtra(EXTRA_Y2, -1),
                    intent.getStringExtra(EXTRA_LABEL),
                    intent.getLongExtra(EXTRA_DURATION, 650));
            return START_STICKY;
        }
        if (intent != null && ACTION_CAPTIONS_OFF.equals(intent.getAction())) {
            hideCaption();
            return START_STICKY;
        }
        if (intent != null && ACTION_CAPTION.equals(intent.getAction())) {
            if (OrbitPrefs.captionsEnabled(this)) {
                showCaption(intent.getStringExtra(EXTRA_CAPTION));
            }
            return START_STICKY;
        }
        if (intent != null && ACTION_HIGHLIGHT.equals(intent.getAction())) {
            showHighlight(intent.getIntExtra(EXTRA_X, 0),
                    intent.getIntExtra(EXTRA_Y, 0),
                    intent.getIntExtra(EXTRA_W, 120),
                    intent.getIntExtra(EXTRA_H, 60),
                    intent.getStringExtra(EXTRA_LABEL));
            return START_STICKY;
        }
        com.prashant977.orbit.engine.OrbStateBus.addListener(stateListener);
        applyState(com.prashant977.orbit.engine.OrbStateBus.current());
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            OrbitPrefs.get(this).unregisterOnSharedPreferenceChangeListener(prefsListener);
        } catch (Exception ignored) {}
        com.prashant977.orbit.engine.OrbStateBus.removeListener(stateListener);
        if (pulse != null) pulse.cancel();
        if (cursorAnimator != null) cursorAnimator.cancel();
        if (cursorView != null && windowManager != null) {
            try { windowManager.removeView(cursorView); } catch (Exception ignored) {}
            cursorView = null;
        }
        hideCaption();
        if (highlightView != null && windowManager != null) {
            try { windowManager.removeView(highlightView); } catch (Exception ignored) {}
            highlightView = null;
        }
        if (orb != null && windowManager != null) {
            try { windowManager.removeView(orb); } catch (Exception ignored) {}
            orb = null;
        }
        super.onDestroy();
    }

    private void startAsForeground() {
        String channelId = "orbit_orb";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "Orbit orb", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle("Orbit is here")
                .setContentText("Tap the orb to talk. Long-press the orb to hide it.")
                .setSmallIcon(R.drawable.orb_idle)
                .setContentIntent(pending)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, notification);
        }
    }

    private void applyState(com.prashant977.orbit.engine.OrbState state) {
        if (orb == null) return;
        orb.setImageResource(state.drawableRes);
        orb.setContentDescription("Orbit orb, " + state.label
                + ". Tap to open Orbit. Long press to hide.");
        if (pulse != null) pulse.cancel();
        if (cursorAnimator != null) cursorAnimator.cancel();
        if (cursorView != null && windowManager != null) {
            try { windowManager.removeView(cursorView); } catch (Exception ignored) {}
            cursorView = null;
        }
        hideCaption();
        if (highlightView != null && windowManager != null) {
            try { windowManager.removeView(highlightView); } catch (Exception ignored) {}
            highlightView = null;
        }
        orb.setScaleX(1f); orb.setScaleY(1f); orb.setAlpha(1f); orb.setRotation(0f);
        float from = 1f, to = 1.04f;
        long duration = 1800; // idle breath, cf. Buddy breathPeriod 3.6 s
        switch (state) {
            case LISTENING: to = 1.14f; duration = 600; break;
            case THINKING: to = 1.08f; duration = 550; break;
            case SPEAKING: to = 1.10f; duration = 420; break;
            case ASKING: to = 1.02f; duration = 1400; break; // amber and still
            default: break;
        }
        pulse = ValueAnimator.ofFloat(from, to);
        pulse.setDuration(duration);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setInterpolator(new AccelerateDecelerateInterpolator());
        pulse.addUpdateListener(a -> {
            float v = (Float) a.getAnimatedValue();
            if (orb == null) return;
            orb.setScaleX(v);
            orb.setScaleY(v);
            if (state == com.prashant977.orbit.engine.OrbState.THINKING) {
                orb.setRotation((v - 1f) * 90f); // shimmer-like sway
            }
        });
        pulse.start();
    }

    private void showOrb() {
        try {
            OrbitPrefs.get(this).registerOnSharedPreferenceChangeListener(prefsListener);
        } catch (Exception ignored) {}
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        orb = new ImageView(this);
        orb.setImageResource(R.drawable.orb_idle);
        orb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        orb.setContentDescription("Orbit orb. Tap to open Orbit. Long press to hide.");

        int size = dp(OrbitPrefs.orbSizeDp(this));
        params = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(16);
        params.y = dp(160);

        orb.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private long downAt;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = params.x;
                        startY = params.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        downAt = System.currentTimeMillis();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int dy = (int) (event.getRawY() - touchY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                        params.x = startX + dx;
                        params.y = startY + dy;
                        windowManager.updateViewLayout(orb, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        long held = System.currentTimeMillis() - downAt;
                        if (!moved && held >= 650) {
                            Toast.makeText(OverlayService.this,
                                    "Orbit orb hidden. Wake word stopped too.",
                                    Toast.LENGTH_SHORT).show();
                            OrbitPrefs.setWakeEnabled(OverlayService.this, false);
                            stopService(new Intent(OverlayService.this,
                                    WakeWordService.class));
                            com.prashant977.orbit.engine.OrbStateBus.set(
                                    com.prashant977.orbit.engine.OrbState.IDLE);
                            stopSelf();
                        } else if (!moved) {
                            // Immediate feedback before activity transition:
                            // orb pulses and toast confirms the tap landed.
                            orb.setAlpha(0.65f);
                            orb.animate().scaleX(1.25f).scaleY(1.25f)
                                    .setDuration(120)
                                    .withEndAction(() -> {
                                        if (orb != null) {
                                            orb.setAlpha(1f);
                                            orb.setScaleX(1f);
                                            orb.setScaleY(1f);
                                        }
                                    }).start();
                            Toast.makeText(OverlayService.this,
                                    "Orbit: sun raha hun / cancel…",
                                    Toast.LENGTH_SHORT).show();
                            com.prashant977.orbit.engine.TaskTrace.log(
                                    "floating orb tap");
                            Intent open = new Intent(OverlayService.this, MainActivity.class);
                            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            open.putExtra(MainActivity.EXTRA_INTERRUPT, true);
                            startActivity(open);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        windowManager.addView(orb, params);
    }

    /** Point-out ring + label for ~3.5s. Highlight only, never taps. */
    private void showHighlight(int x, int y, int w, int h, String label) {
        try {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            }
            if (highlightView != null) {
                try { windowManager.removeView(highlightView); }
                catch (Exception ignored) {}
            }
            android.widget.TextView ring = new android.widget.TextView(this);
            ring.setText(label == null ? "" : "  " + label + "  ");
            ring.setTextColor(android.graphics.Color.WHITE);
            ring.setTextSize(13);
            ring.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(3), android.graphics.Color.rgb(255, 138, 214));
            bg.setColor(android.graphics.Color.argb(40, 255, 138, 214));
            ring.setBackground(bg);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    Math.max(w + dp(16), dp(90)),
                    Math.max(h + dp(28), dp(56)),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, x - dp(8));
            lp.y = Math.max(0, y - dp(24));
            highlightView = ring;
            windowManager.addView(ring, lp);
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> {
                        try {
                            if (highlightView == ring) {
                                windowManager.removeView(ring);
                                highlightView = null;
                            }
                        } catch (Exception ignored) {}
                    }, 3_500);
        } catch (Exception ignored) {}
    }

    /** Caption bubble near orb (v2.4): heard/reply/status, auto-hide. */
    private void showCaption(String text) {
        if (text == null || text.trim().isEmpty()) return;
        try {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            }
            hideCaption();
            String clean = text.trim().replaceAll("\\s+", " ");
            if (clean.length() > 220) clean = clean.substring(0, 217) + "…";
            android.widget.TextView caption = new android.widget.TextView(this);
            caption.setText(clean);
            caption.setTextColor(android.graphics.Color.WHITE);
            caption.setTextSize(14);
            caption.setPadding(dp(12), dp(8), dp(12), dp(8));
            caption.setMaxLines(4);
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(16));
            bg.setStroke(dp(1), android.graphics.Color.rgb(121, 216, 242));
            bg.setColor(android.graphics.Color.argb(225, 11, 20, 37));
            caption.setBackground(bg);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int width = Math.min(dp(300), dm.widthPixels - dp(24));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    width, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            int orbX = params == null ? dp(16) : params.x;
            int orbY = params == null ? dp(160) : params.y;
            int orbSize = params == null ? dp(60) : params.width;
            lp.x = Math.max(dp(8), Math.min(orbX, dm.widthPixels - width - dp(8)));
            // Below orb normally; above when orb is near bottom.
            lp.y = orbY + orbSize + dp(120) < dm.heightPixels
                    ? orbY + orbSize + dp(8)
                    : Math.max(dp(8), orbY - dp(110));
            captionView = caption;
            windowManager.addView(caption, lp);
            captionHideRunnable = this::hideCaption;
            captionHandler.postDelayed(captionHideRunnable, 4_500);
        } catch (Exception ignored) {}
    }

    private void hideCaption() {
        if (captionHideRunnable != null) {
            captionHandler.removeCallbacks(captionHideRunnable);
            captionHideRunnable = null;
        }
        if (captionView != null && windowManager != null) {
            try { windowManager.removeView(captionView); }
            catch (Exception ignored) {}
        }
        captionView = null;
    }

    /**
     * Visual cursor (v2.4): animates to the touch target before the
     * Accessibility gesture runs, follows swipe/drag path, pulses on
     * arrival. Not touchable, so it never blocks the real gesture.
     */
    private void showCursor(int x, int y, int x2, int y2,
                            String label, long durationMs) {
        try {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            }
            if (cursorAnimator != null) cursorAnimator.cancel();
            if (cursorView != null) {
                try { windowManager.removeView(cursorView); }
                catch (Exception ignored) {}
            }
            android.widget.TextView cursor = new android.widget.TextView(this);
            cursor.setText(label == null || label.isEmpty()
                    ? "➤" : "➤ " + label);
            cursor.setTextColor(android.graphics.Color.WHITE);
            cursor.setTextSize(15);
            cursor.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            bg.setStroke(dp(3), android.graphics.Color.rgb(121, 216, 242));
            bg.setColor(android.graphics.Color.argb(170, 255, 138, 214));
            cursor.setBackground(bg);
            int size = dp(54);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            int startX = orb != null && params != null
                    ? params.x + params.width / 2 : x;
            int startY = orb != null && params != null
                    ? params.y + params.height / 2 : y;
            lp.x = Math.max(0, startX - size / 2);
            lp.y = Math.max(0, startY - size / 2);
            cursorView = cursor;
            windowManager.addView(cursor, lp);
            int endX = x2 >= 0 ? x2 : x;
            int endY = y2 >= 0 ? y2 : y;
            cursorAnimator = ValueAnimator.ofFloat(0f, 1f);
            cursorAnimator.setDuration(Math.max(250,
                    Math.min(1600, durationMs)));
            cursorAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
            cursorAnimator.addUpdateListener(a -> {
                float f = (Float) a.getAnimatedValue();
                // First 65%: orb -> target. Rest: target -> swipe end.
                int cx, cy;
                if (f < 0.65f) {
                    float g = f / 0.65f;
                    cx = Math.round(startX + (x - startX) * g);
                    cy = Math.round(startY + (y - startY) * g);
                } else {
                    float g = (f - 0.65f) / 0.35f;
                    cx = Math.round(x + (endX - x) * g);
                    cy = Math.round(y + (endY - y) * g);
                }
                lp.x = Math.max(0, cx - size / 2);
                lp.y = Math.max(0, cy - size / 2);
                float pulseScale = f > 0.9f ? 1.25f : 1f;
                cursor.setScaleX(pulseScale);
                cursor.setScaleY(pulseScale);
                try { windowManager.updateViewLayout(cursor, lp); }
                catch (Exception ignored) {}
            });
            cursorAnimator.start();
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> {
                        try {
                            if (cursorView == cursor) {
                                windowManager.removeView(cursor);
                                cursorView = null;
                            }
                        } catch (Exception ignored) {}
                    }, Math.max(900, Math.min(2400, durationMs + 700)));
        } catch (Exception ignored) {}
    }

    /** Apply the persisted orb size live, keeping the orb on screen. */
    private void applyOrbSize() {
        if (orb == null || params == null || windowManager == null) return;
        int size = dp(OrbitPrefs.orbSizeDp(this));
        if (params.width == size && params.height == size) return;
        params.width = size;
        params.height = size;
        try {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            params.x = Math.max(0, Math.min(params.x, dm.widthPixels - size));
            params.y = Math.max(0, Math.min(params.y, dm.heightPixels - size));
            windowManager.updateViewLayout(orb, params);
        } catch (Exception ignored) {}
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
