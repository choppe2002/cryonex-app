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
    public static volatile boolean showBox = true;
    public static volatile boolean showLine = true;
    public static volatile boolean showHealth = true;
    public static volatile boolean showStatus = true;

    private static final int PORT = 27015;
    private static final int MAGIC = 0x43584553; // "CXES"
    private static final int MAX_PLAYERS = 64;
    private static final int PLAYER_BYTES = 28; // 5 floats + 1 int + 4 bytes
    private static final int PACKET_BYTES = 12 + (MAX_PLAYERS * PLAYER_BYTES);

    private static class Player {
        float x, y, h, health, dist;
        int team;
        boolean isBot;
    }

    private final Player[] players = new Player[MAX_PLAYERS];
    private volatile int playerCount = 0;
    private volatile int statusCode = -1; // -1 = connecting
    private volatile boolean running = true;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int mFps = 0;
    private int mFpsCounter = 0;
    private long mFpsTime = 0L;

    public ESPView(Context context) {
        super(context);
        for (int i = 0; i < MAX_PLAYERS; i++) players[i] = new Player();

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2.5f);
        boxPaint.setColor(Color.WHITE);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(1.8f);
        linePaint.setColor(Color.parseColor("#FFC0C5CE"));

        healthBgPaint.setStyle(Paint.Style.FILL);
        healthBgPaint.setColor(Color.parseColor("#AA0D0D0F"));

        healthPaint.setStyle(Paint.Style.FILL);
        healthPaint.setColor(Color.parseColor("#FF4ADE80"));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(28f);
        textPaint.setFakeBoldText(true);
        textPaint.setShadowLayer(4f, 0f, 0f, Color.BLACK);

        startSocketReader();
    }

    private void startSocketReader() {
        new Thread(() -> {
            byte[] buf = new byte[PACKET_BYTES];
            while (running) {
                try (Socket s = new Socket("127.0.0.1", PORT);
                     DataInputStream in = new DataInputStream(s.getInputStream())) {
                    while (running) {
                        in.readFully(buf);
                        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                        int magic = bb.getInt();
                        if (magic != MAGIC) continue;
                        int st = bb.getInt();
                        int cnt = Math.min(Math.max(bb.getInt(), 0), MAX_PLAYERS);
                        for (int i = 0; i < cnt; i++) {
                            Player p = players[i];
                            p.x = bb.getFloat();
                            p.y = bb.getFloat();
                            p.h = bb.getFloat();
                            p.health = bb.getFloat();
                            p.dist = bb.getFloat();
                            p.team = bb.getInt();
                            p.isBot = bb.get() != 0;
                            bb.get(); bb.get(); bb.get(); // pad
                        }
                        statusCode = st;
                        playerCount = cnt;
                        postInvalidate();
                    }
                } catch (Exception e) {
                    statusCode = -1;
                    playerCount = 0;
                    postInvalidate();
                    try { Thread.sleep(400L); } catch (InterruptedException ignored) {}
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

        if (showStatus) {
            String statusText;
            switch (statusCode) {
                case 0:  statusText = "CRYONEX • LIVE (" + playerCount + ") • " + mFps + " FPS"; break;
                case 1:  statusText = "CRYONEX • OFFSETS UNSET (Edit daemon/Offsets.h)"; break;
                case 2:  statusText = "CRYONEX • WAITING FOR PUBG"; break;
                case 3:  statusText = "CRYONEX • WAITING FOR libUE4.so"; break;
                case 4:  statusText = "CRYONEX • VMATRIX INVALID (Update Offsets.h)"; break;
                default: statusText = "CRYONEX • CONNECTING DAEMON..."; break;
            }
            canvas.drawText(statusText, 36f, 64f, textPaint);
        }

        float topCenterX = getWidth() * 0.5f;
        int cnt = playerCount;
        for (int i = 0; i < cnt; i++) {
            Player p = players[i];
            float boxW = p.h * 0.5f;
            float left = p.x - boxW * 0.5f;
            float right = p.x + boxW * 0.5f;
            float top = p.y;
            float bottom = p.y + p.h;

            if (showLine) {
                canvas.drawLine(topCenterX, 0f, p.x, top, linePaint);
            }
            if (showBox) {
                boxPaint.setColor(p.isBot ? Color.parseColor("#FFC0C5CE") : Color.WHITE);
                canvas.drawRect(left, top, right, bottom, boxPaint);
                if (p.dist > 0f) {
                    canvas.drawText(Math.round(p.dist) + "m", p.x - 20f, bottom + 26f, textPaint);
                }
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
        }
    }
}
