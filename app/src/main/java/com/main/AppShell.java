package com.main;

import android.app.Application;
import android.content.ComponentCallbacks2;

import com.esp.ItemIconCache;

/**
 * Aurora Root-Only Application entrypoint.
 * Lightweight with zero virtual-container background process overhead.
 */
public class AppShell extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            try {
                ItemIconCache.trimMemory();
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        try {
            ItemIconCache.trimMemory();
        } catch (Throwable ignored) {}
    }
}
