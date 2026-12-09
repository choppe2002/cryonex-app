package com.main;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Animated ambient aurora background matching the deep obsidian + glowing
 * indigo/violet & cyan/teal radial orbs aesthetic.
 */
public class AuroraBackgroundView extends View {
    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();

    private Shader orb1Shader;
    private Shader orb2Shader;
    private Shader orb3Shader;
    private float baseRadius1;
    private float baseRadius2;
    private float baseRadius3;

    private float phase = 0f;
    private ValueAnimator animator;

    public AuroraBackgroundView(Context context) {
        super(context);
        init();
    }

    public AuroraBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AuroraBackgroundView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setWillNotDraw(false);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        float minDim = Math.min(w, h);
        baseRadius1 = minDim * 0.72f;
        baseRadius2 = minDim * 0.78f;
        baseRadius3 = minDim * 0.56f;

        orb1Shader = new RadialGradient(0f, 0f, baseRadius1,
                new int[]{0x486366F1, 0x227C3AED, 0x00000000},
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP);

        orb2Shader = new RadialGradient(0f, 0f, baseRadius2,
                new int[]{0x4014B8A6, 0x1D0EA5E9, 0x00000000},
                new float[]{0f, 0.50f, 1f},
                Shader.TileMode.CLAMP);

        orb3Shader = new RadialGradient(0f, 0f, baseRadius3,
                new int[]{0x2CF43F5E, 0x18A855F7, 0x00000000},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.parseColor("#FF080A12"));
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || orb1Shader == null) return;

        double rad = phase * Math.PI * 2.0;

        float x1 = w * 0.14f + (float) Math.sin(rad) * (w * 0.08f);
        float y1 = h * 0.14f + (float) Math.cos(rad) * (h * 0.05f);
        drawOrb(canvas, orb1Shader, x1, y1, baseRadius1);

        float x2 = w * 0.86f + (float) Math.cos(rad * 0.9) * (w * 0.08f);
        float y2 = h * 0.84f + (float) Math.sin(rad * 0.9) * (h * 0.06f);
        drawOrb(canvas, orb2Shader, x2, y2, baseRadius2);

        float x3 = w * 0.80f + (float) Math.sin(rad * 1.2 + 1.4) * (w * 0.07f);
        float y3 = h * 0.24f + (float) Math.cos(rad * 1.2 + 1.4) * (h * 0.06f);
        drawOrb(canvas, orb3Shader, x3, y3, baseRadius3);
    }

    private void drawOrb(Canvas canvas, Shader shader, float cx, float cy, float radius) {
        shaderMatrix.setTranslate(cx, cy);
        shader.setLocalMatrix(shaderMatrix);
        orbPaint.setShader(shader);
        canvas.drawCircle(cx, cy, radius, orbPaint);
    }

    private void startAnim() {
        if (animator != null && animator.isRunning()) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(14000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopAnim() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) {
            startAnim();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            startAnim();
        } else {
            stopAnim();
        }
    }
}
