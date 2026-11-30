package com.esp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.io.DataInputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class ESPView extends View {
    // Visuals settings
    public static volatile boolean showBox = true;
    public static volatile boolean cornerBox = true;
    public static volatile boolean showSkeleton = true;
    public static volatile boolean showLine = true;
    public static volatile boolean lineFromBottom = false;
    public static volatile boolean showHead = true;
    public static volatile boolean showHealth = true;
    public static volatile boolean showDistance = true;
    public static volatile float maxDistance = 400f;

    // Misc settings
    public static volatile boolean showCrosshair = false;
    public static volatile boolean crosshairCross = true;
    public static volatile float crosshairSize = 10f;
    public static volatile boolean showStatus = true;

    private static final int PORT = 27015;
    private static final int MAGIC = 0x43584553;
    private static final int MAX_PLAYERS = 64;
    private static final int PLAYER_BYTES = 28;
    private static final int PACKET_BYTES = 12 + (MAX_PLAYERS * PLAYER_BYTES);

    private static final class Player {
        float x, y, h, health, dist;
        int team;
        boolean isBot;
    }

    private static final class FrameBuffer {
        final Player[] players = new Player[MAX_PLAYERS];
        int count = 0;
        int status = -1;
        FrameBuffer() {
            for (int i = 0; i < MAX_PLAYERS; i++) players[i] = new Player();
        }
    }

    // Double-buffered snapshots: socket thread fills backBuf and atomically swaps frontBuf (ZERO blinking!)
    private final FrameBuffer bufA = new FrameBuffer();
    private final FrameBuffer bufB = new FrameBuffer();
    private volatile FrameBuffer frontBuf = bufA;
    private volatile boolean running = true;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int mFps = 0;
    private int mFpsCounter = 0;
    private long mFpsTime = 0L;

    public ESPView(Context context) {
        super(context);

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2.6f);
        boxPaint.setColor(Color.WHITE);

        skelPaint.setStyle(Paint.Style.STROKE);
        skelPaint.setStrokeWidth(2.2f);
        skelPaint.setColor(Color.parseColor("#FFE2E6EE"));

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(1.6f);
        linePaint.setColor(Color.parseColor("#B0C0C5CE"));

        headPaint.setStyle(Paint.Style.STROKE);
        headPaint.setStrokeWidth(2.2f);
        headPaint.setColor(Color.WHITE);

        healthBgPaint.setStyle(Paint.Style.FILL);
        healthBgPaint.setColor(Color.parseColor("#AA0D0D0F"));

        healthPaint.setStyle(Paint.Style.FILL);
        healthPaint.setColor(Color.parseColor("#FF4ADE80"));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(26f);
        textPaint.setFakeBoldText(true);
        textPaint.setShadowLayer(4f, 0f, 0f, Color.BLACK);

        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(2.4f);
        crossPaint.setColor(Color.WHITE);

        startSocketReader();
    }

    private void startSocketReader() {
        new Thread(() -> {
            byte[] buf = new byte[PACKET_BYTES];
            while (running) {
                try (Socket s = new Socket("127.0.0.1", PORT)) {
                    s.setTcpNoDelay(true);
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    while (running) {
                        in.readFully(buf);
                        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                        if (bb.getInt() != MAGIC) continue;

                        FrameBuffer back = (frontBuf == bufA) ? bufB : bufA;
                        back.status = bb.getInt();
                        int cnt = Math.min(Math.max(bb.getInt(), 0), MAX_PLAYERS);
                        for (int i = 0; i < cnt; i++) {
                            Player p = back.players[i];
                            p.x = bb.getFloat();
                            p.y = bb.getFloat();
                            p.h = bb.getFloat();
                            p.health = bb.getFloat();
                            p.dist = bb.getFloat();
                            p.team = bb.getInt();
                            p.isBot = bb.get() != 0;
                            bb.get(); bb.get(); bb.get();
                        }
                        back.count = cnt;
                        frontBuf = back; // Atomic swap — UI thread never sees a partial frame
                        postInvalidateOnAnimation();
                    }
                } catch (Exception e) {
                    FrameBuffer back = (frontBuf == bufA) ? bufB : bufA;
                    back.status = -1;
                    back.count = 0;
                    frontBuf = back;
                    postInvalidateOnAnimation();
                    try { Thread.sleep(200L); } catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    public void shutdown() {
        running = false;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = SystemClock.uptimeMillis();
        if (now - mFpsTime > 1000L) {
            mFpsTime = now;
            mFps = mFpsCounter;
            mFpsCounter = 0;
        } else {
            mFpsCounter++;
        }

        FrameBuffer snap = frontBuf;
        float w = getWidth();
        float h = getHeight();

        if (showStatus) {
            String statusText;
            switch (snap.status) {
                case 0:  statusText = "CRYONEX • LIVE (" + snap.count + ") • " + mFps + " FPS"; break;
                case 1:  statusText = "CRYONEX • OFFSETS UNSET"; break;
                case 2:  statusText = "CRYONEX • WAITING FOR PUBG"; break;
                case 3:  statusText = "CRYONEX • WAITING FOR libUE4.so"; break;
                case 4:  statusText = "CRYONEX • SYNCING CAMERA..."; break;
                default: statusText = "CRYONEX • CONNECTING DAEMON..."; break;
            }
            canvas.drawText(statusText, 36f, 64f, textPaint);
        }

        if (showCrosshair) {
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float sz = crosshairSize;
            if (crosshairCross) {
                canvas.drawLine(cx - sz, cy, cx + sz, cy, crossPaint);
                canvas.drawLine(cx, cy - sz, cx, cy + sz, crossPaint);
            } else {
                crossPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, Math.max(3f, sz * 0.4f), crossPaint);
                crossPaint.setStyle(Paint.Style.STROKE);
            }
        }

        float lineOriginX = w * 0.5f;
        float lineOriginY = lineFromBottom ? h : 0f;
        int cnt = snap.count;
        for (int i = 0; i < cnt; i++) {
            Player p = snap.players[i];
            if (p.dist > maxDistance) continue;

            float boxW = p.h * 0.5f;
            float left = p.x - boxW * 0.5f;
            float right = p.x + boxW * 0.5f;
            float top = p.y;
            float bottom = p.y + p.h;

            if (showLine) {
                canvas.drawLine(lineOriginX, lineOriginY, p.x, lineFromBottom ? bottom : top, linePaint);
            }
            if (showBox) {
                boxPaint.setColor(p.isBot ? Color.parseColor("#FFC0C5CE") : Color.WHITE);
                if (cornerBox) {
                    float cLen = Math.min(boxW, p.h) * 0.28f;
                    canvas.drawLine(left, top, left + cLen, top, boxPaint);
                    canvas.drawLine(left, top, left, top + cLen, boxPaint);
                    canvas.drawLine(right, top, right - cLen, top, boxPaint);
                    canvas.drawLine(right, top, right, top + cLen, boxPaint);
                    canvas.drawLine(left, bottom, left + cLen, bottom, boxPaint);
                    canvas.drawLine(left, bottom, left, bottom - cLen, boxPaint);
                    canvas.drawLine(right, bottom, right - cLen, bottom, boxPaint);
                    canvas.drawLine(right, bottom, right, bottom - cLen, boxPaint);
                } else {
                    canvas.drawRect(left, top, right, bottom, boxPaint);
                }
            }
            if (showSkeleton) {
                float headY = top + p.h * 0.11f;
                float neckY = top + p.h * 0.20f;
                float pelvisY = top + p.h * 0.54f;
                float kneeY = top + p.h * 0.77f;
                float shW = boxW * 0.34f;
                float hipW = boxW * 0.20f;
                float handY = top + p.h * 0.48f;
                // Spine
                canvas.drawLine(p.x, headY, p.x, pelvisY, skelPaint);
                // Shoulders & Arms
                canvas.drawLine(p.x - shW, neckY, p.x + shW, neckY, skelPaint);
                canvas.drawLine(p.x - shW, neckY, p.x - shW * 1.15f, handY, skelPaint);
                canvas.drawLine(p.x + shW, neckY, p.x + shW * 1.15f, handY, skelPaint);
                // Legs
                canvas.drawLine(p.x, pelvisY, p.x - hipW, kneeY, skelPaint);
                canvas.drawLine(p.x - hipW, kneeY, p.x - hipW * 1.1f, bottom, skelPaint);
                canvas.drawLine(p.x, pelvisY, p.x + hipW, kneeY, skelPaint);
                canvas.drawLine(p.x + hipW, kneeY, p.x + hipW * 1.1f, bottom, skelPaint);
            }
            if (showHead) {
                float headR = Math.max(4f, p.h * 0.085f);
                canvas.drawCircle(p.x, top + headR * 1.25f, headR, headPaint);
            }
            if (showHealth) {
                float hpRatio = Math.max(0f, Math.min(1f, p.health / 100f));
                float barLeft = left - 10f;
                float barRight = left - 4f;
                canvas.drawRect(barLeft, top, barRight, bottom, healthBgPaint);
                healthPaint.setColor(hpRatio > 0.5f ? Color.parseColor("#FF4ADE80")
                        : (hpRatio > 0.25f ? Color.parseColor("#FFFACC15") : Color.parseColor("#FFF87171")));
                canvas.drawRect(barLeft, bottom - (p.h * hpRatio), barRight, bottom, healthPaint);
            }
            if (showDistance && p.dist > 0f) {
                String dTxt = Math.round(p.dist) + "m";
                float tw = textPaint.measureText(dTxt);
                canvas.drawText(dTxt, p.x - tw * 0.5f, bottom + 26f, textPaint);
            }
        }
    }
}
