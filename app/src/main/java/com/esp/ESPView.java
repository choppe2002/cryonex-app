package com.esp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import com.main.CryonexConfig;

public class ESPView extends View {
    private static final int BONE_COUNT = 15;
    private static final int MAX_RADAR_DOTS = 64;

    private static final int FLAG_LOCAL_FIRING = 1;
    private static final int FLAG_LOCAL_ADS    = 2;

    // Pre-parsed color constants (zero Color.parseColor allocations inside onDraw!)
    private static final int COL_HEALTH_BG     = 0xB40D0D0F;
    private static final int COL_HUD_BORDER    = 0x44FFFFFF;
    private static final int COL_HUD_BG        = 0xCC0D111C;
    private static final int COL_HUD_SUBTEXT   = 0xFFE2E8F0;
    private static final int COL_FOOTER_TEXT   = 0xFFE2E6EE;
    private static final int COL_HP_MID        = 0xFFFACC15;
    private static final int COL_DANGER_RED    = 0xFFEF4444;
    private static final int COL_DANGER_BG     = 0xD9991B1B;
    private static final int COL_FOV_IDLE      = 0x9938BDF8;
    private static final int COL_FOV_LOCKED    = 0xDDF87171;
    private static final int COL_FOV_STANDBY   = 0x8894A3B8;
    private static final int COL_LOCK_LINE     = 0xFFF87171;
    private static final int COL_LEAD_CYAN     = 0xFF38BDF8;
    private static final int COL_ALERT_BOT_BG  = 0xCC166534;
    private static final int COL_ALERT_PLY_BG  = 0xCCDC2626;
    private static final int COL_RADAR_BG      = 0xB8090D16;
    private static final int COL_RADAR_RING    = 0x4038BDF8;
    private static final int COL_RADAR_FOV     = 0x2238BDF8;
    private static final int COL_LOS_DOT       = 0xFF4ADE80;
    private static final int COL_FIGHT_BADGE   = 0xD9DC2626;
    private static final int COL_DEMO_BADGE    = 0xD90284C7;

    private static final int[] TEAM_COLORS = {
            0xFF38BDF8, 0xFFF472B6, 0xFFA78BFA, 0xFFFB923C,
            0xFF2DD4BF, 0xFFFACC15, 0xFF60A5FA, 0xFFC084FC
    };

