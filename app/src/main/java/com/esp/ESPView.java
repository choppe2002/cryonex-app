package com.esp;

import android.content.Context;
import android.graphics.Bitmap;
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
    private static final int MAGIC = 0x43583132; // "CX12"
    private static final int MAX_PLAYERS  = 48;
    private static final int MAX_VEHICLES = 24;
    private static final int MAX_ITEMS    = 128;
    private static final int MAX_GRENADES = 16;
    private static final int BONE_COUNT   = 15;
    private static final int PLAYER_BYTES = 192;
    private static final int OBJ_BYTES    = 48;
    private static final int PACKET_BYTES = 24 + (MAX_PLAYERS * PLAYER_BYTES)
            + (MAX_VEHICLES * OBJ_BYTES) + (MAX_ITEMS * OBJ_BYTES) + (MAX_GRENADES * OBJ_BYTES);

    // 0:head, 1:neck, 2:chest, 3:pelvis, 4-6:L_arm, 7-9:R_arm, 10-12:L_leg, 13-14:R_leg
    private static final int[][] BONE_LINKS = {
            {0, 1}, {1, 2}, {2, 3},
            {1, 4}, {4, 5}, {5, 6},
            {1, 7}, {7, 8}, {8, 9},
            {3, 10}, {10, 11}, {11, 12},
            {3, 13}, {13, 14}
    };

    private static final class Player {
        float x, y, h, health, dist;
        int team;
        boolean isBot;
        boolean isKnocked;
        String name = "";
        final float[] boneX = new float[BONE_COUNT];
        final float[] boneY = new float[BONE_COUNT];
        boolean hasBones;
        String weapon = "";
        int pose;
        int boneMask;
    }

    private static final class WorldObj {
        float x, y, dist;
        int category;
        String label = "";
        int itemId;
        float hp;
        float fuel;
        int passengers;
        int maxSeats;
    }

    private static final class FrameBuffer {
        final Player[] players = new Player[MAX_PLAYERS];
        final WorldObj[] vehicles = new WorldObj[MAX_VEHICLES];
        final WorldObj[] items = new WorldObj[MAX_ITEMS];
        final WorldObj[] grenades = new WorldObj[MAX_GRENADES];
        int count = 0;
        int botCount = 0;
        int vehicleCount = 0;
        int itemCount = 0;
        int grenadeCount = 0;
        int status = -1;

        FrameBuffer() {
            for (int i = 0; i < MAX_PLAYERS; i++) players[i] = new Player();
            for (int i = 0; i < MAX_VEHICLES; i++) vehicles[i] = new WorldObj();
            for (int i = 0; i < MAX_ITEMS; i++) items[i] = new WorldObj();
            for (int i = 0; i < MAX_GRENADES; i++) grenades[i] = new WorldObj();
        }
    }

    // Triple-buffering eliminates concurrent overwrite flicker when multiple enemies are drawn.
    private FrameBuffer frontBuf = new FrameBuffer();
    private FrameBuffer spareBuf = new FrameBuffer();
    private FrameBuffer backBuf  = new FrameBuffer();
    private final Object bufLock = new Object();
    private boolean hasFreshFrame = false;
    private volatile boolean running = true;
    private Player currentDrawPlayer = null;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint itemPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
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

    private static String readCStr(ByteBuffer bb, int len) {
        byte[] b = new byte[len];
        bb.get(b);
        int end = 0;
        while (end < len && b[end] != 0) end++;
        return new String(b, 0, end);
    }

    private static void readWorldObj(ByteBuffer bb, WorldObj wo) {
        wo.x = bb.getFloat();
        wo.y = bb.getFloat();
        wo.dist = bb.getFloat();
        wo.category = bb.get() & 0xFF;
        wo.label = readCStr(bb, 19);
        wo.itemId = bb.getInt();
        wo.hp = bb.getFloat();
        wo.fuel = bb.getFloat();
        wo.passengers = bb.get() & 0xFF;
        wo.maxSeats = bb.get() & 0xFF;
        bb.position(bb.position() + 2);
    }

    private void publishBackBuffer() {
        synchronized (bufLock) {
            FrameBuffer tmp = spareBuf;
            spareBuf = backBuf;
            backBuf = tmp;
            hasFreshFrame = true;
        }
        postInvalidateOnAnimation();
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
                        int pCnt = Math.min(Math.max(bb.getInt(), 0), MAX_PLAYERS);
                        int vCnt = Math.min(Math.max(bb.getInt(), 0), MAX_VEHICLES);
                        int iCnt = Math.min(Math.max(bb.getInt(), 0), MAX_ITEMS);
                        int gCnt = Math.min(Math.max(bb.getInt(), 0), MAX_GRENADES);

                        int lastKnownCount;
                        synchronized (bufLock) {
                            lastKnownCount = hasFreshFrame ? spareBuf.count : frontBuf.count;
                        }
                        if (CryonexConfig.antiFlickerHold && st == 0 && pCnt == 0 && lastKnownCount > 0 && emptyHold < 8) {
                            emptyHold++;
                            continue;
                        }
                        emptyHold = 0;

                        FrameBuffer back = backBuf;
                        back.status = st;
                        int bots = 0;
                        for (int i = 0; i < MAX_PLAYERS; i++) {
                            Player p = back.players[i];
                            p.x = bb.getFloat();
                            p.y = bb.getFloat();
                            p.h = bb.getFloat();
                            p.health = bb.getFloat();
                            p.dist = bb.getFloat();
                            p.team = bb.getInt();
                            p.isBot = bb.get() != 0;
                            p.isKnocked = bb.get() != 0;
                            p.name = readCStr(bb, 22);
                            for (int b = 0; b < BONE_COUNT; b++) p.boneX[b] = bb.getFloat();
                            for (int b = 0; b < BONE_COUNT; b++) p.boneY[b] = bb.getFloat();
                            p.hasBones = bb.get() != 0;
                            p.weapon = readCStr(bb, 20);
                            p.pose = bb.get() & 0xFF;
                            p.boneMask = bb.getShort() & 0xFFFF;
                            if (i < pCnt && p.isBot) bots++;
                        }
                        for (int i = 0; i < MAX_VEHICLES; i++) readWorldObj(bb, back.vehicles[i]);
                        for (int i = 0; i < MAX_ITEMS; i++) readWorldObj(bb, back.items[i]);
                        for (int i = 0; i < MAX_GRENADES; i++) readWorldObj(bb, back.grenades[i]);

                        back.count = pCnt;
                        back.botCount = bots;
                        back.vehicleCount = vCnt;
                        back.itemCount = iCnt;
                        back.grenadeCount = gCnt;
                        publishBackBuffer();
                    }
                } catch (Exception e) {
                    FrameBuffer back = backBuf;
                    back.status = -1;
                    back.count = 0;
                    back.botCount = 0;
                    back.vehicleCount = 0;
                    back.itemCount = 0;
                    back.grenadeCount = 0;
                    publishBackBuffer();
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

        synchronized (bufLock) {
            if (hasFreshFrame) {
                FrameBuffer tmp = frontBuf;
                frontBuf = spareBuf;
                spareBuf = tmp;
                hasFreshFrame = false;
            }
        }
        FrameBuffer snap = frontBuf;

        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;

        int totalCount = CryonexConfig.demoMode ? 3 : snap.count;
        int botCount = CryonexConfig.demoMode ? 1 : snap.botCount;
        int liveCount = Math.max(0, totalCount - botCount);

        // --- TOP HUD ---
        if (CryonexConfig.showHudTop) {
            String leftTxt;
            int leftCol = Color.WHITE;
            if (CryonexConfig.demoMode) {
                leftTxt = "DEMO • LIVE: " + liveCount;
                leftCol = CryonexConfig.colorBot;
            } else if (snap.status == 0) {
                leftTxt = "LIVE: " + liveCount;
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
            drawHudPill(canvas, "TOTAL: " + totalCount, cx, 22f, Color.WHITE);
            drawHudPill(canvas, "BOTS: " + botCount, w - 140f, 22f, CryonexConfig.colorBot);
        }

        // --- BOTTOM LEFT BRAND & FPS ---
        if (CryonexConfig.showBrandFooter || CryonexConfig.showFps) {
            StringBuilder sb = new StringBuilder();
            if (CryonexConfig.showBrandFooter) sb.append("CX V1.3");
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

        if (CryonexConfig.demoMode) {
            drawDemoScene(canvas, w, h);
            postInvalidateOnAnimation();
            return;
        }

        // --- LIVE GRENADES ---
        if (snap.grenadeCount > 0) {
            itemPaint.setTextSize(19f);
            itemPaint.setColor(Color.parseColor("#FFEF4444"));
            for (int i = 0; i < snap.grenadeCount; i++) {
                WorldObj gr = snap.grenades[i];
                canvas.drawText("! " + gr.label + " " + Math.round(gr.dist) + "m !", gr.x - 40f, gr.y, itemPaint);
            }
        }

        // --- LIVE VEHICLES ---
        if (CryonexConfig.showVehicles) {
            itemPaint.setTextSize(17f);
            itemPaint.setColor(Color.parseColor("#FF38BDF8"));
            for (int i = 0; i < snap.vehicleCount; i++) {
                WorldObj v = snap.vehicles[i];
                if (v.dist > CryonexConfig.vehicleMaxDistance) continue;
                StringBuilder vs = new StringBuilder(v.label).append(" • ").append(Math.round(v.dist)).append("m");
                if (CryonexConfig.showPassengerCount && v.maxSeats > 0) {
                    vs.append(" [").append(v.passengers).append("/").append(v.maxSeats).append("]");
                }
                if (CryonexConfig.showVehicleStatus && v.hp >= 0f) {
                    vs.append(" HP:").append(Math.round(v.hp)).append("%");
                    if (v.fuel >= 0f) vs.append(" F:").append(Math.round(v.fuel)).append("%");
                }
                canvas.drawText(vs.toString(), v.x - 40f, v.y, itemPaint);
            }
        }

        // --- LIVE LOOT ITEMS (WITH ASSET PNG ICONS) ---
        if (CryonexConfig.showItems) {
            itemPaint.setTextSize(15f);
            for (int i = 0; i < snap.itemCount; i++) {
                WorldObj it = snap.items[i];
                if (it.dist > CryonexConfig.itemMaxDistance) continue;
                if (it.category == 0 && !CryonexConfig.showWeapons) continue;
                if (it.category == 1 && !CryonexConfig.showRareItems) continue;
                if (it.category == 2 && !CryonexConfig.showMeds) continue;
                if (it.category == 3 && !CryonexConfig.showArmor) continue;

                int col = (it.category == 1) ? CryonexConfig.colorRare
                        : (it.category == 2) ? CryonexConfig.colorBot
                        : (it.category == 3) ? Color.WHITE : CryonexConfig.colorItem;
                itemPaint.setColor(col);

                Bitmap icon = ItemIconCache.getIcon(getContext(), it.itemId, it.label);
                float textX = it.x - 24f;
                if (icon != null) {
                    canvas.drawBitmap(icon, it.x - icon.getWidth() - 4f, it.y - icon.getHeight() * 0.75f, iconPaint);
                    textX = it.x + 2f;
                }
                canvas.drawText(it.label + " • " + Math.round(it.dist) + "m", textX, it.y, itemPaint);
            }
        }

        // --- LIVE PLAYERS ---
        float lineOriginX = cx;
        float lineOriginY = CryonexConfig.lineFromBottom ? h : 0f;

        for (int i = 0; i < snap.count; i++) {
            Player p = snap.players[i];
            if (p.dist > CryonexConfig.maxDistance) continue;
            currentDrawPlayer = p;
            drawPlayerEntity(canvas, p.x, p.y, p.h, p.health, p.dist, p.isBot, p.isKnocked, p.name, lineOriginX, lineOriginY);
            currentDrawPlayer = null;
        }
    }

    private void drawPlayerEntity(Canvas canvas, float x, float y, float h, float health, float dist,
                                  boolean isBot, boolean isKnocked, String name, float lineOriginX, float lineOriginY) {
        float distFactor = Math.max(0.55f, Math.min(1.0f, 1.0f - (dist / 450f) * 0.45f));
        float textSize = Math.max(15f, Math.min(23f, 23f * distFactor));
        float strokeW = Math.max(1.6f, 2.8f * distFactor);

        float boxW = h * 0.5f;
        float left = x - boxW * 0.5f;
        float right = x + boxW * 0.5f;
        float top = y;
        float bottom = y + h;

        int entityColor = (isKnocked || health < 25f) ? CryonexConfig.colorAlert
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
            if (currentDrawPlayer != null && currentDrawPlayer.hasBones && currentDrawPlayer.boneMask != 0) {
                float[] bx = currentDrawPlayer.boneX;
                float[] by = currentDrawPlayer.boneY;
                int mask = currentDrawPlayer.boneMask;
                for (int[] link : BONE_LINKS) {
                    int a = link[0], b = link[1];
                    if ((mask & (1 << a)) != 0 && (mask & (1 << b)) != 0) {
                        canvas.drawLine(bx[a], by[a], bx[b], by[b], skelPaint);
                    }
                }
            } else {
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
        }
        if (CryonexConfig.showHead) {
            headPaint.setColor(CryonexConfig.colorHead);
            headPaint.setStrokeWidth(Math.max(1.5f, 2.2f * distFactor));
            float headR = Math.max(3.5f, h * 0.085f);
            if (currentDrawPlayer != null && currentDrawPlayer.hasBones && (currentDrawPlayer.boneMask & 1) != 0) {
                canvas.drawCircle(currentDrawPlayer.boneX[0], currentDrawPlayer.boneY[0], headR, headPaint);
            } else {
                canvas.drawCircle(x, top + headR * 1.25f, headR, headPaint);
            }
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
        if (CryonexConfig.showPlayerName) {
            String topLabel = isKnocked ? "[KNOCKED] " + name : (isBot ? "[BOT] " + name : name);
            if (!topLabel.trim().isEmpty()) {
                textPaint.setColor(isKnocked ? CryonexConfig.colorAlert : CryonexConfig.colorText);
                textPaint.setTextSize(textSize * 0.9f);
                float tw = textPaint.measureText(topLabel);
                canvas.drawText(topLabel, x - tw * 0.5f, top - 8f, textPaint);
            }
        }

        float bottomTextY = bottom + textSize + 4f;
        if (CryonexConfig.showDistance && dist > 0f) {
            textPaint.setColor(CryonexConfig.colorText);
            textPaint.setTextSize(textSize);
            String dTxt = Math.round(dist) + "m";
            if (currentDrawPlayer != null && currentDrawPlayer.weapon != null && !currentDrawPlayer.weapon.isEmpty()) {
                dTxt = currentDrawPlayer.weapon + " • " + dTxt;
            }
            float tw = textPaint.measureText(dTxt);
            canvas.drawText(dTxt, x - tw * 0.5f, bottomTextY, textPaint);
        }
    }

    private void drawDemoScene(Canvas canvas, float w, float h) {
        float lineOriginX = w * 0.5f;
        float lineOriginY = CryonexConfig.lineFromBottom ? h : 0f;
        drawPlayerEntity(canvas, w * 0.30f, h * 0.38f, h * 0.24f, 92f, 38f, false, false, "PlayerOne", lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.52f, h * 0.42f, h * 0.16f, 65f, 84f, true, false, "Bot_04", lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.72f, h * 0.45f, h * 0.11f, 0f, 165f, false, true, "SniperX", lineOriginX, lineOriginY);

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
        if (CryonexConfig.showVehicles) {
            itemPaint.setTextSize(18f);
            itemPaint.setColor(Color.parseColor("#FF38BDF8"));
            canvas.drawText("UAZ • 112m [2/4] HP:95%", w * 0.62f, h * 0.30f, itemPaint);
        }
    }
}
