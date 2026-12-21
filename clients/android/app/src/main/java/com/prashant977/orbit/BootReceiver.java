package com.prashant977.orbit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Restores Always Listening after reboot/update when the user had enabled
 * it. Android may refuse a microphone foreground service started from boot
 * on some builds; that failure is logged by the service and Orbit also
 * resumes listening next time the app is opened. Nothing starts unless the
 * user opted in once (wake_enabled pref, off by default).
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!OrbitPrefs.wakeEnabled(context) || OrbitPrefs.alwaysPaused(context)) return;
        try {
            Intent service = new Intent(context, WakeWordService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
            else context.startService(service);
        } catch (Exception ignored) {
            // Background mic FGS restrictions: app-open resume covers this.
        }
    }
}
