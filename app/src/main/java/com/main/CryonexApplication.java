package com.main;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.os.Build;

import com.esp.ItemIconCache;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

/**
 * Cryonex Application entrypoint.
 * Initializes the embedded virtual container engine (Bcore) ONLY when Non-Root mode
 * is active or inside a virtual sub-process (:black / :p*), saving ~60-80MB RAM and
 * preventing background :black process overhead in Root mode.
 */
public class CryonexApplication extends Application {
    public static volatile boolean virtualEngineReady = false;
    public static volatile String virtualEngineError = "";
    private static volatile boolean blackBoxAttached = false;
    private static volatile boolean blackBoxCreated = false;

    private static String readProcName() {
        try (FileInputStream fis = new FileInputStream("/proc/self/cmdline")) {
            byte[] buf = new byte[128];
            int n = fis.read(buf);
            if (n > 0) {
                int len = 0;
                while (len < n && buf[len] != 0) len++;
                return new String(buf, 0, len, StandardCharsets.UTF_8).trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static boolean shouldBootVirtualEngine(Context base) {
        String proc = readProcName();
        if (proc.contains(":")) return true; // :black or :p* sub-processes always need Bcore
        if (base == null) return false;
        try {
            int savedMode = base.getSharedPreferences("cryonex_v14_cfg", Context.MODE_PRIVATE)
                    .getInt("execMode", CryonexConfig.MODE_ROOT);
            return savedMode == CryonexConfig.MODE_VM;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static synchronized void ensureVirtualEngineReady(Context ctx) {
        if (ctx == null || (blackBoxAttached && blackBoxCreated && virtualEngineReady)) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        try {
            if (!blackBoxAttached) {
                BlackBoxCore.get().doAttachBaseContext(app, new ClientConfiguration() {
                    @Override
                    public String getHostPackageName() {
                        return app.getPackageName();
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
                blackBoxAttached = true;
            }
            if (!blackBoxCreated) {
                BlackBoxCore.get().setExceptionHandler((thread, throwable) ->
                        writeCrashLog(app, "VirtualThread:" + thread.getName(), throwable));
                BlackBoxCore.get().doCreate();
                blackBoxCreated = true;
            }
            virtualEngineReady = (BlackBoxCore.getContext() != null);
            if (virtualEngineReady) virtualEngineError = "";
        } catch (Throwable t) {
            virtualEngineReady = false;
            virtualEngineError = "lazyInit: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            writeCrashLog(app, "ensureVirtualEngineReady", t);
        }
    }

    public static File getCrashLogFile(Context ctx) {
        if (ctx == null) return null;
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        return new File(dir, "vspace_crash.txt");
    }

    public static void writeCrashLog(Context ctx, String source, Throwable t) {
        if (ctx == null || t == null) return;
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("Source: " + source);
            pw.println("SDK: " + Build.VERSION.SDK_INT + " (" + Build.VERSION.RELEASE + ") ABI: "
                    + (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?"));
            pw.println("Device: " + Build.MANUFACTURER + " " + Build.MODEL);
            t.printStackTrace(pw);
            pw.flush();
            byte[] data = sw.toString().getBytes(StandardCharsets.UTF_8);

            File f = getCrashLogFile(ctx);
            boolean written = false;
            if (f != null) {
                try (FileOutputStream fos = new FileOutputStream(f, false)) {
                    fos.write(data);
                    written = true;
                } catch (Throwable ignored) {}
            }
            if (!written && ctx.getFilesDir() != null) {
                File fallback = new File(ctx.getFilesDir(), "vspace_crash.txt");
                try (FileOutputStream fos = new FileOutputStream(fallback, false)) {
                    fos.write(data);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        if (!shouldBootVirtualEngine(base)) {
            return;
        }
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
            blackBoxAttached = true;
        } catch (Throwable t) {
            virtualEngineError = "attach: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            writeCrashLog(base, "attachBaseContext", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!blackBoxAttached && !shouldBootVirtualEngine(this)) {
            return;
        }
        try {
            if (!blackBoxAttached) {
                ensureVirtualEngineReady(this);
                return;
            }
            BlackBoxCore.get().setExceptionHandler((thread, throwable) ->
                    writeCrashLog(CryonexApplication.this, "VirtualThread:" + thread.getName(), throwable));
            BlackBoxCore.get().doCreate();
            blackBoxCreated = true;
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
