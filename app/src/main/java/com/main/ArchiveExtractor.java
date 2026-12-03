package com.main;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class ArchiveExtractor {
    public interface ProgressCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
    }

    private ArchiveExtractor() {}

    public static File extractAssetExecutable(Context ctx, String assetName, String outName) throws IOException {
        File outFile = new File(ctx.getFilesDir(), outName);
        File tmpFile = new File(ctx.getFilesDir(), outName + ".tmp");
        try (InputStream in = ctx.getAssets().open(assetName);
             FileOutputStream out = new FileOutputStream(tmpFile)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        if (outFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            outFile.delete();
        }
        if (!tmpFile.renameTo(outFile)) {
            throw new IOException("Failed to finalize extracted binary: " + outName);
        }
        //noinspection ResultOfMethodCallIgnored
        outFile.setExecutable(true, false);
        return outFile;
    }

    /**
     * Downloads a native ELF daemon binary from a remote GitHub Release or server URL,
     * validates the ELF header (0x7F 'E' 'L' 'F') before replacing the local binary, and marks it executable.
     */
    public static File downloadExecutable(Context ctx, String remoteUrl, String outName, ProgressCallback cb) throws IOException {
        HttpURLConnection conn = null;
        File tmpFile = new File(ctx.getFilesDir(), outName + ".dl.tmp");
        File outFile = new File(ctx.getFilesDir(), outName);
        try {
            URL url = new URL(remoteUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "CryonexApp/1.4");

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " for " + remoteUrl);
            }

            long total = conn.getContentLengthLong();
            long downloaded = 0;
            byte[] magic = new byte[4];
            int magicGot = 0;

            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmpFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (magicGot < 4) {
                        int copy = Math.min(4 - magicGot, n);
                        System.arraycopy(buf, 0, magic, magicGot, copy);
                        magicGot += copy;
                    }
                    out.write(buf, 0, n);
                    downloaded += n;
                    if (cb != null) {
                        int pct = (total > 0) ? (int) Math.min(100, (downloaded * 100L) / total) : -1;
                        cb.onProgress(pct, downloaded, total);
                    }
                }
            }

            // Validate ELF magic (0x7F 'E' 'L' 'F') so an HTML error page never overwrites the daemon
            if (magicGot < 4 || magic[0] != 0x7F || magic[1] != 'E' || magic[2] != 'L' || magic[3] != 'F') {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                throw new IOException("Downloaded file is not a valid ELF binary");
            }

            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            if (!tmpFile.renameTo(outFile)) {
                throw new IOException("Failed to install downloaded daemon");
            }
            //noinspection ResultOfMethodCallIgnored
            outFile.setExecutable(true, false);
            return outFile;
        } finally {
            if (conn != null) conn.disconnect();
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
        }
    }

    public static void extractZip(InputStream zipStream, File targetDir) throws IOException {
        if (!targetDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            targetDir.mkdirs();
        }
        String canonicalDest = targetDir.getCanonicalPath();
        try (ZipInputStream zis = new ZipInputStream(zipStream)) {
            ZipEntry entry;
            byte[] buf = new byte[16384];
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(targetDir, entry.getName());
                if (!out.getCanonicalPath().startsWith(canonicalDest)) {
                    throw new IOException("Blocked Zip Slip entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    }
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            fos.write(buf, 0, n);
                        }
                    }
                }
                zis.closeEntry();
            }
        }
    }
}
