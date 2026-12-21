package com.prashant977.orbit;

import android.app.Application;

/** Minimal Application: only crash logging. Heavy work stays lazy. */
public class OrbitApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        try { CrashLog.install(this); } catch (Throwable ignored) {}
    }
}
