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
    public static volatile String virtualEngineError = "";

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
        } catch (Throwable t) {
            virtualEngineError = "attach: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            BlackBoxCore.get().doCreate();
            virtualEngineReady = (BlackBoxCore.getContext() != null);
            if (virtualEngineReady) {
                virtualEngineError = "";
            } else if (virtualEngineError.isEmpty()) {
                virtualEngineError = "BlackBoxCore context null after init";
            }
        } catch (Throwable t) {
            virtualEngineReady = false;
            virtualEngineError = "create: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }
}
