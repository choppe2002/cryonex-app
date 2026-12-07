package com.main;

import android.app.Application;
import android.content.Context;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

/**
 * Cryonex Application entrypoint initializing the embedded virtual container engine (Bcore)
 * for Non-Root sandboxed execution of supported game clients.
 */
public class CryonexApplication extends Application {
    public static volatile boolean virtualEngineReady = false;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        try {
            BlackBoxCore.get().doAttachBaseContext(base, new ClientConfiguration() {
                @Override
                public String getHostPackageName() {
                    return base.getPackageName();
                }

                @Override
                public boolean isEnableDaemonService() {
                    return false;
                }
            });
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            BlackBoxCore.get().doCreate();
            virtualEngineReady = true;
        } catch (Throwable t) {
            virtualEngineReady = false;
        }
    }
}
