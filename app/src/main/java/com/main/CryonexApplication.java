package com.main;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.os.Build;

import com.esp.ItemIconCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

/**
 * Cryonex Application entrypoint initializing the embedded virtual container engine (Bcore)
 * for Non-Root sandboxed execution of supported game clients.
 */
public class CryonexApplication extends Application {
    public static volatile boolean virtualEngineReady = false;
    public static volatile String virtualEngineError = "";

    public static File getCrashLogFile(Context ctx) {
        if (ctx == null) return null;
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        return new File(dir, "vspace_crash.txt");
    }

    public static void writeCrashLog(Context ctx, String source, Throwable t) {
        if (ctx == null || t == null) return;
        try {
            File f = getCrashLogFile(ctx);
            if (f == null) return;
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("Source: " + source);
            pw.println("SDK: " + Build.VERSION.SDK_INT + " (" + Build.VERSION.RELEASE + ") ABI: "
                    + (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?"));
            pw.println("Device: " + Build.MANUFACTURER + " " + Build.MODEL);
            t.printStackTrace(pw);
            pw.flush();
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(sw.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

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

                @Override
                public boolean isHideRoot() {
                    return true;
                }
            });
        } catch (Throwable t) {
            virtualEngineError = "attach: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            writeCrashLog(base, "attachBaseContext", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            BlackBoxCore.get().setExceptionHandler((thread, throwable) ->
                    writeCrashLog(CryonexApplication.this, "VirtualThread:" + thread.getName(), throwable));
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
            writeCrashLog(this, "onCreate", t);
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (FloatLogo.isRunning || Overlay.isRunning) {
            // Re-assert lmkd protection right as PUBG moves foreground or memory pressure rises
            RootShieldToolkit.protectProcessFromLmk(this);
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ItemIconCache.trimMemory();
        }
    }
}
