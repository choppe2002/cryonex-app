// CryonexApp/app/src/main/java/com/main/ShizukuShell.java
package com.main;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

/**
 * Executes privileged file operations using Root (`su`) or Non-Root Shizuku (`uid=2000` shell).
 */
public final class ShizukuShell {
    public static final class ExecResult {
        public final int exitCode;
        public final String output;
        public final String backend;

        public ExecResult(int exitCode, String output, String backend) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
            this.backend = backend;
        }

        public boolean ok() {
            return exitCode == 0;
        }
    }

    private ShizukuShell() {}

    public static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    public static ExecResult execRoot(String cmd) {
        return runProcess(new String[]{"su", "-c", cmd}, "root");
    }

    public static ExecResult execShizuku(String cmd) {
        if (!ShizukuController.canRunShell()) {
            return new ExecResult(-1, "Shizuku binder/permission unavailable", "shizuku");
        }
        Process proc = null;
        try {
            Method newProc = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProc.setAccessible(true);
            proc = (Process) newProc.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
            return collectProcess(proc, "shizuku");
        } catch (Throwable t) {
            return new ExecResult(-1, String.valueOf(t.getMessage()), "shizuku");
        } finally {
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    public static ExecResult execAuto(boolean hasRoot, String cmd) {
        if (ShizukuController.canRunShell()) {
            ExecResult sr = execShizuku(cmd);
            if (sr.ok()) return sr;
        }
        if (hasRoot) {
            return execRoot(cmd);
        }
        return execShizuku(cmd);
    }

    private static ExecResult runProcess(String[] argv, String backend) {
        Process proc = null;
        try {
            proc = Runtime.getRuntime().exec(argv);
            return collectProcess(proc, backend);
        } catch (Throwable t) {
            return new ExecResult(-1, String.valueOf(t.getMessage()), backend);
        } finally {
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static ExecResult collectProcess(Process proc, String backend) throws Exception {
        if (proc == null) return new ExecResult(-1, "null process", backend);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        }
        try (BufferedReader eb = new BufferedReader(
                new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = eb.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        }
        int code = proc.waitFor();
        return new ExecResult(code, sb.toString(), backend);
    }
}
