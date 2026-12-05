package com.esp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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
    private static final int MAGIC = 0x43583135; // "CX15"
    private static final int MAX_PLAYERS  = 64;
    private static final int MAX_VEHICLES = 32;
    private static final int MAX_ITEMS    = 160;
    private static final int MAX_GRENADES = 16;
    private static final int BONE_COUNT   = 15;
    private static final int PLAYER_BYTES = 196;
    private static final int OBJ_BYTES    = 48;
    private static final int PACKET_BYTES = 28 + (MAX_PLAYERS * PLAYER_BYTES)
            + (MAX_VEHICLES * OBJ_BYTES) + (MAX_ITEMS * OBJ_BYTES) + (MAX_GRENADES * OBJ_BYTES);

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
        int weaponAmmo = -1;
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

    // Triple-buffering eliminates concurrent overwrite flicker on multi-enemy frames.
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
    private final Paint hudPlyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final Path clipPath = new Path();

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
        healthBgPaint.setColor(Color.parseColor("#B40D0D0F"));
        healthPaint.setStyle(Paint.Style.FILL);

        textPaint.setFakeBoldText(true);
        textPaint.setStyle(Paint.Style.FILL);

        itemPaint.setFakeBoldText(true);
        itemPaint.setStyle(Paint.Style.FILL);

        hudPlyPaint.setStyle(Paint.Style.FILL);
        hudBotPaint.setStyle(Paint.Style.FILL);
        hudBorderPaint.setStyle(Paint.Style.STROKE);
        hudBorderPaint.setStrokeWidth(1.5f);
        hudBorderPaint.setColor(Color.parseColor("#44FFFFFF"));

        hudBgPaint.setStyle(Paint.Style.FILL);
        hudBgPaint.setColor(Color.parseColor("#CC111217"));

        hudTextPaint.setColor(Color.WHITE);
        hudTextPaint.setTextSize(22f);
        hudTextPaint.setFakeBoldText(true);

        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(2.4f);
        crossPaint.setColor(Color.WHITE);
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

    // V1.4 Split Green/Slate Top HUD Pill (matches cryonex_v14_design.json)
    private void drawSplitTopHud(Canvas canvas, float cx, float topY, String leftTxt, String rightTxt) {
        hudTextPaint.setTextSize(22f);
        float lw = hudTextPaint.measureText(leftTxt) + 34f;
        float rw = hudTextPaint.measureText(rightTxt) + 34f;
        float totalW = lw + rw;
        float pillH = 42f;
        float leftX = cx - totalW * 0.5f;

        pillRect.set(leftX, topY, leftX + totalW, topY + pillH);
        canvas.save();
        clipPath.reset();
        clipPath.addRoundRect(pillRect, 12f, 12f, Path.Direction.CW);
        canvas.clipPath(clipPath);

        hudPlyPaint.setColor(CryonexConfig.colorHudPly);
        canvas.drawRect(leftX, topY, leftX + lw, topY + pillH, hudPlyPaint);

        hudBotPaint.setColor(CryonexConfig.colorHudBot);
        canvas.drawRect(leftX + lw, topY, leftX + totalW, topY + pillH, hudBotPaint);
        canvas.restore();

        canvas.drawRoundRect(pillRect, 12f, 12f, hudBorderPaint);

        hudTextPaint.setColor(Color.WHITE);
        canvas.drawText(leftTxt, leftX + 17f, topY + 29f, hudTextPaint);
        hudTextPaint.setColor(Color.parseColor("#FFE2E8F0"));
        canvas.drawText(rightTxt, leftX + lw + 17f, topY + 29f, hudTextPaint);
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

        if (!CryonexConfig.demoMode) {
            hasFovTarget = false;
            bestFovDistSq = Float.MAX_VALUE;
            try {
                com.main.Overlay.DrawOn(this, canvas);
            } catch (Throwable ignored) {}
            drawFovTargetOverlay(canvas);
            if (running) {
                postInvalidateOnAnimation();
            }
            return;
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

        // --- V1.4 SPLIT TOP HUD ---
        float hudTopY = Math.max(20f, h * 0.051f);
        if (CryonexConfig.showHudTop) {
            String leftTxt;
            if (CryonexConfig.demoMode) {
                leftTxt = "PLY " + liveCount;
            } else if (snap.status == 0) {
                leftTxt = "PLY " + liveCount;
            } else if (snap.status == 2) {
                leftTxt = "WAITING PUBG";
            } else if (snap.status == 4) {
                leftTxt = "SYNCING CAM";
            } else {
                leftTxt = "CONNECTING";
            }
            drawSplitTopHud(canvas, cx, hudTopY, leftTxt, "BOT " + botCount);
        }

        // --- BOTTOM LEFT FPS BADGE ---
        if (CryonexConfig.showFps) {
            String footer = "CX V1.4  •  " + mFps + " FPS";
            hudTextPaint.setTextSize(20f);
            hudTextPaint.setColor(Color.parseColor("#FFE2E6EE"));
            float tw = hudTextPaint.measureText(footer);
            float fx = Math.max(18f, w * 0.018f);
            float fy = Math.min(h - 54f, h * 0.926f);
            pillRect.set(fx, fy, fx + tw + 28f, fy + 36f);
            canvas.drawRoundRect(pillRect, 10f, 10f, hudBgPaint);
            canvas.drawText(footer, fx + 14f, fy + 25f, hudTextPaint);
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
            drawDemoScene(canvas, w, h, hudTopY + 46f);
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
            itemPaint.setColor(CryonexConfig.colorVehicle);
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

                Bitmap icon = CryonexConfig.showItemIcons
                        ? ItemIconCache.getIcon(getContext(), it.itemId, it.label)
                        : null;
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
        float lineOriginY = CryonexConfig.lineFromBottom ? h : (hudTopY + 46f);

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
        float textSize = Math.max(15f, Math.min(22f, 22f * distFactor));
        float strokeW = Math.max(1.6f, 2.6f * distFactor);

        float boxW = h * 0.5f;
        float left = x - boxW * 0.5f;
        float right = x + boxW * 0.5f;
        float top = y;
        float bottom = y + h;

        int entityColor = (isKnocked || health < 25f) ? CryonexConfig.colorAlert
                : (isBot ? CryonexConfig.colorBot : CryonexConfig.colorBox);

        if (CryonexConfig.showLine && !(isBot && CryonexConfig.ignoreBotLine)) {
            linePaint.setColor(isBot ? CryonexConfig.colorBot : CryonexConfig.colorLine);
            linePaint.setStrokeWidth(Math.max(1.2f, 1.6f * distFactor));
            float targetY = CryonexConfig.lineFromBottom ? bottom : (CryonexConfig.lineFromMiddle ? (top + h * 0.5f) : top);
            canvas.drawLine(lineOriginX, lineOriginY, x, targetY, linePaint);
        }
        if (CryonexConfig.showBox && !(isBot && CryonexConfig.ignoreBotBox)) {
            if (CryonexConfig.boxFill) {
                healthPaint.setColor((entityColor & 0x00FFFFFF) | 0x26000000);
                canvas.drawRect(left, top, right, bottom, healthPaint);
            }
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
        if (CryonexConfig.showSkeleton && !(isBot && CryonexConfig.ignoreBotSkeleton)) {
            skelPaint.setColor(CryonexConfig.colorSkeleton);
            skelPaint.setStrokeWidth(Math.max(1.4f, 2.2f * distFactor));
            if (currentDrawPlayer != null && currentDrawPlayer.hasBones && currentDrawPlayer.boneMask != 0) {
                float[] bx = currentDrawPlayer.boneX;
                float[] by = currentDrawPlayer.boneY;
                int mask = currentDrawPlayer.boneMask;
                float maxSeg = Math.max(120f, h * 0.95f);
                for (int[] link : BONE_LINKS) {
                    int a = link[0], b = link[1];
                    if ((mask & (1 << a)) != 0 && (mask & (1 << b)) != 0) {
                        float ddx = bx[a] - bx[b];
                        float ddy = by[a] - by[b];
                        float segLen = (float) Math.sqrt(ddx * ddx + ddy * ddy);
                        if (segLen >= 0.5f && segLen <= maxSeg) {
                            canvas.drawLine(bx[a], by[a], bx[b], by[b], skelPaint);
                        }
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
        if (CryonexConfig.showHealth && !(isBot && CryonexConfig.ignoreBotHealth)) {
            float hpRatio = Math.max(0f, Math.min(1f, health / 100f));
            healthPaint.setColor(hpRatio > 0.5f ? CryonexConfig.colorBot
                    : (hpRatio > 0.25f ? Color.parseColor("#FFFACC15") : CryonexConfig.colorAlert));
            if (CryonexConfig.hpBarTop) {
                float barH = 6f;
                float barBot = top - 6f;
                float barTop = barBot - barH;
                canvas.drawRect(left, barTop, right, barBot, healthBgPaint);
                canvas.drawRect(left, barTop, left + (boxW * hpRatio), barBot, healthPaint);
            } else {
                float barLeft = left - 10f;
                float barRight = left - 4f;
                canvas.drawRect(barLeft, top, barRight, bottom, healthBgPaint);
                canvas.drawRect(barLeft, bottom - (h * hpRatio), barRight, bottom, healthPaint);
            }
        }
        if (CryonexConfig.showPlayerName) {
            String baseName = isBot ? (name != null && !name.trim().isEmpty() ? "[BOT] " + name : "[BOT]") : name;
            boolean inVeh = (currentDrawPlayer != null && currentDrawPlayer.pose == 3);
            String topLabel = isKnocked ? "[KNOCKED] " + baseName
                    : (inVeh ? "[VEH] " + baseName : baseName);
            if (!topLabel.trim().isEmpty()) {
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setColor(isKnocked ? CryonexConfig.colorAlert
                        : (isBot ? CryonexConfig.colorBot
                        : (inVeh ? CryonexConfig.colorVehicle : CryonexConfig.colorText)));
                textPaint.setTextSize(textSize * 0.9f);
                float tw = textPaint.measureText(topLabel);
                float nameY = (CryonexConfig.showHealth && CryonexConfig.hpBarTop) ? (top - 16f) : (top - 8f);
                drawCrispText(canvas, topLabel, x - tw * 0.5f, nameY, textPaint);
            }
        }
        if (CryonexConfig.showDistance && dist > 0f) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor(CryonexConfig.colorText);
            textPaint.setTextSize(textSize);
            String dTxt = Math.round(dist) + "m";
            if (CryonexConfig.showEnemyWeapon && currentDrawPlayer != null
                    && currentDrawPlayer.weapon != null && !currentDrawPlayer.weapon.isEmpty()) {
                if (currentDrawPlayer.weaponAmmo >= 0) {
                    dTxt = currentDrawPlayer.weapon + " [" + currentDrawPlayer.weaponAmmo + "] • " + dTxt;
                } else {
                    dTxt = currentDrawPlayer.weapon + " • " + dTxt;
                }
            }
            float tw = textPaint.measureText(dTxt);
            drawCrispText(canvas, dTxt, x - tw * 0.5f, bottom + textSize + 4f, textPaint);
        }
    }

    private void drawDemoScene(Canvas canvas, float w, float h, float topLineY) {
        float lineOriginX = w * 0.5f;
        float lineOriginY = CryonexConfig.lineFromBottom ? h : topLineY;
        drawPlayerEntity(canvas, w * 0.30f, h * 0.38f, h * 0.24f, 92f, 38f, false, false, "PlayerOne", lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.52f, h * 0.42f, h * 0.16f, 65f, 84f, true, false, "Bot", lineOriginX, lineOriginY);
        drawPlayerEntity(canvas, w * 0.72f, h * 0.45f, h * 0.11f, 0f, 165f, false, true, "SniperX", lineOriginX, lineOriginY);

        if (CryonexConfig.showItems && CryonexConfig.showItemNames) {
            itemPaint.setTextSize(17f);
            if (CryonexConfig.showRareItems) {
                itemPaint.setColor(CryonexConfig.colorRare);
                canvas.drawText("AWM • 24m", w * 0.24f, h * 0.72f, itemPaint);
            }
            if (CryonexConfig.showWeapons) {
                itemPaint.setColor(CryonexConfig.colorItem);
                canvas.drawText("M416 • 31m", w * 0.42f, h * 0.76f, itemPaint);
            }
            if (CryonexConfig.showMeds) {
                itemPaint.setColor(CryonexConfig.colorBot);
                canvas.drawText("First Aid • 19m", w * 0.58f, h * 0.73f, itemPaint);
            }
            if (CryonexConfig.showArmor) {
                itemPaint.setColor(Color.WHITE);
                canvas.drawText("Helmet Lv3 • 42m", w * 0.70f, h * 0.77f, itemPaint);
            }
        }
        if (CryonexConfig.showVehicles) {
            itemPaint.setTextSize(18f);
            itemPaint.setColor(CryonexConfig.colorVehicle);
            canvas.drawText("UAZ • 112m [2/4] HP:95% F:80%", w * 0.62f, h * 0.30f, itemPaint);
        }
    }

    // --- JNI-callable V1.4 Canvas rendering callbacks (invoked by libcryonex.so DrawESP) ---
    private final Player jniTempPlayer = new Player();
    private boolean hasFovTarget = false;
    private float bestFovDistSq = Float.MAX_VALUE;
    private float bestTargetX = 0f;
    private float bestTargetY = 0f;

    private void trackFovCandidate(float x, float y, float h, float dist, boolean isBot, boolean isKnocked,
                                   float[] boneX, float[] boneY, int boneMask) {
        if (!CryonexConfig.aimVisualEnabled) return;
        if (dist > CryonexConfig.aimMaxDist) return;
        if (CryonexConfig.aimIgnoreKnocked && isKnocked) return;
        if (CryonexConfig.aimIgnoreBots && isBot) return;

        float tx = x;
        float ty;
        int mode = CryonexConfig.aimTargetBone;
        if (mode == 0) { // HEAD (bone 0)
            if (boneX != null && boneY != null && (boneMask & 1) != 0) {
                tx = boneX[0];
                ty = boneY[0];
            } else {
                ty = y + h * 0.10f;
            }
        } else if (mode == 1) { // CHEST (bone 2 = spine/chest)
            if (boneX != null && boneY != null && (boneMask & (1 << 2)) != 0) {
                tx = boneX[2];
                ty = boneY[2];
            } else {
                ty = y + h * 0.28f;
            }
        } else { // KNEE (bone 11 = left knee, fallback bone 14 = right knee)
            if (boneX != null && boneY != null && (boneMask & (1 << 11)) != 0) {
                tx = boneX[11];
                ty = boneY[11];
            } else if (boneX != null && boneY != null && (boneMask & (1 << 14)) != 0) {
                tx = boneX[14];
                ty = boneY[14];
            } else {
                ty = y + h * 0.77f;
            }
        }

        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float dx = tx - cx;
        float dy = ty - cy;
        float d2 = dx * dx + dy * dy;
        float r = CryonexConfig.aimFovRadius;
        if (d2 <= r * r && d2 < bestFovDistSq) {
            bestFovDistSq = d2;
            bestTargetX = tx;
            bestTargetY = ty;
            hasFovTarget = true;
        }
    }

    private void drawFovTargetOverlay(Canvas canvas) {
        if (!CryonexConfig.aimVisualEnabled) return;
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;

        if (CryonexConfig.aimShowFov) {
            headPaint.setColor(hasFovTarget ? Color.parseColor("#CCF87171") : Color.parseColor("#9938BDF8"));
            headPaint.setStrokeWidth(2.2f);
            canvas.drawCircle(cx, cy, CryonexConfig.aimFovRadius, headPaint);
        }

        if (hasFovTarget && CryonexConfig.aimShowLine) {
            linePaint.setColor(Color.parseColor("#FFF87171"));
            linePaint.setStrokeWidth(2.4f);
            canvas.drawLine(cx, cy, bestTargetX, bestTargetY, linePaint);

            healthPaint.setColor(Color.parseColor("#FFF87171"));
            canvas.drawCircle(bestTargetX, bestTargetY, 6f, healthPaint);
            headPaint.setColor(Color.WHITE);
            headPaint.setStrokeWidth(1.8f);
            canvas.drawCircle(bestTargetX, bestTargetY, 9f, headPaint);
        }
    }

    public void DrawHud(Canvas canvas, int status, int realPlayers, int bots) {
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float hudTopY = Math.max(20f, h * 0.051f);

        if (CryonexConfig.showHudTop) {
            String leftTxt;
            if (status == 0) {
                leftTxt = "PLY " + realPlayers;
            } else if (status == 2) {
                leftTxt = "WAITING PUBG";
            } else if (status == 4) {
                leftTxt = "SYNCING CAM";
            } else {
                leftTxt = "CONNECTING";
            }
            drawSplitTopHud(canvas, cx, hudTopY, leftTxt, "BOT " + bots);
        }

        if (CryonexConfig.showFps) {
            String footer = "CX V1.4  •  " + mFps + " FPS";
            hudTextPaint.setTextSize(20f);
            hudTextPaint.setColor(Color.parseColor("#FFE2E6EE"));
            float tw = hudTextPaint.measureText(footer);
            float fx = Math.max(18f, w * 0.018f);
            float fy = Math.min(h - 54f, h * 0.926f);
            pillRect.set(fx, fy, fx + tw + 28f, fy + 36f);
            canvas.drawRoundRect(pillRect, 10f, 10f, hudBgPaint);
            canvas.drawText(footer, fx + 14f, fy + 25f, hudTextPaint);
        }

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
    }

    public void DrawPlayer(Canvas canvas, float x, float y, float h, float health, float dist,
                           int team, boolean isBot, boolean isKnocked, int pose,
                           String name, String weapon, float[] boneX, float[] boneY, int boneMask,
                           int weaponAmmo) {
        if (dist > CryonexConfig.maxDistance) return;
        float w = getWidth();
        float sh = getHeight();
        float hudTopY = Math.max(20f, sh * 0.051f);
        float lineOriginX = w * 0.5f;
        float lineOriginY = CryonexConfig.lineFromBottom ? sh
                : (CryonexConfig.lineFromMiddle ? sh * 0.5f : (hudTopY + 46f));

        jniTempPlayer.x = x;
        jniTempPlayer.y = y;
        jniTempPlayer.h = h;
        jniTempPlayer.health = health;
        jniTempPlayer.dist = dist;
        jniTempPlayer.team = team;
        jniTempPlayer.isBot = isBot;
        jniTempPlayer.isKnocked = isKnocked;
        jniTempPlayer.pose = pose;
        jniTempPlayer.name = (name != null) ? name : "";
        jniTempPlayer.weapon = (weapon != null) ? weapon : "";
        jniTempPlayer.weaponAmmo = weaponAmmo;
        jniTempPlayer.hasBones = (boneMask != 0 && boneX != null && boneY != null);
        jniTempPlayer.boneMask = boneMask;
        if (jniTempPlayer.hasBones) {
            int n = Math.min(BONE_COUNT, Math.min(boneX.length, boneY.length));
            System.arraycopy(boneX, 0, jniTempPlayer.boneX, 0, n);
            System.arraycopy(boneY, 0, jniTempPlayer.boneY, 0, n);
        }

        currentDrawPlayer = jniTempPlayer;
        drawPlayerEntity(canvas, x, y, h, health, dist, isBot, isKnocked,
                jniTempPlayer.name, lineOriginX, lineOriginY);
        currentDrawPlayer = null;
        trackFovCandidate(x, y, h, dist, isBot, isKnocked, boneX, boneY, boneMask);
    }

    // Omega-style 360-degree directional off-screen / behind-camera enemy alert badge
    public void DrawAlert360(Canvas canvas, float x, float y, float dist, boolean isBot, boolean isBehind) {
        if (!CryonexConfig.showAlert360 || dist > CryonexConfig.maxDistance) return;
        float w = getWidth();
        float sh = getHeight();
        boolean isLeft = isBehind ? (x < w * 0.5f) : (x < w * 0.5f);
        float clampedY = Math.max(76f, Math.min(sh - 76f, y));
        String txt = isLeft ? ("◀ " + Math.round(dist) + "m") : (Math.round(dist) + "m ▶");

        hudTextPaint.setTextSize(17f);
        float tw = hudTextPaint.measureText(txt);
        float pillW = tw + 20f;
        float pillH = 30f;
        float px = isLeft ? 14f : (w - pillW - 14f);
        float py = clampedY - pillH * 0.5f;

        pillRect.set(px, py, px + pillW, py + pillH);
        healthPaint.setColor(isBot ? Color.parseColor("#CC166534") : Color.parseColor("#CCDC2626"));
        canvas.drawRoundRect(pillRect, 8f, 8f, healthPaint);
        canvas.drawRoundRect(pillRect, 8f, 8f, hudBorderPaint);

        hudTextPaint.setColor(Color.WHITE);
        canvas.drawText(txt, px + 10f, py + 21f, hudTextPaint);
    }

    // Fast zero-blur shadow text (replaces expensive GPU setShadowLayer blur shaders)
    private static void drawCrispText(Canvas canvas, String text, float x, float y, Paint paint) {
        int orig = paint.getColor();
        paint.setColor(Color.BLACK);
        canvas.drawText(text, x + 1.5f, y + 1.5f, paint);
        paint.setColor(orig);
        canvas.drawText(text, x, y, paint);
    }

    public void DrawVehicle(Canvas canvas, String label, float dist, float x, float y,
                            float hp, float fuel, int passengers, int maxSeats) {
        if (CryonexConfig.fightMode || !CryonexConfig.showVehicles || dist > CryonexConfig.vehicleMaxDistance) return;
        itemPaint.setTextAlign(Paint.Align.LEFT);
        itemPaint.setTextSize(17f);
        itemPaint.setColor(CryonexConfig.colorVehicle);

        StringBuilder vs = new StringBuilder(label != null ? label : "Vehicle")
                .append(" • ").append(Math.round(dist)).append("m");
        if (CryonexConfig.showPassengerCount && maxSeats > 0) {
            vs.append(" [").append(passengers).append("/").append(maxSeats).append("]");
        }
        if (CryonexConfig.showVehicleStatus && hp >= 0f) {
            vs.append(" HP:").append(Math.round(hp)).append("%");
            if (fuel >= 0f) vs.append(" F:").append(Math.round(fuel)).append("%");
        }

        Bitmap icon = CryonexConfig.showItemIcons ? ItemIconCache.getVehicleIcon(getContext(), label) : null;
        float textX = x - 36f;
        if (icon != null) {
            canvas.drawBitmap(icon, x - icon.getWidth() - 4f, y - icon.getHeight() * 0.72f, iconPaint);
            textX = x + 4f;
        }
        drawCrispText(canvas, vs.toString(), textX, y, itemPaint);
    }

    public void DrawItem(Canvas canvas, String label, int itemId, int category, float dist, float x, float y) {
        if (CryonexConfig.fightMode || !CryonexConfig.showItems || dist > CryonexConfig.itemMaxDistance) return;
        if (!CryonexConfig.showItemIcons && !CryonexConfig.showItemNames) return;
        if (category == 0 && !CryonexConfig.showWeapons) return;
        if (category == 1 && !CryonexConfig.showRareItems) return;
        if (category == 2 && !CryonexConfig.showMeds) return;
        if (category == 3 && !CryonexConfig.showArmor) return;

        int col = (category == 1) ? CryonexConfig.colorRare
                : (category == 2) ? CryonexConfig.colorBot
                : (category == 3) ? Color.WHITE : CryonexConfig.colorItem;
        itemPaint.setTextAlign(Paint.Align.LEFT);
        itemPaint.setTextSize(15f);
        itemPaint.setColor(col);

        Bitmap icon = CryonexConfig.showItemIcons
                ? ItemIconCache.getIcon(getContext(), itemId, label)
                : null;
        if (CryonexConfig.showItemNames) {
            float textX = x - 24f;
            if (icon != null) {
                canvas.drawBitmap(icon, x - icon.getWidth() - 4f, y - icon.getHeight() * 0.72f, iconPaint);
                textX = x + 4f;
            }
            drawCrispText(canvas, (label != null ? label : "Item") + " • " + Math.round(dist) + "m", textX, y, itemPaint);
        } else if (icon != null) {
            float ix = x - icon.getWidth() * 0.5f;
            float iy = y - icon.getHeight() * 0.5f;
            canvas.drawBitmap(icon, ix, iy, iconPaint);
            String dTxt = Math.round(dist) + "m";
            float tw = itemPaint.measureText(dTxt);
            drawCrispText(canvas, dTxt, x - tw * 0.5f, iy + icon.getHeight() + 14f, itemPaint);
        }
    }

    public void DrawGrenade(Canvas canvas, String label, float dist, float x, float y) {
        itemPaint.setTextAlign(Paint.Align.LEFT);
        itemPaint.setTextSize(19f);
        itemPaint.setColor(Color.parseColor("#FFEF4444"));
        String txt = "! " + (label != null ? label : "GRENADE") + " " + Math.round(dist) + "m !";
        float tw = itemPaint.measureText(txt);
        canvas.drawText(txt, x - tw * 0.5f, y, itemPaint);
    }

    public void DrawLine(Canvas cvs, int a, int r, int g, int b, float thickness, float x1, float y1, float x2, float y2) {
        linePaint.setARGB(a, r, g, b);
        linePaint.setStrokeWidth(thickness);
        cvs.drawLine(x1, y1, x2, y2, linePaint);
    }

    public void DrawRect(Canvas cvs, int a, int r, int g, int b, float thickness, float x, float y, float w, float h) {
        boxPaint.setARGB(a, r, g, b);
        boxPaint.setStrokeWidth(thickness);
        cvs.drawRect(x, y, x + w, y + h, boxPaint);
    }

    public void DrawFilledRect(Canvas cvs, int a, int r, int g, int b, float x, float y, float w, float h) {
        healthPaint.setARGB(a, r, g, b);
        cvs.drawRect(x, y, x + w, y + h, healthPaint);
    }

    public void DrawText(Canvas cvs, int a, int r, int g, int b, String txt, float x, float y, float size) {
        textPaint.setARGB(a, r, g, b);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        cvs.drawText(txt, x, y, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    public void DrawCircle(Canvas cvs, int a, int r, int g, int b, float stroke, float cx, float cy, float radius) {
        headPaint.setARGB(a, r, g, b);
        headPaint.setStrokeWidth(stroke);
        cvs.drawCircle(cx, cy, radius, headPaint);
    }
}
