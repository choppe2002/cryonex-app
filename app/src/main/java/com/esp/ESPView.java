package com.esp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import com.main.CryonexConfig;

import java.io.DataInputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class ESPView extends View {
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
        int botCount = 0;
        int status = -1;
        FrameBuffer() {
            for (int i = 0; i < MAX_PLAYERS; i++) players[i] = new Player();
        }
    }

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
    private final Paint itemPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();

    private int mFps = 0;
    private int mFpsCounter = 0;
    private long mFpsTime = 0L;

    public ESPView(Context context) {
        super(context);
        CryonexConfig.load(context);

        boxPaint.setStyle(Paint.Style.STROKE);
        skelPaint.setStyle(Paint.Style.STROKE);
        linePaint.setStyle(Paint.Style.STROKE);
        headPaint.setStyle(Paint.Style.STROKE);

        healthBgPaint.setStyle(Paint.Style.FILL);
        healthBgPaint.setColor(Color.parseColor("#AA0D0D0F"));
        healthPaint.setStyle(Paint.Style.FILL);

        textPaint.setFakeBoldText(true);
        textPaint.setShadowLayer(4f, 0f, 0f, Color.BLACK);

        itemPaint.setFakeBoldText(true);
        itemPaint.setShadowLayer(3f, 0f, 0f, Color.BLACK);

        hudBgPaint.setStyle(Paint.Style.FILL);
        hudBgPaint.setColor(Color.parseColor("#B8111217"));

        hudTextPaint.setColor(Color.WHITE);
        hudTextPaint.setTextSize(24f);
        hudTextPaint.setFakeBoldText(true);
        hudTextPaint.setShadowLayer(3f, 0f, 0f, Color.BLACK);

        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(2.4f);
        crossPaint.setColor(Color.WHITE);

        startSocketReader();
    }

    private void startSocketReader() {
        new Thread(() -> {
            byte[] buf = new byte[PACKET_BYTES];
            int emptyHold = 0;
            while (running) {
                try (Socket s = new Socket("127.0.0.1", PORT)) {
                    s.setTcpNoDelay(true);
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    while (running) {
                        in.readFully(buf);
                        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                        if (bb.getInt() != MAGIC) continue;

                        int st = bb.getInt();
                        int cnt = Math.min(Math.max(bb.getInt(), 0), MAX_PLAYERS);

                        // Anti-flicker frame hold: ignore 1-2 frame transient empty drops
                        if (CryonexConfig.antiFlickerHold && st == 0 && cnt == 0 && frontBuf.count > 0 && emptyHold < 3) {
                            emptyHold++;
                            continue;
                        }
                        emptyHold = 0;

                        FrameBuffer back = (frontBuf == bufA) ? bufB : bufA;
                        back.status = st;
                        int bots = 0;
                        for (int i = 0; i < cnt; i++) {
                            Player p = back.players[i];
                            p.x = bb.getFloat();
                            p.y = bb.getFloat();
                            p.h = bb.getFloat();
                            p.health = bb.getFloat();
                            p.dist = bb.getFloat();
                            p.team = bb.getInt();
                            p.isBot = bb.get() != 0;
                            if (p.isBot) bots++;
                            bb.get(); bb.get(); bb.get();
                        }
                        back.count = cnt;
                        back.botCount = bots;
                        frontBuf = back;
                        postInvalidateOnAnimation();
                    }
                } catch (Exception e) {
                    FrameBuffer back = (frontBuf == bufA) ? bufB : bufA;
                    back.status = -1;
                    back.count = 0;
                    back.botCount = 0;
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

    private void drawHudPill(Canvas canvas, String text, float cx, float topY, int textColor) {
        hudTextPaint.setColor(textColor);
        float tw = hudTextPaint.measureText(text);
        float padX = 18f;
        float h = 38f;
        pillRect.set(cx - tw * 0.5f - padX, topY, cx + tw * 0.5f + padX, topY + h);
        canvas.drawRoundRect(pillRect, 10f, 10f, hudBgPaint);
        canvas.drawText(text, cx - tw * 0.5f, topY + 27f, hudTextPaint);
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

        float w = getWidth();
        float h = getHeight();
        FrameBuffer snap = frontBuf;

        int totalCount = CryonexConfig.demoMode ? 3 : snap.count;
        int botCount = CryonexConfig.demoMode ? 1 : snap.botCount;
        int liveCount = Math.max(0, totalCount - botCount);

        // --- V1.1 TOP HUD ---
        if (CryonexConfig.showHudTop) {
            // Top Left: Live tracking counter / status
            String leftTxt;
            int leftCol = Color.WHITE;
            if (CryonexConfig.demoMode) {
                leftTxt = "DEMO • LIVE: " + liveCount;
                leftCol = CryonexConfig.colorBot;
            } else if (snap.status == 0) {
                leftTxt = "LIVE: " + liveCount;
                leftCol = Color.WHITE;
            } else if (snap.status == 2) {
                leftTxt = "WAITING PUBG";
                leftCol = Color.parseColor("#FFC0C5CE");
            } else if (snap.status == 4) {
                leftTxt = "SYNCING CAM";
                leftCol = Color.parseColor("#FFFACC15");
            } else {
                leftTxt = "CONNECTING";
                leftCol = Color.parseColor("#FFC0C5CE");
            }
            drawHudPill(canvas, leftTxt, 140f, 22f, leftCol);

            // Top Center: Total tracked-object count
            drawHudPill(canvas, "TOTAL: " + totalCount, w * 0.5f, 22f, Color.WHITE);

            // Top Right: Bot / training-object count
            drawHudPill(canvas, "BOTS: " + botCount, w - 140f, 22f, CryonexConfig.colorBot);
        }

        // --- V1.1 BOTTOM LEFT BRAND & FPS ---
        if (CryonexConfig.showBrandFooter || CryonexConfig.showFps) {
            StringBuilder sb = new StringBuilder();
            if (CryonexConfig.showBrandFooter) sb.append("CX V1.1");
            if (CryonexConfig.showBrandFooter && CryonexConfig.showFps) sb.append("  •  ");
            if (CryonexConfig.showFps) sb.append(mFps).append(" FPS");
            String footer = sb.toString();
            hudTextPaint.setColor(Color.parseColor("#FFE2E6EE"));
            float tw = hudTextPaint.measureText(footer);
            pillRect.set(24f, h - 62f, 24f + tw + 32f, h - 24f);
            canvas.drawRoundRect(pillRect, 10f, 10f, hudBgPaint);
            canvas.drawText(footer, 40f, h - 35f, hudTextPaint);
        }

        // --- CUSTOM CROSSHAIR ---
        if (CryonexConfig.showCrosshair) {
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float sz = CryonexConfig.crosshairSize;
            if (CryonexConfig.crosshairCross) {
                canvas.drawLine(cx - sz, cy, cx + sz, cy, crossPaint);
                canvas.drawLine(cx, cy - sz, cx, cy + sz, crossPaint);
            } else {
                crossPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, Math.max(3f, sz * 0.4f), crossPaint);
                crossPaint.setStyle(Paint.Style.STROKE);
            }
        }

        // --- DEMO / SIMULATED ENVIRONMENT (for controlled visual testing) ---
        if (CryonexConfig.demoMode) {
            drawDemoScene(canvas, w, h);
            postInvalidateOnAnimation();
            return;
        }

        // --- LIVE PLAYERS RENDER ---
        float lineOriginX = w * 0.5f;
        float lineOriginY = CryonexConfig.lineFromBottom ? h : 0f;
        int cnt = snap.count;
        for (int i = 0; i < cnt; i++) {
            Player p = snap.players[i];
            if (p.dist > CryonexConfig.maxDistance) continue;
            drawPlayerEntity(canvas, p.x, p.y, p.h, p.health, p.dist, p.isBot, lineOriginX, lineOriginY);
        }
    }

    private void drawPlayerEntity(Canvas canvas, float x, float y, float h, float health, float dist,
                                  boolean isBot, float lineOriginX, float lineOriginY) {
        // Distance-based visual scaling (readable, clamped, never oversized)
        float distFactor = Math.max(0.55f, Math.min(1.0f, 1.0f - (dist / 450f) * 0.45f));
        float textSize = Math.max(15f, Math.min(24f, 24f * distFactor));
        float strokeW = Math.max(1.6f, 2.8f * distFactor);

        float boxW = h * 0.5f;
        float left = x - boxW * 0.5f;
        float right = x + boxW * 0.5f;
        float top = y;
        float bottom = y + h;

        int entityColor = (health < 25f) ? CryonexConfig.colorAlert
                : (isBot ? CryonexConfig.colorBot : CryonexConfig.colorBox);

        if (CryonexConfig.showLine) {
            linePaint.setColor(CryonexConfig.colorLine);
            linePaint.setStrokeWidth(Math.max(1.2f, 1.6f * distFactor));
            canvas.drawLine(lineOriginX, lineOriginY, x, CryonexConfig.lineFromBottom ? bottom : top, linePaint);
        }
        if (CryonexConfig.showBox) {
            boxPaint.setColor(entityColor);
            boxPaint.setStrokeWidth(strokeW);
            if (CryonexConfig.cornerBox) {
                float cLen = Math.min(boxW, h) * 0.28f;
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
        if (CryonexConfig.showSkeleton) {
            skelPaint.setColor(CryonexConfig.colorSkeleton);
            skelPaint.setStrokeWidth(Math.max(1.4f, 2.2f * distFactor));
            float headY = top + h * 0.11f;
            float neckY = top + h * 0.20f;
            float pelvisY = top + h * 0.54f;
            float kneeY = top + h * 0.77f;
            float shW = boxW * 0.34f;
            float hipW = boxW * 0.20f;
            float handY = top + h * 0.48f;
            canvas.drawLine(x, headY, x, pelvisY, skelPaint);
            canvas.drawLine(x - shW, neckY, x + shW, neckY, skelPaint);
            canvas.drawLine(x - shW, neckY, x - shW * 1.15f, handY, skelPaint);
            canvas.drawLine(x + shW, neckY, x + shW * 1.15f, handY, skelPaint);
            canvas.drawLine(x, pelvisY, x - hipW, kneeY, skelPaint);
            canvas.drawLine(x - hipW, kneeY, x - hipW * 1.1f, bottom, skelPaint);
            canvas.drawLine(x, pelvisY, x + hipW, kneeY, skelPaint);
            canvas.drawLine(x + hipW, kneeY, x + hipW * 1.1f, bottom, skelPaint);
        }
        if (CryonexConfig.showHead) {
            headPaint.setColor(CryonexConfig.colorHead);
            headPaint.setStrokeWidth(Math.max(1.5f, 2.2f * distFactor));
            float headR = Math.max(3.5f, h * 0.085f);
            canvas.drawCircle(x, top + headR * 1.25f, headR, headPaint);
        }
        if (CryonexConfig.showHealth) {
            float hpRatio = Math.max(0f, Math.min(1f, health / 100f));
            float barLeft = left - 10f;
            float barRight = left - 4f;
            canvas.drawRect(barLeft, top, barRight, bottom, healthBgPaint);
            healthPaint.setColor(hpRatio > 0.5f ? CryonexConfig.colorBot
                    : (hpRatio > 0.25f ? Color.parseColor("#FFFACC15") : CryonexConfig.colorAlert));
            canvas.drawRect(barLeft, bottom - (h * hpRatio), barRight, bottom, healthPaint);
        }
        if (CryonexConfig.showDistance && dist > 0f) {
            textPaint.setColor(CryonexConfig.colorText);
            textPaint.setTextSize(textSize);
            String dTxt = (isBot ? "[BOT] " : "") + Math.round(dist) + "m";
            float tw = textPaint.measureText(dTxt);
            canvas.drawText(dTxt, x - tw * 0.5f, bottom + textSize + 4f, textPaint);
        }
    }

    private void drawDemoScene(Canvas canvas, float w, float h) {
        float lineOriginX = w * 0.5f;
        float lineOriginY = CryonexConfig.lineFromBottom ? h : 0f;
        // 3 simulated tracked targets at varying distances
        drawPlayerEntity(canvas, w * 0.30f, h * 0.38f, h * 0.24f, 92f, 38f, false, lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.52f, h * 0.42f, h * 0.16f, 65f, 84f, true, lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.72f, h * 0.45f, h * 0.11f, 18f, 165f, false, lineOriginX, lineOriginY);

        // Simulated Item Visualization (rarity-colored, compact labels)
        if (CryonexConfig.showItems) {
            itemPaint.setTextSize(17f);
            if (CryonexConfig.showRareItems) {
                itemPaint.setColor(CryonexConfig.colorRare);
                canvas.drawText("AWM [Rare] • 24m", w * 0.24f, h * 0.72f, itemPaint);
            }
            if (CryonexConfig.showWeapons) {
                itemPaint.setColor(CryonexConfig.colorItem);
                canvas.drawText("M416 • 31m", w * 0.42f, h * 0.76f, itemPaint);
            }
            if (CryonexConfig.showMeds) {
                itemPaint.setColor(CryonexConfig.colorBot);
                canvas.drawText("Medkit • 19m", w * 0.58f, h * 0.73f, itemPaint);
            }
            if (CryonexConfig.showArmor) {
                itemPaint.setColor(Color.WHITE);
                canvas.drawText("Helmet Lv.3 • 42m", w * 0.70f, h * 0.77f, itemPaint);
            }
        }

        // Simulated Vehicle Visualization
        if (CryonexConfig.showVehicles) {
            itemPaint.setTextSize(18f);
            itemPaint.setColor(Color.parseColor("#FF38BDF8"));
            String v1 = "UAZ • 112m"
                    + (CryonexConfig.showPassengerCount ? " [2/4]" : "")
                    + (CryonexConfig.showVehicleStatus ? " OK" : "");
            canvas.drawText(v1, w * 0.62f, h * 0.30f, itemPaint);
        }
    }
}