    private static final String[] BONE_LABELS = { "HEAD", "CHEST", "PELVIS", "KNEE" };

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
        boolean isVisible;
        float leadX, leadY;
        String name = "";
        final float[] boneX = new float[BONE_COUNT];
        final float[] boneY = new float[BONE_COUNT];
        boolean hasBones;
        String weapon = "";
        int weaponAmmo = -1;
        int pose;
        int boneMask;
    }

    private volatile boolean running = true;
    private Player currentDrawPlayer = null;
    private final Player jniTempPlayer = new Player();
    private final StringBuilder sb = new StringBuilder(64);

    // Reusable Paints & Shapes
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint skelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
    private final Paint radarFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radarStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final Path clipPath = new Path();
    private final Path radarConePath = new Path();

    // FPS tracking
    private int mFps = 0;
    private int mFpsCounter = 0;
    private long mFpsTime = 0L;
    private long demoStartMs = SystemClock.uptimeMillis();
    private int currentFrameFlags = 0;

    // 2D Tactical Mini-Radar per-frame dot buffer
    private int radarCount = 0;
    private final float[] radarRelX = new float[MAX_RADAR_DOTS];
    private final float[] radarRelY = new float[MAX_RADAR_DOTS];
    private final boolean[] radarIsBot = new boolean[MAX_RADAR_DOTS];
    private final boolean[] radarIsVis = new boolean[MAX_RADAR_DOTS];

    // Non-overlapping 360 alert vertical tracking
    private final float[] leftAlertSlots = new float[12];
    private final float[] rightAlertSlots = new float[12];
    private int leftAlertCnt = 0;
    private int rightAlertCnt = 0;

    // Closest grenade proximity warning
    private boolean hasDangerGrenade = false;
    private float nearestGrenadeDist = 999f;
    private String nearestGrenadeLabel = "FRAG";

    // Target acquisition & smooth reticle tracking state
    private boolean hasFovTarget = false;
    private float bestTargetScore = Float.MAX_VALUE;
    private float bestTargetX = 0f;
    private float bestTargetY = 0f;
    private float bestLeadX = 0f;
    private float bestLeadY = 0f;
    private boolean bestHasLead = false;
    private float bestTargetDist = 0f;
    private boolean bestTargetVis = false;
    private String bestTargetName = "";

    // Smooth reticle state (interpolates smoothly toward locked target with configurable aimSmoothness)
    private boolean reticleInitialized = false;
    private float smoothReticleX = 0f;
    private float smoothReticleY = 0f;

    public ESPView(Context context) {
        super(context);
        CryonexConfig.load(context);

        boxPaint.setStyle(Paint.Style.STROKE);
        skelPaint.setStyle(Paint.Style.STROKE);
        linePaint.setStyle(Paint.Style.STROKE);
        headPaint.setStyle(Paint.Style.STROKE);

        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(2.0f);
        dashPaint.setColor(COL_LEAD_CYAN);
        dashPaint.setPathEffect(new DashPathEffect(new float[]{8f, 6f}, 0f));

        healthBgPaint.setStyle(Paint.Style.FILL);
        healthBgPaint.setColor(COL_HEALTH_BG);
        healthPaint.setStyle(Paint.Style.FILL);

        textPaint.setFakeBoldText(true);
        textPaint.setStyle(Paint.Style.FILL);

        itemPaint.setFakeBoldText(true);
        itemPaint.setStyle(Paint.Style.FILL);

        hudPlyPaint.setStyle(Paint.Style.FILL);
        hudBotPaint.setStyle(Paint.Style.FILL);
        hudBorderPaint.setStyle(Paint.Style.STROKE);
        hudBorderPaint.setStrokeWidth(1.5f);
        hudBorderPaint.setColor(COL_HUD_BORDER);

        hudBgPaint.setStyle(Paint.Style.FILL);
        hudBgPaint.setColor(COL_HUD_BG);

        hudTextPaint.setColor(Color.WHITE);
        hudTextPaint.setTextSize(22f);
        hudTextPaint.setFakeBoldText(true);

        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeWidth(2.4f);
        crossPaint.setColor(Color.WHITE);

        radarFillPaint.setStyle(Paint.Style.FILL);
        radarStrokePaint.setStyle(Paint.Style.STROKE);
        radarStrokePaint.setStrokeWidth(1.6f);
    }

    public void shutdown() {
        running = false;
    }

    private void resetFrameState() {
        hasFovTarget = false;
        bestTargetScore = Float.MAX_VALUE;
        bestHasLead = false;
        bestTargetName = "";
        radarCount = 0;
        leftAlertCnt = 0;
        rightAlertCnt = 0;
        hasDangerGrenade = false;
        nearestGrenadeDist = 999f;
    }

    private void scheduleNextFrame() {
        if (!running) return;
        int fps = CryonexConfig.targetFps;
        if (fps <= 35) {
            postInvalidateDelayed(32L);
        } else if (fps <= 65) {
            postInvalidateOnAnimation();
        } else {
            postInvalidateOnAnimation();
        }
    }

    private void addRadarPoint(float rx, float ry, boolean isBot, boolean isVis) {
        if (radarCount >= MAX_RADAR_DOTS) return;
        if (Float.isNaN(rx) || Float.isInfinite(rx) || Float.isNaN(ry) || Float.isInfinite(ry)) return;
        radarRelX[radarCount] = rx;
        radarRelY[radarCount] = ry;
        radarIsBot[radarCount] = isBot;
        radarIsVis[radarCount] = isVis;
        radarCount++;
    }

    private void drawSplitTopHud(Canvas canvas, float cx, float topY, String leftTxt, String rightTxt, boolean isDemo) {
        hudTextPaint.setTextSize(21f);
        float lw = hudTextPaint.measureText(leftTxt) + 32f;
        float rw = hudTextPaint.measureText(rightTxt) + 32f;
        float totalW = lw + rw;
        float pillH = 40f;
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
        canvas.drawText(leftTxt, leftX + 16f, topY + 27f, hudTextPaint);
        hudTextPaint.setColor(COL_HUD_SUBTEXT);
        canvas.drawText(rightTxt, leftX + lw + 16f, topY + 27f, hudTextPaint);

        // Compact status badge to the right of Top HUD pill (FIGHT or OFFLINE SANDBOX)
        if (CryonexConfig.fightMode || isDemo) {
            String badge = CryonexConfig.fightMode ? "FIGHT" : "SANDBOX";
            hudTextPaint.setTextSize(15f);
            float bw = hudTextPaint.measureText(badge) + 20f;
            float bx = leftX + totalW + 10f;
            float by = topY + 5f;
            pillRect.set(bx, by, bx + bw, by + 30f);
            healthPaint.setColor(CryonexConfig.fightMode ? COL_FIGHT_BADGE : COL_DEMO_BADGE);
            canvas.drawRoundRect(pillRect, 9f, 9f, healthPaint);
            canvas.drawRoundRect(pillRect, 9f, 9f, hudBorderPaint);
            hudTextPaint.setColor(Color.WHITE);
            canvas.drawText(badge, bx + 10f, by + 20f, hudTextPaint);
        }
    }

    private void drawFooterAndCrosshair(Canvas canvas, float w, float h, float cx, float cy) {
        if (CryonexConfig.showFps) {
            sb.setLength(0);
            sb.append("CX V1.6  •  ").append(mFps).append(" FPS");
            if (CryonexConfig.demoMode) sb.append("  •  OFFLINE");
            String footer = sb.toString();
            hudTextPaint.setTextSize(19f);
            hudTextPaint.setColor(COL_FOOTER_TEXT);
            float tw = hudTextPaint.measureText(footer);
            float fx = Math.max(18f, w * 0.018f);
            float fy = Math.min(h - 50f, h * 0.928f);
            pillRect.set(fx, fy, fx + tw + 26f, fy + 34f);
            canvas.drawRoundRect(pillRect, 10f, 10f, hudBgPaint);
            canvas.drawRoundRect(pillRect, 10f, 10f, hudBorderPaint);
            canvas.drawText(footer, fx + 13f, fy + 23f, hudTextPaint);
        }

        if (CryonexConfig.showCrosshair) {
            float sz = CryonexConfig.crosshairSize;
            if (CryonexConfig.crosshairCross) {
                float gap = Math.max(2f, sz * 0.28f);
                crossPaint.setColor(Color.BLACK);
                crossPaint.setStrokeWidth(4.0f);
                canvas.drawLine(cx - sz, cy, cx - gap, cy, crossPaint);
                canvas.drawLine(cx + gap, cy, cx + sz, cy, crossPaint);
                canvas.drawLine(cx, cy - sz, cx, cy - gap, crossPaint);
                canvas.drawLine(cx, cy + gap, cx, cy + sz, crossPaint);

                crossPaint.setColor(CryonexConfig.colorAccent);
                crossPaint.setStrokeWidth(2.2f);
                canvas.drawLine(cx - sz, cy, cx - gap, cy, crossPaint);
                canvas.drawLine(cx + gap, cy, cx + sz, cy, crossPaint);
                canvas.drawLine(cx, cy - sz, cx, cy - gap, crossPaint);
                canvas.drawLine(cx, cy + gap, cx, cy + sz, crossPaint);
            } else {
                crossPaint.setStyle(Paint.Style.FILL);
                crossPaint.setColor(CryonexConfig.colorAccent);
                canvas.drawCircle(cx, cy, Math.max(3f, sz * 0.35f), crossPaint);
                crossPaint.setStyle(Paint.Style.STROKE);
            }
        }
    }

    private void drawMiniRadar(Canvas canvas, float w, float h) {
        if (!CryonexConfig.showRadar) return;
        float density = getResources().getDisplayMetrics().density;
        float size = Math.max(88f, Math.min(168f, CryonexConfig.radarSize)) * density;
        float r = size * 0.5f;
        float cx = Math.max(16f * density, w * 0.022f) + r;
        float cy = Math.max(22f * density, h * 0.065f) + r;
        float range = Math.max(50f, CryonexConfig.radarRange);

        // Background circle
        radarFillPaint.setColor(COL_RADAR_BG);
        canvas.drawCircle(cx, cy, r, radarFillPaint);

        // FOV cone (pointing up = forward)
        radarConePath.reset();
        radarConePath.moveTo(cx, cy);
        radarConePath.lineTo(cx - r * 0.62f, cy - r * 0.78f);
        radarConePath.lineTo(cx + r * 0.62f, cy - r * 0.78f);
        radarConePath.close();
        radarFillPaint.setColor(COL_RADAR_FOV);
        canvas.drawPath(radarConePath, radarFillPaint);

        // Concentric rings + crosshairs
        radarStrokePaint.setColor(COL_RADAR_RING);
        radarStrokePaint.setStrokeWidth(1.2f);
        canvas.drawCircle(cx, cy, r * 0.5f, radarStrokePaint);
        canvas.drawLine(cx - r, cy, cx + r, cy, radarStrokePaint);
        canvas.drawLine(cx, cy - r, cx, cy + r, radarStrokePaint);

        radarStrokePaint.setColor(CryonexConfig.colorAccent);
        radarStrokePaint.setStrokeWidth(1.8f);
        canvas.drawCircle(cx, cy, r, radarStrokePaint);

        // Plot enemies & bots in player-heading-relative space (+rx = right, +ry = forward/up)
        float maxPlotR = r - 7f;
        for (int i = 0; i < radarCount; i++) {
            float nx = (radarRelX[i] / range) * maxPlotR;
            float ny = -(radarRelY[i] / range) * maxPlotR;
            float d = (float) Math.sqrt(nx * nx + ny * ny);
            if (d > maxPlotR) {
                float sc = maxPlotR / d;
                nx *= sc;
                ny *= sc;
            }
            float px = cx + nx;
            float py = cy + ny;
            if (radarIsBot[i]) {
                radarFillPaint.setColor(CryonexConfig.colorBot);
            } else if (radarIsVis[i] && CryonexConfig.showVisibleHighlight) {
                radarFillPaint.setColor(CryonexConfig.colorVisible);
            } else {
                radarFillPaint.setColor(CryonexConfig.colorAlert);
            }
            canvas.drawCircle(px, py, radarIsBot[i] ? 4.2f : 5.2f, radarFillPaint);
        }

        // Local player center marker
        radarFillPaint.setColor(Color.WHITE);
        canvas.drawCircle(cx, cy, 4.5f, radarFillPaint);

        // Range label bottom-center
        hudTextPaint.setTextSize(13f);
        hudTextPaint.setColor(COL_HUD_SUBTEXT);
        sb.setLength(0);
        sb.append(Math.round(range)).append('m');
        String rLbl = sb.toString();
        float tw = hudTextPaint.measureText(rLbl);
        canvas.drawText(rLbl, cx - tw * 0.5f, cy + r - 6f, hudTextPaint);
    }

    private void drawGrenadeDangerBanner(Canvas canvas, float cx, float topY) {
        if (!hasDangerGrenade || !CryonexConfig.showGrenadeBanner) return;
        boolean pulse = ((SystemClock.uptimeMillis() / 220L) % 2L) == 0L;
        sb.setLength(0);
        sb.append("⚠ ").append(nearestGrenadeLabel).append(" INCOMING • ").append(Math.round(nearestGrenadeDist)).append("m ⚠");
        String msg = sb.toString();
        hudTextPaint.setTextSize(19f);
        float tw = hudTextPaint.measureText(msg);
        float pw = tw + 30f;
        float ph = 34f;
        float px = cx - pw * 0.5f;
        pillRect.set(px, topY, px + pw, topY + ph);
        healthPaint.setColor(pulse ? COL_DANGER_RED : COL_DANGER_BG);
        canvas.drawRoundRect(pillRect, 10f, 10f, healthPaint);
        canvas.drawRoundRect(pillRect, 10f, 10f, hudBorderPaint);
        hudTextPaint.setColor(Color.WHITE);
        canvas.drawText(msg, px + 15f, topY + 23f, hudTextPaint);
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

        resetFrameState();
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) {
            scheduleNextFrame();
            return;
        }
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float hudTopY = Math.max(20f, h * 0.048f);

        if (!CryonexConfig.demoMode) {
            try {
                com.main.Overlay.DrawOn(this, canvas);
            } catch (Throwable ignored) {}
            drawMiniRadar(canvas, w, h);
            drawGrenadeDangerBanner(canvas, cx, hudTopY + 50f);
            drawFovTargetOverlay(canvas);
            scheduleNextFrame();
            return;
        }

        // --- AUTHORIZED OFFLINE SANDBOX / ANIMATED AIM & ESP TEST RANGE ---
        currentFrameFlags = FLAG_LOCAL_FIRING | FLAG_LOCAL_ADS;
        if (CryonexConfig.showHudTop) {
            drawSplitTopHud(canvas, cx, hudTopY, "PLY 3", "BOT 1", true);
        }
        drawFooterAndCrosshair(canvas, w, h, cx, cy);
        drawDemoScene(canvas, w, h, hudTopY + 46f, now);
        drawMiniRadar(canvas, w, h);
        drawGrenadeDangerBanner(canvas, cx, hudTopY + 50f);
        drawFovTargetOverlay(canvas);
        scheduleNextFrame();
    }

    private void drawPlayerEntity(Canvas canvas, float x, float y, float h, float health, float dist,
                                  int team, boolean isBot, boolean isKnocked, boolean isVisible,
                                  String name, float lineOriginX, float lineOriginY) {
        float distFactor = Math.max(0.55f, Math.min(1.0f, 1.0f - (dist / 450f) * 0.45f));
        float textSize = Math.max(15f, Math.min(22f, 22f * distFactor));
        float strokeW = Math.max(1.6f, 2.6f * distFactor);

        float boxW = h * 0.5f;
        float left = x - boxW * 0.5f;
        float right = x + boxW * 0.5f;
        float top = y;
        float bottom = y + h;

        boolean highlightVis = isVisible && CryonexConfig.showVisibleHighlight && !isBot && !isKnocked;
        int entityColor = (isKnocked || health < 25f) ? CryonexConfig.colorAlert
                : (isBot ? CryonexConfig.colorBot
                : (highlightVis ? CryonexConfig.colorVisible : CryonexConfig.colorBox));

        if (CryonexConfig.showLine && !(isBot && CryonexConfig.ignoreBotLine)) {
            linePaint.setColor(isBot ? CryonexConfig.colorBot
                    : (highlightVis ? CryonexConfig.colorVisible : CryonexConfig.colorLine));
            linePaint.setStrokeWidth(Math.max(1.2f, 1.6f * distFactor));
            float targetY = CryonexConfig.lineFromBottom ? bottom
                    : (CryonexConfig.lineFromMiddle ? (top + h * 0.5f) : top);
            canvas.drawLine(lineOriginX, lineOriginY, x, targetY, linePaint);
        }

        if (CryonexConfig.showBox && !(isBot && CryonexConfig.ignoreBotBox)) {
            if (CryonexConfig.boxFill) {
                healthPaint.setColor((entityColor & 0x00FFFFFF) | 0x24000000);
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
            skelPaint.setColor(highlightVis ? CryonexConfig.colorVisible : CryonexConfig.colorSkeleton);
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
            headPaint.setColor(highlightVis ? CryonexConfig.colorVisible : CryonexConfig.colorHead);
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
                    : (hpRatio > 0.25f ? COL_HP_MID : CryonexConfig.colorAlert));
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
            boolean inVeh = (currentDrawPlayer != null && currentDrawPlayer.pose == 3);
            sb.setLength(0);
            if (isKnocked) sb.append("[KNK] ");
            else if (inVeh) sb.append("[VEH] ");
            if (isBot) sb.append("[BOT] ");
            if (name != null && !name.isEmpty()) sb.append(name);
            else if (!isBot) sb.append("Enemy");

            String topLabel = sb.toString();
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTextSize(textSize * 0.88f);
            float tw = textPaint.measureText(topLabel);
            float nameY = (CryonexConfig.showHealth && CryonexConfig.hpBarTop) ? (top - 16f) : (top - 8f);

            // Optional Squad/Team color badge pill left of name
            float badgeW = 0f;
            String teamTxt = null;
            if (CryonexConfig.showTeamBadge && team > 0 && !isBot) {
                teamTxt = "T" + team;
                hudTextPaint.setTextSize(textSize * 0.72f);
                badgeW = hudTextPaint.measureText(teamTxt) + 12f;
            }

            float totalLabelW = tw + (badgeW > 0f ? badgeW + 6f : 0f) + (highlightVis ? 12f : 0f);
            float startX = x - totalLabelW * 0.5f;

            if (teamTxt != null) {
                int tCol = TEAM_COLORS[Math.abs(team) % TEAM_COLORS.length];
                pillRect.set(startX, nameY - textSize * 0.78f, startX + badgeW, nameY + 3f);
                healthPaint.setColor((tCol & 0x00FFFFFF) | 0xCC000000);
                canvas.drawRoundRect(pillRect, 5f, 5f, healthPaint);
                hudTextPaint.setColor(0xFF080A10);
                canvas.drawText(teamTxt, startX + 6f, nameY - 1f, hudTextPaint);
                startX += badgeW + 6f;
            }

            if (highlightVis) {
                healthPaint.setColor(COL_LOS_DOT);
                canvas.drawCircle(startX + 4f, nameY - textSize * 0.30f, 4.2f, healthPaint);
                startX += 12f;
            }

            textPaint.setColor(isKnocked ? CryonexConfig.colorAlert
                    : (isBot ? CryonexConfig.colorBot
                    : (inVeh ? CryonexConfig.colorVehicle
                    : (highlightVis ? CryonexConfig.colorVisible : CryonexConfig.colorText))));
            drawCrispText(canvas, topLabel, startX, nameY, textPaint);
        }

        if (CryonexConfig.showDistance && dist > 0f) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor(CryonexConfig.colorText);
            textPaint.setTextSize(textSize * 0.92f);
            sb.setLength(0);
            if (CryonexConfig.showEnemyWeapon && currentDrawPlayer != null
                    && currentDrawPlayer.weapon != null && !currentDrawPlayer.weapon.isEmpty()) {
                sb.append(currentDrawPlayer.weapon);
                if (currentDrawPlayer.weaponAmmo >= 0) {
                    sb.append(" [").append(currentDrawPlayer.weaponAmmo).append(']');
                }
                sb.append(" • ");
            }
            sb.append(Math.round(dist)).append('m');
            String dTxt = sb.toString();
            float tw = textPaint.measureText(dTxt);
            drawCrispText(canvas, dTxt, x - tw * 0.5f, bottom + textSize + 3f, textPaint);
        }
    }

    // Animated 60 FPS Offline Testing Sandbox (exercises ESP boxes, bones, 2D radar, 360 alert, ballistic lead & smooth aiming!)
    private void drawDemoScene(Canvas canvas, float w, float h, float topLineY, long nowMs) {
        float t = (nowMs - demoStartMs) * 0.001f;
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float lineOriginX = cx;
        float lineOriginY = CryonexConfig.lineFromBottom ? h
                : (CryonexConfig.lineFromMiddle ? cy : topLineY);

        // Target 1: Strafing visible enemy crossing through the center FOV ring (ideal for testing Aim Lock + Lead!)
        float p1X = cx + (float) Math.sin(t * 1.15f) * (w * 0.16f);
        float p1Vx = (float) Math.cos(t * 1.15f) * (w * 0.16f) * 1.15f;
        float p1Y = cy - h * 0.11f;
        float p1H = h * 0.24f;
        float p1LeadX = p1X + p1Vx * 0.18f;
        float p1LeadY = p1Y + p1H * 0.16f;
        emitDemoPlayer(canvas, p1X, p1Y, p1H, 92f, 38f, 4, false, false, true, "RunnerOne", "M416", 28,
                p1LeadX, p1LeadY, (p1X - cx) / w * 70f, 36f, lineOriginX, lineOriginY);

        // Target 2: Patrolling Bot on the right
        float p2X = w * 0.70f + (float) Math.sin(t * 0.75f + 1.1f) * (w * 0.06f);
        float p2Y = h * 0.42f;
        float p2H = h * 0.16f;
        emitDemoPlayer(canvas, p2X, p2Y, p2H, 68f, 84f, 99, true, false, false, "Bot_Erangel", "UMP45", 22,
                0f, 0f, 44f, 68f, lineOriginX, lineOriginY);

        // Target 3: Knocked Enemy on left
        float p3X = w * 0.25f;
        float p3Y = h * 0.47f;
        float p3H = h * 0.11f;
        emitDemoPlayer(canvas, p3X, p3Y, p3H, 0f, 118f, 4, false, true, false, "SniperX", "Kar98k", 4,
                0f, 0f, -52f, 82f, lineOriginX, lineOriginY);

        // Target 4: Orbiting off-screen enemy for 360 Alert + 2D Mini-Radar behind-camera test
        float orbAngle = t * 0.7f;
        float orbRx = (float) Math.sin(orbAngle) * 58f;
        float orbRy = -Math.abs((float) Math.cos(orbAngle)) * 48f - 18f;
        DrawAlert360(canvas, orbRx < 0f ? 0f : w, h * 0.52f + (float) Math.sin(t * 1.4f) * (h * 0.16f),
                64f, false, true, orbRx, orbRy);

        // Live Vehicles & Loot in Sandbox (respects Fight Mode)
        if (!CryonexConfig.fightMode) {
            if (CryonexConfig.showVehicles) {
                DrawVehicle(canvas, "UAZ", 112f, w * 0.76f, h * 0.28f, 94f, 78f, 2, 4);
            }
            if (CryonexConfig.showItems) {
                DrawItem(canvas, "AWM", 103003, 1, 24f, w * 0.22f, h * 0.73f);
                DrawItem(canvas, "M416", 101004, 0, 31f, w * 0.41f, h * 0.77f);
                DrawItem(canvas, "First Aid", 601005, 2, 19f, w * 0.60f, h * 0.74f);
                DrawItem(canvas, "Helmet Lv3", 502003, 3, 42f, w * 0.75f, h * 0.78f);
            }
        }

        // Periodic simulated grenade warning (4s on / 5s off)
        if ((nowMs % 9000L) < 4000L) {
            DrawGrenade(canvas, "FRAG", 14f, w * 0.58f, h * 0.62f);
        }
    }

    private void emitDemoPlayer(Canvas canvas, float x, float y, float h, float health, float dist,
                                int team, boolean isBot, boolean isKnocked, boolean isVisible,
                                String name, String weapon, int ammo,
                                float leadX, float leadY, float rx, float ry,
                                float lineOriginX, float lineOriginY) {
        addRadarPoint(rx, ry, isBot, isVisible);
        jniTempPlayer.x = x;
        jniTempPlayer.y = y;
        jniTempPlayer.h = h;
        jniTempPlayer.health = health;
        jniTempPlayer.dist = dist;
        jniTempPlayer.team = team;
        jniTempPlayer.isBot = isBot;
        jniTempPlayer.isKnocked = isKnocked;
        jniTempPlayer.isVisible = isVisible;
        jniTempPlayer.leadX = leadX;
        jniTempPlayer.leadY = leadY;
        jniTempPlayer.pose = 0;
        jniTempPlayer.name = name;
        jniTempPlayer.weapon = weapon;
        jniTempPlayer.weaponAmmo = ammo;
        jniTempPlayer.hasBones = false;
        jniTempPlayer.boneMask = 0;

        currentDrawPlayer = jniTempPlayer;
        drawPlayerEntity(canvas, x, y, h, health, dist, team, isBot, isKnocked, isVisible, name, lineOriginX, lineOriginY);
        currentDrawPlayer = null;
        trackFovCandidate(x, y, h, health, dist, isBot, isKnocked, isVisible, name, null, null, 0, leadX, leadY);
    }

    // --- Visual Aiming / Target Acquisition & Smooth Tracking Overlay ---
    private boolean isAimTriggerSatisfied() {
        int trig = CryonexConfig.aimTriggerMode;
        if (trig == 0) return true; // Always
        boolean firing = (currentFrameFlags & FLAG_LOCAL_FIRING) != 0;
        boolean ads    = (currentFrameFlags & FLAG_LOCAL_ADS) != 0;
        if (trig == 1) return firing;
        if (trig == 2) return ads;
        return firing || ads;
    }

    private void trackFovCandidate(float x, float y, float h, float health, float dist,
                                   boolean isBot, boolean isKnocked, boolean isVisible, String name,
                                   float[] boneX, float[] boneY, int boneMask,
                                   float leadX, float leadY) {
        if (!CryonexConfig.aimVisualEnabled) return;
        if (dist > CryonexConfig.aimMaxDist) return;
        if (CryonexConfig.aimIgnoreKnocked && isKnocked) return;
        if (CryonexConfig.aimIgnoreBots && isBot) return;

        float tx = x;
        float ty;
        int mode = CryonexConfig.aimTargetBone;
        if (mode == 0) { // HEAD (bone 0)
            if (boneX != null && boneY != null && (boneMask & 1) != 0) {
                tx = boneX[0]; ty = boneY[0];
            } else {
                ty = y + h * 0.10f;
            }
        } else if (mode == 1) { // CHEST (bone 2)
            if (boneX != null && boneY != null && (boneMask & (1 << 2)) != 0) {
                tx = boneX[2]; ty = boneY[2];
            } else {
                ty = y + h * 0.28f;
            }
        } else if (mode == 2) { // PELVIS (bone 3)
            if (boneX != null && boneY != null && (boneMask & (1 << 3)) != 0) {
                tx = boneX[3]; ty = boneY[3];
            } else {
                ty = y + h * 0.52f;
            }
        } else { // KNEE (bone 11 / 14)
            if (boneX != null && boneY != null && (boneMask & (1 << 11)) != 0) {
                tx = boneX[11]; ty = boneY[11];
            } else if (boneX != null && boneY != null && (boneMask & (1 << 14)) != 0) {
                tx = boneX[14]; ty = boneY[14];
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
        if (d2 > r * r) return;

        float score;
        if (CryonexConfig.aimPriority == 1) {
            score = dist; // Closest world distance
        } else if (CryonexConfig.aimPriority == 2) {
            score = Math.max(1f, health) * 10f + dist; // Lowest HP
        } else {
            score = d2; // Closest to crosshair
        }
        // Subtle priority boost for currently visible (LOS) enemies
        if (isVisible) score *= 0.85f;

        if (score < bestTargetScore) {
            bestTargetScore = score;
            bestTargetX = tx;
            bestTargetY = ty;
            bestTargetDist = dist;
            bestTargetVis = isVisible;
            bestTargetName = (name != null && !name.isEmpty()) ? name : (isBot ? "BOT" : "Target");
            bestHasLead = (leadX > 1f || leadY > 1f);
            bestLeadX = leadX;
            bestLeadY = leadY;
            hasFovTarget = true;
        }
    }

    private void drawFovTargetOverlay(Canvas canvas) {
        if (!CryonexConfig.aimVisualEnabled) {
            reticleInitialized = false;
            return;
        }
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        boolean triggerActive = isAimTriggerSatisfied();

        if (!reticleInitialized) {
            smoothReticleX = cx;
            smoothReticleY = cy;
            reticleInitialized = true;
        }

        if (CryonexConfig.aimShowFov) {
            int ringCol = (!triggerActive) ? COL_FOV_STANDBY
                    : (hasFovTarget ? COL_FOV_LOCKED : COL_FOV_IDLE);
            headPaint.setColor(ringCol);
            headPaint.setStrokeWidth(hasFovTarget && triggerActive ? 2.6f : 2.0f);
            canvas.drawCircle(cx, cy, CryonexConfig.aimFovRadius, headPaint);
        }

        float goalX = cx;
        float goalY = cy;
        if (hasFovTarget && triggerActive) {
            boolean useLead = CryonexConfig.aimShowLead && bestHasLead;
            goalX = useLead ? bestLeadX : bestTargetX;
            goalY = useLead ? bestLeadY : bestTargetY;

            // Smooth kinematic tracking step controlled by CryonexConfig.aimSmoothness (1..20)
            float alpha = 1.0f / Math.max(1f, (float) CryonexConfig.aimSmoothness * 0.65f);
            smoothReticleX += (goalX - smoothReticleX) * alpha;
            smoothReticleY += (goalY - smoothReticleY) * alpha;

            if (CryonexConfig.aimShowLine) {
                linePaint.setColor(COL_LOCK_LINE);
                linePaint.setStrokeWidth(2.2f);
                canvas.drawLine(cx, cy, bestTargetX, bestTargetY, linePaint);

                // Bone anchor pip
                healthPaint.setColor(COL_LOCK_LINE);
                canvas.drawCircle(bestTargetX, bestTargetY, 5.5f, healthPaint);
                headPaint.setColor(Color.WHITE);
                headPaint.setStrokeWidth(1.6f);
                canvas.drawCircle(bestTargetX, bestTargetY, 8.5f, headPaint);
            }

            // Velocity Lead Diamond Reticle + Dashed Lead Vector
            if (useLead) {
                canvas.drawLine(bestTargetX, bestTargetY, bestLeadX, bestLeadY, dashPaint);
                float d = 7.5f;
                headPaint.setColor(COL_LEAD_CYAN);
                headPaint.setStrokeWidth(2.2f);
                canvas.drawLine(bestLeadX, bestLeadY - d, bestLeadX + d, bestLeadY, headPaint);
                canvas.drawLine(bestLeadX + d, bestLeadY, bestLeadX, bestLeadY + d, headPaint);
                canvas.drawLine(bestLeadX, bestLeadY + d, bestLeadX - d, bestLeadY, headPaint);
                canvas.drawLine(bestLeadX - d, bestLeadY, bestLeadX, bestLeadY - d, headPaint);
            }

            // Smooth Tracking Reticle Ring (clearly shows live kinematic convergence in Offline Sandbox & Overlay!)
            headPaint.setColor(COL_LEAD_CYAN);
            headPaint.setStrokeWidth(2.0f);
            canvas.drawCircle(smoothReticleX, smoothReticleY, 13f, headPaint);
            canvas.drawLine(smoothReticleX - 18f, smoothReticleY, smoothReticleX - 9f, smoothReticleY, headPaint);
            canvas.drawLine(smoothReticleX + 9f, smoothReticleY, smoothReticleX + 18f, smoothReticleY, headPaint);
            canvas.drawLine(smoothReticleX, smoothReticleY - 18f, smoothReticleX, smoothReticleY - 9f, headPaint);
            canvas.drawLine(smoothReticleX, smoothReticleY + 9f, smoothReticleX, smoothReticleY + 18f, headPaint);
        } else {
            // Smoothly recenter reticle when no target locked
            smoothReticleX += (cx - smoothReticleX) * 0.25f;
            smoothReticleY += (cy - smoothReticleY) * 0.25f;
        }

        // Compact Target Lock Telemetry Pill below FOV circle
        if (CryonexConfig.aimShowTelemetry && (hasFovTarget || !triggerActive)) {
            int bIdx = Math.max(0, Math.min(BONE_LABELS.length - 1, CryonexConfig.aimTargetBone));
            sb.setLength(0);
            if (!triggerActive) {
                sb.append("AIM STANDBY • ").append(BONE_LABELS[bIdx]);
            } else {
                float deltaPx = (float) Math.hypot(goalX - cx, goalY - cy);
                sb.append("LOCK: ").append(bestTargetName)
                  .append(" • ").append(BONE_LABELS[bIdx])
                  .append(" • ").append(Math.round(bestTargetDist)).append("m")
                  .append(" • Δ").append(Math.round(deltaPx)).append("px");
                if (bestTargetVis) sb.append(" • LOS");
            }
            String tel = sb.toString();
            hudTextPaint.setTextSize(15f);
            float tw = hudTextPaint.measureText(tel);
            float pw = tw + 22f;
            float px = cx - pw * 0.5f;
            float py = Math.min(getHeight() - 48f, cy + CryonexConfig.aimFovRadius + 12f);
            pillRect.set(px, py, px + pw, py + 28f);
            canvas.drawRoundRect(pillRect, 8f, 8f, hudBgPaint);
            canvas.drawRoundRect(pillRect, 8f, 8f, hudBorderPaint);
            hudTextPaint.setColor(triggerActive && hasFovTarget ? COL_LOCK_LINE : COL_HUD_SUBTEXT);
            canvas.drawText(tel, px + 11f, py + 19f, hudTextPaint);
        }
    }

    // --- JNI-callable V1.6 Canvas rendering callbacks (exact signatures verified with jni/cryonex_jni.cpp) ---

    public void DrawHud(Canvas canvas, int status, int realPlayers, int bots, int frameFlags) {
        currentFrameFlags = frameFlags;
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float hudTopY = Math.max(20f, h * 0.048f);

        if (CryonexConfig.showHudTop) {
            String leftTxt;
            if (status == 0) {
                leftTxt = "PLY " + realPlayers;
            } else if (status == 2) {
                leftTxt = "WAITING PUBG";
            } else if (status == 3) {
                leftTxt = "LOADING UE4";
            } else if (status == 4) {
                leftTxt = "SYNCING CAM";
            } else if (status == 5) {
                leftTxt = "NO MEM PERM";
            } else {
                leftTxt = "CONNECTING";
            }
            drawSplitTopHud(canvas, cx, hudTopY, leftTxt, "BOT " + bots, false);
        }

        drawFooterAndCrosshair(canvas, w, h, cx, cy);
    }

    public void DrawPlayer(Canvas canvas, float x, float y, float h, float health, float dist,
                           int team, boolean isBot, boolean isKnocked, int pose,
                           String name, String weapon, float[] boneX, float[] boneY, int boneMask,
                           int weaponAmmo, boolean isVisible, float leadX, float leadY,
                           float radarX, float radarY) {
        addRadarPoint(radarX, radarY, isBot, isVisible);
        if (dist > CryonexConfig.maxDistance) return;
        float w = getWidth();
        float sh = getHeight();
        float hudTopY = Math.max(20f, sh * 0.048f);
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
        jniTempPlayer.isVisible = isVisible;
        jniTempPlayer.leadX = leadX;
        jniTempPlayer.leadY = leadY;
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
        drawPlayerEntity(canvas, x, y, h, health, dist, team, isBot, isKnocked, isVisible,
                jniTempPlayer.name, lineOriginX, lineOriginY);
        currentDrawPlayer = null;
        trackFovCandidate(x, y, h, health, dist, isBot, isKnocked, isVisible,
                jniTempPlayer.name, boneX, boneY, boneMask, leadX, leadY);
    }

    public void DrawAlert360(Canvas canvas, float x, float y, float dist, boolean isBot, boolean isBehind,
                             float radarX, float radarY) {
        addRadarPoint(radarX, radarY, isBot, false);
        if (!CryonexConfig.showAlert360 || dist > CryonexConfig.maxDistance) return;
        float w = getWidth();
        float sh = getHeight();
        boolean isLeft = (x < w * 0.5f);
        float clampedY = Math.max(82f, Math.min(sh - 82f, y));

        // Prevent overlapping alert pills on the same screen edge
        float[] slots = isLeft ? leftAlertSlots : rightAlertSlots;
        int cnt = isLeft ? leftAlertCnt : rightAlertCnt;
        for (int i = 0; i < cnt; i++) {
            if (Math.abs(clampedY - slots[i]) < 34f) {
                clampedY = Math.min(sh - 82f, slots[i] + 35f);
            }
        }
        if (cnt < slots.length) {
            slots[cnt] = clampedY;
            if (isLeft) leftAlertCnt++;
            else rightAlertCnt++;
        }

        sb.setLength(0);
        if (isLeft) sb.append("◀ ").append(Math.round(dist)).append('m');
        else sb.append(Math.round(dist)).append("m ▶");
        String txt = sb.toString();

        hudTextPaint.setTextSize(16.5f);
        float tw = hudTextPaint.measureText(txt);
        float pillW = tw + 20f;
        float pillH = 29f;
        float px = isLeft ? 14f : (w - pillW - 14f);
        float py = clampedY - pillH * 0.5f;

        pillRect.set(px, py, px + pillW, py + pillH);
        healthPaint.setColor(isBot ? COL_ALERT_BOT_BG : COL_ALERT_PLY_BG);
        canvas.drawRoundRect(pillRect, 8f, 8f, healthPaint);
        canvas.drawRoundRect(pillRect, 8f, 8f, hudBorderPaint);

        hudTextPaint.setColor(Color.WHITE);
        canvas.drawText(txt, px + 10f, py + 20f, hudTextPaint);
    }

    private static void drawCrispText(Canvas canvas, String text, float x, float y, Paint paint) {
        int orig = paint.getColor();
        paint.setColor(Color.BLACK);
        canvas.drawText(text, x + 1.4f, y + 1.4f, paint);
        paint.setColor(orig);
        canvas.drawText(text, x, y, paint);
    }

    public void DrawVehicle(Canvas canvas, String label, float dist, float x, float y,
                            float hp, float fuel, int passengers, int maxSeats) {
        if (CryonexConfig.fightMode || !CryonexConfig.showVehicles || dist > CryonexConfig.vehicleMaxDistance) return;
        itemPaint.setTextAlign(Paint.Align.LEFT);
        itemPaint.setTextSize(16.5f);
        itemPaint.setColor(CryonexConfig.colorVehicle);

        sb.setLength(0);
        sb.append(label != null ? label : "Vehicle").append(" • ").append(Math.round(dist)).append('m');
        if (CryonexConfig.showPassengerCount && maxSeats > 0) {
            sb.append(" [").append(passengers).append('/').append(maxSeats).append(']');
        }
        if (CryonexConfig.showVehicleStatus && hp >= 0f) {
            sb.append(" HP:").append(Math.round(hp)).append('%');
            if (fuel >= 0f) sb.append(" F:").append(Math.round(fuel)).append('%');
        }

        Bitmap icon = CryonexConfig.showItemIcons ? ItemIconCache.getVehicleIcon(getContext(), label) : null;
        float textX = x - 36f;
        if (icon != null) {
            canvas.drawBitmap(icon, x - icon.getWidth() - 4f, y - icon.getHeight() * 0.72f, iconPaint);
            textX = x + 4f;
        }
        drawCrispText(canvas, sb.toString(), textX, y, itemPaint);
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
            sb.setLength(0);
            sb.append(label != null ? label : "Item").append(" • ").append(Math.round(dist)).append('m');
            drawCrispText(canvas, sb.toString(), textX, y, itemPaint);
        } else if (icon != null) {
            float ix = x - icon.getWidth() * 0.5f;
            float iy = y - icon.getHeight() * 0.5f;
            canvas.drawBitmap(icon, ix, iy, iconPaint);
            sb.setLength(0);
            sb.append(Math.round(dist)).append('m');
            String dTxt = sb.toString();
            float tw = itemPaint.measureText(dTxt);
            drawCrispText(canvas, dTxt, x - tw * 0.5f, iy + icon.getHeight() + 14f, itemPaint);
        }
    }

    public void DrawGrenade(Canvas canvas, String label, float dist, float x, float y) {
        String lbl = (label != null && !label.isEmpty()) ? label : "GRENADE";
        if (dist <= 35f && ("FRAG".equalsIgnoreCase(lbl) || "MOLOTOV".equalsIgnoreCase(lbl) || "GRENADE".equalsIgnoreCase(lbl))) {
            if (dist < nearestGrenadeDist) {
                nearestGrenadeDist = dist;
                nearestGrenadeLabel = lbl;
                hasDangerGrenade = true;
            }
        }
        itemPaint.setTextAlign(Paint.Align.LEFT);
        itemPaint.setTextSize(18.5f);
        itemPaint.setColor(COL_DANGER_RED);
        sb.setLength(0);
        sb.append("! ").append(lbl).append(' ').append(Math.round(dist)).append("m !");
        String txt = sb.toString();
        float tw = itemPaint.measureText(txt);
        drawCrispText(canvas, txt, x - tw * 0.5f, y, itemPaint);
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
