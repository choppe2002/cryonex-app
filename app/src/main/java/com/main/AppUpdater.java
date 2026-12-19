package com.main;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.FileProvider;

import com.aurora.hud.BuildConfig;
import com.aurora.hud.R;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * In-app OTA APK updater powered by GitHub Releases (latest/download/update.json).
 * - Cyber-Dark / Cyan animated dialogs (Update Available, Live Download Progress, Floating Status Banner)
 * - Clean player-friendly copy (no build numbers or raw developer commit jargon)
 * - Launches Android Package Installer via FileProvider for seamless in-place updates
 */
public final class AppUpdater {
    private static String manifestUrl() {
        try {
            String u = SplashActivity.updateManifestUrl();
            return (u != null && !u.isEmpty()) ? u : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String fallbackApkUrl() {
        try {
            String u = SplashActivity.apkDownloadUrl();
            return (u != null && !u.isEmpty()) ? u : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static final int BANNER_INFO    = 0;
    public static final int BANNER_SUCCESS = 1;
    public static final int BANNER_ERROR   = 2;
    public static final int BANNER_LOADING = 3;

    private static volatile boolean checkInFlight = false;
    private static volatile boolean alreadyPromptedThisSession = false;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable pendingBannerDismiss = null;
    private static View activeOverlayBanner = null;
    private static WindowManager activeOverlayBannerWm = null;
    private static Runnable pendingOverlayBannerDismiss = null;

    private AppUpdater() {}

    public static final class UpdateInfo {
        public String tag = "";
        public int versionCode = 0;
        public String versionName = "";
        public String apkUrl = "";
        public String changelog = "";
    }

    public static final class StyledProgressHandle {
        public final Dialog dialog;
        public final TextView titleView;
        public final TextView subtitleView;
        public final TextView percentView;
        public final ProgressBar progressBar;
        public final ObjectAnimator pulseAnim;

        StyledProgressHandle(Dialog dialog, TextView titleView, TextView subtitleView,
                             TextView percentView, ProgressBar progressBar, ObjectAnimator pulseAnim) {
            this.dialog = dialog;
            this.titleView = titleView;
            this.subtitleView = subtitleView;
            this.percentView = percentView;
            this.progressBar = progressBar;
            this.pulseAnim = pulseAnim;
        }

        public void setSmoothProgress(int targetPct) {
            int clamped = Math.max(0, Math.min(100, targetPct));
            progressBar.setIndeterminate(false);
            int cur = progressBar.getProgress();
            if (clamped > cur) {
                ObjectAnimator anim = ObjectAnimator.ofInt(progressBar, "progress", cur, clamped);
                anim.setDuration(140L);
                anim.setInterpolator(new DecelerateInterpolator());
                anim.start();
            } else {
                progressBar.setProgress(clamped);
            }
            if (percentView != null) {
                percentView.setText(clamped + "%");
            }
        }

        public void dismissSafe() {
            if (pulseAnim != null) {
                try { pulseAnim.cancel(); } catch (Throwable ignored) {}
            }
            try { dialog.dismiss(); } catch (Throwable ignored) {}
        }
    }

    private static int dp(Activity act, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics()));
    }

    private static GradientDrawable makeRoundedRect(int fillColor, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            gd.setStroke(strokePx, strokeColor);
        }
        return gd;
    }

    private static GradientDrawable makeGradientCard(Activity act) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#F4161B2E"), Color.parseColor("#F80B0F1C")});
        gd.setCornerRadius(dp(act, 22));
        gd.setStroke(dp(act, 1.3f), Color.parseColor("#668B5CF6"));
        return gd;
    }

    /**
     * Unified Aurora Glass glowing circular logo badge (matches Splash, Login, Main & FloatLogo).
     */
    public static FrameLayout buildCircularLogoBadge(Activity act, int sizeDp) {
        FrameLayout logoWrap = new FrameLayout(act);
        logoWrap.setBackgroundResource(R.drawable.logo_glow_circle);
        int pad = dp(act, Math.max(9f, sizeDp * 0.16f));
        logoWrap.setPadding(pad, pad, pad, pad);
        ImageView iv = new ImageView(act);
        iv.setImageResource(R.drawable.hero_logo);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            iv.setClipToOutline(true);
        }
        logoWrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        return logoWrap;
    }

    private static Drawable buildGlowingProgressDrawable(Activity act) {
        float r = dp(act, 8);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(r);
        bg.setColor(Color.parseColor("#FF181D31"));

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6"), Color.parseColor("#FFA855F7")});
        fill.setCornerRadius(r);
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable ld = new LayerDrawable(new Drawable[]{bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
    }

    private static ObjectAnimator startPulseAnimation(View target) {
        ObjectAnimator pulseX = ObjectAnimator.ofFloat(target, "scaleX", 1.0f, 1.07f);
        ObjectAnimator pulseY = ObjectAnimator.ofFloat(target, "scaleY", 1.0f, 1.07f);
        pulseX.setDuration(1200L);
        pulseY.setDuration(1200L);
        pulseX.setRepeatCount(ValueAnimator.INFINITE);
        pulseY.setRepeatCount(ValueAnimator.INFINITE);
        pulseX.setRepeatMode(ValueAnimator.REVERSE);
        pulseY.setRepeatMode(ValueAnimator.REVERSE);
        pulseX.start();
        pulseY.start();
        return pulseX;
    }

    private static void animateDialogEntrance(View card) {
        card.setAlpha(0f);
        card.setScaleX(0.88f);
        card.setScaleY(0.88f);
        card.setTranslationY(24f);

        AnimatorSet set = new AnimatorSet();
        ObjectAnimator a = ObjectAnimator.ofFloat(card, "alpha", 0f, 1f);
        ObjectAnimator sx = ObjectAnimator.ofFloat(card, "scaleX", 0.88f, 1f);
        ObjectAnimator sy = ObjectAnimator.ofFloat(card, "scaleY", 0.88f, 1f);
        ObjectAnimator ty = ObjectAnimator.ofFloat(card, "translationY", 24f, 0f);
        set.playTogether(a, sx, sy, ty);
        set.setDuration(280L);
        set.setInterpolator(new OvershootInterpolator(1.1f));
        set.start();
    }

    private static Dialog wrapInDarkDialog(Activity act, View rootCard, boolean cancelable) {
        Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(cancelable);
        dlg.setCanceledOnTouchOutside(cancelable);

        FrameLayout outer = new FrameLayout(act);
        int sidePad = dp(act, 22);
        outer.setPadding(sidePad, sidePad, sidePad, sidePad);
        outer.addView(rootCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dlg.setContentView(outer);

        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            win.setDimAmount(0.68f);
        }
        animateDialogEntrance(rootCard);
        return dlg;
    }

    private static int dpCtx(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    private static LinearLayout buildAuroraBannerPill(Context ctx, String message, int type) {
        int accentColor;
        if (type == BANNER_SUCCESS) accentColor = Color.parseColor("#FF4ADE80");
        else if (type == BANNER_ERROR) accentColor = Color.parseColor("#FFF87171");
        else accentColor = Color.parseColor("#FF8B5CF6");

        LinearLayout pill = new LinearLayout(ctx);
        pill.setTag("hud_floating_banner");
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#F5161B2E"), Color.parseColor("#F80B0F1C")});
        bg.setCornerRadius(dpCtx(ctx, 24));
        bg.setStroke(dpCtx(ctx, 1.2f), (accentColor & 0x00FFFFFF) | 0xBB000000);
        pill.setBackground(bg);
        pill.setPadding(dpCtx(ctx, 11), dpCtx(ctx, 9), dpCtx(ctx, 16), dpCtx(ctx, 9));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pill.setElevation(dpCtx(ctx, 10));
        }

        // Mini circular glowing Aurora logo badge
        FrameLayout miniHalo = new FrameLayout(ctx);
        miniHalo.setBackgroundResource(R.drawable.logo_glow_circle);
        int mPad = dpCtx(ctx, 3);
        miniHalo.setPadding(mPad, mPad, mPad, mPad);
        ImageView miniLogo = new ImageView(ctx);
        miniLogo.setImageResource(R.drawable.hero_logo);
        miniLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            miniLogo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            miniLogo.setClipToOutline(true);
        }
        miniHalo.addView(miniLogo, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(dpCtx(ctx, 24), dpCtx(ctx, 24));
        mlLp.rightMargin = dpCtx(ctx, 9);
        pill.addView(miniHalo, mlLp);

        if (type == BANNER_LOADING) {
            ProgressBar spin = new ProgressBar(ctx, null, android.R.attr.progressBarStyleSmall);
            spin.setIndeterminate(true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dpCtx(ctx, 15), dpCtx(ctx, 15));
            slp.rightMargin = dpCtx(ctx, 8);
            pill.addView(spin, slp);
        } else {
            View dot = new View(ctx);
            dot.setBackground(makeRoundedRect(accentColor, 0, 0, dpCtx(ctx, 4)));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dpCtx(ctx, 7), dpCtx(ctx, 7));
            dlp.rightMargin = dpCtx(ctx, 8);
            pill.addView(dot, dlp);

            ObjectAnimator blink = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.35f);
            blink.setDuration(700L);
            blink.setRepeatCount(ValueAnimator.INFINITE);
            blink.setRepeatMode(ValueAnimator.REVERSE);
            blink.start();
        }

        TextView tv = new TextView(ctx);
        tv.setText(message != null ? message : "");
        tv.setTextColor(Color.parseColor("#FFF8FAFC"));
        tv.setTextSize(12.5f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setMaxLines(3);
        pill.addView(tv);
        return pill;
    }

    /**
     * Aurora Glass animated floating pill banner for Activities (replaces stock system Toast).
     */
    public static void showBanner(Activity activity, String message, int type) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            View root = activity.findViewById(android.R.id.content);
            if (!(root instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) root;

            if (pendingBannerDismiss != null) {
                MAIN_HANDLER.removeCallbacks(pendingBannerDismiss);
                pendingBannerDismiss = null;
            }
            View old = parent.findViewWithTag("hud_floating_banner");
            if (old != null) parent.removeView(old);

            LinearLayout pill = buildAuroraBannerPill(activity, message, type);

            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            flp.bottomMargin = dp(activity, 34);
            flp.leftMargin = dp(activity, 20);
            flp.rightMargin = dp(activity, 20);
            parent.addView(pill, flp);

            pill.setAlpha(0f);
            pill.setTranslationY(dp(activity, 28));
            AnimatorSet inAnim = new AnimatorSet();
            inAnim.playTogether(
                    ObjectAnimator.ofFloat(pill, "alpha", 0f, 1f),
                    ObjectAnimator.ofFloat(pill, "translationY", dp(activity, 28), 0f));
            inAnim.setDuration(260L);
            inAnim.setInterpolator(new OvershootInterpolator(1.1f));
            inAnim.start();

            long holdMs = (type == BANNER_ERROR) ? 3200L : 2500L;
            pendingBannerDismiss = () -> {
                if (pill.getParent() == null) return;
                AnimatorSet outAnim = new AnimatorSet();
                outAnim.playTogether(
                        ObjectAnimator.ofFloat(pill, "alpha", 1f, 0f),
                        ObjectAnimator.ofFloat(pill, "translationY", 0f, dp(activity, 20)));
                outAnim.setDuration(220L);
                outAnim.setInterpolator(new LinearInterpolator());
                outAnim.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (pill.getParent() instanceof ViewGroup) {
                            ((ViewGroup) pill.getParent()).removeView(pill);
                        }
                    }
                });
                outAnim.start();
            };
            MAIN_HANDLER.postDelayed(pendingBannerDismiss, holdMs);
        });
    }

    /**
     * Aurora Glass animated overlay banner for background Services (FloatLogo / Overlay),
     * replacing stock black Android system Toasts even over the game screen.
     */
    public static void showOverlayBanner(Context ctx, String message, int type) {
        if (ctx == null || message == null || message.isEmpty()) return;
        final Context appCtx = ctx.getApplicationContext();
        MAIN_HANDLER.post(() -> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) {
                    return;
                }
                WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) return;

                if (pendingOverlayBannerDismiss != null) {
                    MAIN_HANDLER.removeCallbacks(pendingOverlayBannerDismiss);
                    pendingOverlayBannerDismiss = null;
                }
                if (activeOverlayBanner != null && activeOverlayBannerWm != null) {
                    try { activeOverlayBannerWm.removeViewImmediate(activeOverlayBanner); } catch (Throwable ignored) {}
                    activeOverlayBanner = null;
                }

                FrameLayout wrap = new FrameLayout(appCtx);
                int padH = dpCtx(appCtx, 16);
                wrap.setPadding(padH, dpCtx(appCtx, 4), padH, dpCtx(appCtx, 4));
                LinearLayout pill = buildAuroraBannerPill(appCtx, message, type);
                wrap.addView(pill, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

                int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                if (AppConfig.hideFromCapture) {
                    flags |= WindowManager.LayoutParams.FLAG_SECURE;
                }
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        layoutType,
                        flags,
                        PixelFormat.TRANSLUCENT);
                lp.dimAmount = 0f;
                lp.setTitle("status_layer");
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.y = dpCtx(appCtx, 38);

                wm.addView(wrap, lp);
                activeOverlayBanner = wrap;
                activeOverlayBannerWm = wm;

                pill.setAlpha(0f);
                pill.setTranslationY(dpCtx(appCtx, 24));
                AnimatorSet inAnim = new AnimatorSet();
                inAnim.playTogether(
                        ObjectAnimator.ofFloat(pill, "alpha", 0f, 1f),
                        ObjectAnimator.ofFloat(pill, "translationY", dpCtx(appCtx, 24), 0f));
                inAnim.setDuration(240L);
                inAnim.setInterpolator(new OvershootInterpolator(1.1f));
                inAnim.start();

                long holdMs = (type == BANNER_ERROR) ? 3200L : 2500L;
                final View targetWrap = wrap;
                pendingOverlayBannerDismiss = () -> {
                    AnimatorSet outAnim = new AnimatorSet();
                    outAnim.playTogether(
                            ObjectAnimator.ofFloat(pill, "alpha", 1f, 0f),
                            ObjectAnimator.ofFloat(pill, "translationY", 0f, dpCtx(appCtx, 18)));
                    outAnim.setDuration(200L);
                    outAnim.setInterpolator(new LinearInterpolator());
                    outAnim.addListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            try { wm.removeViewImmediate(targetWrap); } catch (Throwable ignored) {}
                            if (activeOverlayBanner == targetWrap) activeOverlayBanner = null;
                        }
                    });
                    outAnim.start();
                };
                MAIN_HANDLER.postDelayed(pendingOverlayBannerDismiss, holdMs);
            } catch (Throwable ignored) {}
        });
    }

    /**
     * Reusable sleek Cyber-Dark animated progress dialog (used by OTA download & Offset loader).
     */
    public static StyledProgressHandle showStyledProgressDialog(
            Activity activity, String title, String badgeText, String subtitle,
            boolean showCancel, Runnable onCancel) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 22);
        card.setPadding(p, p, p, p);

        // Pulsing Circular Aurora Logo Badge
        FrameLayout logoWrap = buildCircularLogoBadge(activity, 68);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 68), dp(activity, 68)));
        ObjectAnimator pulseAnim = startPulseAnimation(logoWrap);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(17.5f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 14);
        card.addView(tvTitle, tlp);

        if (badgeText != null && !badgeText.isEmpty()) {
            TextView badge = new TextView(activity);
            badge.setText(badgeText);
            badge.setTextColor(Color.parseColor("#FFA78BFA"));
            badge.setTextSize(11f);
            badge.setTypeface(null, android.graphics.Typeface.BOLD);
            badge.setBackground(makeRoundedRect(
                    Color.parseColor("#248B5CF6"), Color.parseColor("#668B5CF6"),
                    dp(activity, 1), dp(activity, 12)));
            badge.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(activity, 7);
            card.addView(badge, blp);
        }

        TextView tvPct = new TextView(activity);
        tvPct.setText("");
        tvPct.setTextColor(Color.parseColor("#FFA78BFA"));
        tvPct.setTextSize(24f);
        tvPct.setTypeface(null, android.graphics.Typeface.BOLD);
        tvPct.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(activity, 12);
        card.addView(tvPct, plp);

        TextView tvSub = new TextView(activity);
        tvSub.setText(subtitle);
        tvSub.setTextColor(Color.parseColor("#FF94A3B8"));
        tvSub.setTextSize(12.5f);
        tvSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(activity, 4);
        card.addView(tvSub, slp);

        ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setIndeterminate(true);
        pb.setProgressDrawable(buildGlowingProgressDrawable(activity));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 10));
        pblp.topMargin = dp(activity, 14);
        card.addView(pb, pblp);

        Dialog dlg = wrapInDarkDialog(activity, card, false);

        if (showCancel) {
            AppCompatButton btnCancel = new AppCompatButton(activity);
            btnCancel.setText("CANCEL");
            btnCancel.setTextColor(Color.parseColor("#FFF87171"));
            btnCancel.setTextSize(12f);
            btnCancel.setTypeface(null, android.graphics.Typeface.BOLD);
            btnCancel.setAllCaps(true);
            btnCancel.setBackgroundResource(R.drawable.btn_danger);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42));
            clp.topMargin = dp(activity, 18);
            card.addView(btnCancel, clp);
            btnCancel.setOnClickListener(v -> {
                if (onCancel != null) onCancel.run();
                try { pulseAnim.cancel(); } catch (Throwable ignored) {}
                try { dlg.dismiss(); } catch (Throwable ignored) {}
            });
        }

        dlg.show();
        return new StyledProgressHandle(dlg, tvTitle, tvSub, tvPct, pb, pulseAnim);
    }

    /**
     * Reusable sleek Cyber-Dark single-button status modal (e.g., "New version ready to play!").
     */
    public static void showStyledMessageDialog(Activity activity, String title, String message, boolean positive) {
        showStyledMessageDialog(activity, title, message, positive, null, null);
    }

    /**
     * Sleek Cyber-Dark status modal with an optional secondary action button (e.g., "REBOOT NOW").
     */
    public static void showStyledMessageDialog(
            Activity activity, String title, String message, boolean positive,
            String extraActionLabel, Runnable onExtraAction) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 22);
        card.setPadding(p, p, p, p);

        FrameLayout logoWrap = buildCircularLogoBadge(activity, 64);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 64), dp(activity, 64)));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(positive ? Color.parseColor("#FF4ADE80") : Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 14);
        card.addView(tvTitle, tlp);

        TextView tvMsg = new TextView(activity);
        tvMsg.setText(message);
        tvMsg.setTextColor(Color.parseColor("#FFCBD5E1"));
        tvMsg.setTextSize(13.5f);
        tvMsg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(activity, 8);
        card.addView(tvMsg, mlp);

        AppCompatButton btnExtra = null;
        if (extraActionLabel != null && !extraActionLabel.isEmpty() && onExtraAction != null) {
            btnExtra = new AppCompatButton(activity);
            btnExtra.setText(extraActionLabel);
            btnExtra.setTextColor(Color.parseColor("#FFFBBF24"));
            btnExtra.setTextSize(12.5f);
            btnExtra.setTypeface(null, android.graphics.Typeface.BOLD);
            btnExtra.setAllCaps(true);
            btnExtra.setBackgroundResource(R.drawable.btn_gold_glass);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
            elp.topMargin = dp(activity, 18);
            card.addView(btnExtra, elp);
        }

        AppCompatButton btnClose = new AppCompatButton(activity);
        btnClose.setText(btnExtra != null ? "LATER" : "CLOSE");
        btnClose.setTextColor(btnExtra != null ? Color.parseColor("#FFCBD5E1") : Color.parseColor("#FFF8FAFC"));
        btnClose.setTextSize(13f);
        btnClose.setTypeface(null, android.graphics.Typeface.BOLD);
        btnClose.setAllCaps(true);
        btnClose.setBackgroundResource(btnExtra != null ? R.drawable.btn_outline_cyan : R.drawable.btn_primary);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
        blp.topMargin = dp(activity, btnExtra != null ? 10 : 20);
        card.addView(btnClose, blp);

        Dialog dlg = wrapInDarkDialog(activity, card, false);
        if (btnExtra != null) {
            btnExtra.setOnClickListener(v -> {
                try { dlg.dismiss(); } catch (Throwable ignored) {}
                onExtraAction.run();
            });
        }
        btnClose.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        dlg.show();
    }

    /**
     * Sleek Cyber-Dark confirmation modal for resetting (or restoring) a PUBG guest session.
     */
    public static void showStyledGuestResetDialog(
            Activity activity, String gameLabel, String pkg, boolean hasBackup,
            Runnable onConfirmReset, Runnable onRestoreBackup) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 20);
        card.setPadding(p, p, p, p);

        FrameLayout logoWrap = buildCircularLogoBadge(activity, 62);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 62), dp(activity, 62)));
        final ObjectAnimator pulseAnim = startPulseAnimation(logoWrap);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("Reset PUBG Guest Account");
        tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(17.5f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 11);
        card.addView(tvTitle, tlp);

        TextView pill = new TextView(activity);
        pill.setText("TARGET: " + gameLabel.toUpperCase(Locale.US) + " (" + pkg + ")");
        pill.setTextColor(Color.parseColor("#FFFBBF24"));
        pill.setTextSize(10f);
        pill.setTypeface(null, android.graphics.Typeface.BOLD);
        pill.setBackground(makeRoundedRect(
                Color.parseColor("#22FBBF24"), Color.parseColor("#55FBBF24"),
                dp(activity, 1), dp(activity, 12)));
        pill.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(activity, 7);
        card.addView(pill, plp);

        LinearLayout infoBox = new LinearLayout(activity);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setBackground(makeRoundedRect(
                Color.parseColor("#FF0A101D"), Color.parseColor("#FF1D2B44"),
                dp(activity, 1), dp(activity, 14)));
        infoBox.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(activity, 14);

        TextView tvBody = new TextView(activity);
        tvBody.setText("• Force-stops all PUBG Mobile processes\n"
                + "• Snapshots current guest session (device_id, prefs & iMSDK DB)\n"
                + "• Rotates UUID & wipes iMSDK/GCloud/QIMEI guest tokens\n"
                + "• Keeps OBB, Pak maps & graphics settings intact");
        tvBody.setTextColor(Color.parseColor("#FFCBD5E1"));
        tvBody.setTextSize(12.2f);
        tvBody.setLineSpacing(dp(activity, 3), 1.0f);
        infoBox.addView(tvBody);
        card.addView(infoBox, ilp);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(activity, 16);

        AppCompatButton btnCancel = new AppCompatButton(activity);
        btnCancel.setText("CANCEL");
        btnCancel.setTextColor(Color.parseColor("#FF94A3B8"));
        btnCancel.setTextSize(11.5f);
        btnCancel.setTypeface(null, android.graphics.Typeface.BOLD);
        btnCancel.setAllCaps(true);
        btnCancel.setBackgroundResource(R.drawable.btn_outline_cyan);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
        clp.rightMargin = dp(activity, 5);
        btnRow.addView(btnCancel, clp);

        AppCompatButton btnReset = new AppCompatButton(activity);
        btnReset.setText("RESET GUEST");
        btnReset.setTextColor(Color.parseColor("#FFFBBF24"));
        btnReset.setTextSize(11.5f);
        btnReset.setTypeface(null, android.graphics.Typeface.BOLD);
        btnReset.setAllCaps(true);
        btnReset.setBackgroundResource(R.drawable.btn_gold_glass);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1.3f);
        rlp.leftMargin = dp(activity, 5);
        btnRow.addView(btnReset, rlp);

        card.addView(btnRow, brlp);

        AppCompatButton btnRestore = null;
        if (hasBackup && onRestoreBackup != null) {
            btnRestore = new AppCompatButton(activity);
            btnRestore.setText("RESTORE PREVIOUS GUEST BACKUP");
            btnRestore.setTextColor(Color.parseColor("#FFA78BFA"));
            btnRestore.setTextSize(10.5f);
            btnRestore.setTypeface(null, android.graphics.Typeface.BOLD);
            btnRestore.setAllCaps(true);
            btnRestore.setBackgroundResource(R.drawable.btn_outline_cyan);
            LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38));
            rblp.topMargin = dp(activity, 8);
            card.addView(btnRestore, rblp);
        }

        Dialog dlg = wrapInDarkDialog(activity, card, true);
        dlg.setOnDismissListener(d -> {
            try { pulseAnim.cancel(); } catch (Throwable ignored) {}
        });
        btnCancel.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        btnReset.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
            if (onConfirmReset != null) onConfirmReset.run();
        });
        if (btnRestore != null) {
            btnRestore.setOnClickListener(v -> {
                try { dlg.dismiss(); } catch (Throwable ignored) {}
                onRestoreBackup.run();
            });
        }
        dlg.show();
    }

    /**
     * Sleek Cyber-Dark animated Shield Health modal with color-coded status badges.
     */
    public static void showStyledHealthDialog(
            Activity activity, String targetLabel,
            java.util.List<RootShieldToolkit.HealthRow> rows, Runnable onCleanLogs) {
        showStyledHealthDialog(activity, targetLabel, rows, onCleanLogs, null);
    }

    public static void showStyledHealthDialog(
            Activity activity, String targetLabel,
            java.util.List<RootShieldToolkit.HealthRow> rows, Runnable onCleanLogs, Runnable onCleanTmp) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 20);
        card.setPadding(p, p, p, p);

        // Header row: Circular Logo + Title + Target pill
        FrameLayout logoWrap = buildCircularLogoBadge(activity, 62);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 62), dp(activity, 62)));
        final ObjectAnimator pulseAnim = startPulseAnimation(logoWrap);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("Shield Health Check");
        tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 10);
        card.addView(tvTitle, tlp);

        TextView pill = new TextView(activity);
        pill.setText("TARGET: " + targetLabel.toUpperCase(Locale.US));
        pill.setTextColor(Color.parseColor("#FFA78BFA"));
        pill.setTextSize(10.5f);
        pill.setTypeface(null, android.graphics.Typeface.BOLD);
        pill.setBackground(makeRoundedRect(
                Color.parseColor("#248B5CF6"), Color.parseColor("#668B5CF6"),
                dp(activity, 1), dp(activity, 12)));
        pill.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(activity, 6);
        card.addView(pill, plp);

        // Inner dark list card
        LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setBackground(makeRoundedRect(
                Color.parseColor("#FF0A101D"), Color.parseColor("#FF1D2B44"),
                dp(activity, 1), dp(activity, 14)));
        listBox.setPadding(dp(activity, 13), dp(activity, 6), dp(activity, 13), dp(activity, 6));
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblp.topMargin = dp(activity, 14);

        for (int i = 0; i < rows.size(); i++) {
            RootShieldToolkit.HealthRow r = rows.get(i);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(activity, 8), 0, dp(activity, 8));

            TextView tvL = new TextView(activity);
            tvL.setText(r.label);
            tvL.setTextColor(Color.parseColor("#FFCBD5E1"));
            tvL.setTextSize(12f);
            row.addView(tvL, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            int valColor;
            int valBg;
            int valBorder;
            if (r.level == 1) {
                valColor = Color.parseColor("#FF4ADE80");
                valBg = Color.parseColor("#224ADE80");
                valBorder = Color.parseColor("#664ADE80");
            } else if (r.level == 2) {
                valColor = Color.parseColor("#FFFACC15");
                valBg = Color.parseColor("#22FACC15");
                valBorder = Color.parseColor("#66FACC15");
            } else {
                valColor = Color.parseColor("#FF94A3B8");
                valBg = Color.parseColor("#1A94A3B8");
                valBorder = Color.parseColor("#4494A3B8");
            }

            TextView tvV = new TextView(activity);
            tvV.setText(r.value);
            tvV.setTextColor(valColor);
            tvV.setTextSize(10f);
            tvV.setTypeface(null, android.graphics.Typeface.BOLD);
            tvV.setBackground(makeRoundedRect(valBg, valBorder, dp(activity, 1), dp(activity, 8)));
            tvV.setPadding(dp(activity, 8), dp(activity, 3), dp(activity, 8), dp(activity, 3));
            row.addView(tvV);

            listBox.addView(row);

            if (i < rows.size() - 1) {
                View div = new View(activity);
                div.setBackgroundColor(Color.parseColor("#248B5CF6"));
                listBox.addView(div, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 1)));
            }
        }
        card.addView(listBox, lblp);

        // Action row: CLEAN LOGS + CLOSE
        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(activity, 16);

        AppCompatButton btnClean = new AppCompatButton(activity);
        btnClean.setText("CLEAN LOGS");
        btnClean.setTextColor(Color.parseColor("#FFA78BFA"));
        btnClean.setTextSize(11f);
        btnClean.setTypeface(null, android.graphics.Typeface.BOLD);
        btnClean.setAllCaps(true);
        btnClean.setBackgroundResource(R.drawable.btn_outline_cyan);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
        clp.rightMargin = dp(activity, 5);
        btnRow.addView(btnClean, clp);

        AppCompatButton btnCleanTmp = null;
        if (onCleanTmp != null) {
            btnCleanTmp = new AppCompatButton(activity);
            btnCleanTmp.setText("CLEAN /TMP");
            btnCleanTmp.setTextColor(Color.parseColor("#FFFBBF24"));
            btnCleanTmp.setTextSize(10.5f);
            btnCleanTmp.setTypeface(null, android.graphics.Typeface.BOLD);
            btnCleanTmp.setAllCaps(true);
            btnCleanTmp.setBackgroundResource(R.drawable.btn_outline_cyan);
            LinearLayout.LayoutParams tmpLp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
            tmpLp.leftMargin = dp(activity, 4);
            tmpLp.rightMargin = dp(activity, 4);
            btnRow.addView(btnCleanTmp, tmpLp);
        }

        AppCompatButton btnClose = new AppCompatButton(activity);
        btnClose.setText("CLOSE");
        btnClose.setTextColor(Color.parseColor("#FFF8FAFC"));
        btnClose.setTextSize(11.5f);
        btnClose.setTypeface(null, android.graphics.Typeface.BOLD);
        btnClose.setAllCaps(true);
        btnClose.setBackgroundResource(R.drawable.btn_primary);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0, dp(activity, 42), 0.9f);
        xlp.leftMargin = dp(activity, 5);
        btnRow.addView(btnClose, xlp);

        card.addView(btnRow, brlp);

        Dialog dlg = wrapInDarkDialog(activity, card, true);
        dlg.setOnDismissListener(d -> {
            try { pulseAnim.cancel(); } catch (Throwable ignored) {}
        });
        btnClean.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
            if (onCleanLogs != null) onCleanLogs.run();
        });
        if (btnCleanTmp != null) {
            btnCleanTmp.setOnClickListener(v -> {
                try { dlg.dismiss(); } catch (Throwable ignored) {}
                onCleanTmp.run();
            });
        }
        btnClose.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        dlg.show();
    }

    private static android.text.SpannableStringBuilder colorizeShieldLog(String raw) {
        android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder(raw != null ? raw : "");
        if (raw == null || raw.isEmpty()) return ssb;
        String[][] tagColors = new String[][]{
                {"[L3", "#FFF87171"},
                {"[L4", "#FFFBBF24"},
                {"[L6", "#FFC084FC"},
                {"[L7", "#FF38BDF8"},
        };
        for (String[] tc : tagColors) {
            String prefix = tc[0];
            int color = Color.parseColor(tc[1]);
            int idx = 0;
            while ((idx = raw.indexOf(prefix, idx)) >= 0) {
                int end = raw.indexOf(']', idx);
                if (end < 0) break;
                ssb.setSpan(new android.text.style.ForegroundColorSpan(color),
                        idx, end + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        idx, end + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                idx = end + 1;
            }
        }
        return ssb;
    }

    /**
     * Sleek Cyber-Dark animated Blocked Activity modal (replaces plain grey AlertDialog).
     */
    public static void showStyledBlockedActivityDialog(
            Activity activity, long totalBlocked, String summaryBody,
            Runnable onRefresh, Runnable onCopy) {
        showStyledBlockedActivityDialog(activity, totalBlocked, summaryBody, onRefresh, onCopy, null);
    }

    public static void showStyledBlockedActivityDialog(
            Activity activity, long totalBlocked, String summaryBody,
            Runnable onRefresh, Runnable onCopy, Runnable onExport) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 20);
        card.setPadding(p, p, p, p);

        FrameLayout logoWrap = buildCircularLogoBadge(activity, 58);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 58), dp(activity, 58)));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("Aurora Shield Activity");
        tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btlp.topMargin = dp(activity, 10);
        card.addView(tvTitle, btlp);

        TextView countPill = new TextView(activity);
        countPill.setText("TOTAL BLOCKED: " + totalBlocked);
        countPill.setTextColor(totalBlocked > 0 ? Color.parseColor("#FF4ADE80") : Color.parseColor("#FFA78BFA"));
        countPill.setTextSize(11f);
        countPill.setTypeface(null, android.graphics.Typeface.BOLD);
        countPill.setBackground(makeRoundedRect(
                Color.parseColor("#248B5CF6"), Color.parseColor("#668B5CF6"),
                dp(activity, 1), dp(activity, 12)));
        countPill.setPadding(dp(activity, 14), dp(activity, 4), dp(activity, 14), dp(activity, 4));
        LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cplp.topMargin = dp(activity, 8);
        card.addView(countPill, cplp);

        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.setBackground(makeRoundedRect(
                Color.parseColor("#FF0A101D"), Color.parseColor("#FF1D2B44"),
                dp(activity, 1), dp(activity, 14)));
        scroll.setPadding(dp(activity, 13), dp(activity, 11), dp(activity, 13), dp(activity, 11));
        TextView tvBody = new TextView(activity);
        tvBody.setText(colorizeShieldLog(summaryBody));
        tvBody.setTextColor(Color.parseColor("#FFCBD5E1"));
        tvBody.setTextSize(11.5f);
        tvBody.setLineSpacing(dp(activity, 3), 1.0f);
        scroll.addView(tvBody);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 250));
        slp.topMargin = dp(activity, 14);
        card.addView(scroll, slp);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(activity, 16);

        AppCompatButton btnRef = new AppCompatButton(activity);
        btnRef.setText("REFRESH");
        btnRef.setTextColor(Color.parseColor("#FFA78BFA"));
        btnRef.setTextSize(10.5f);
        btnRef.setTypeface(null, android.graphics.Typeface.BOLD);
        btnRef.setBackgroundResource(R.drawable.btn_outline_cyan);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, dp(activity, 40), 1f);
        rlp.rightMargin = dp(activity, 4);
        btnRow.addView(btnRef, rlp);

        AppCompatButton btnCopy = new AppCompatButton(activity);
        btnCopy.setText("COPY");
        btnCopy.setTextColor(Color.parseColor("#FFCBD5E1"));
        btnCopy.setTextSize(10.5f);
        btnCopy.setTypeface(null, android.graphics.Typeface.BOLD);
        btnCopy.setBackgroundResource(R.drawable.btn_outline_cyan);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(activity, 40), 0.8f);
        clp.leftMargin = dp(activity, 4);
        clp.rightMargin = dp(activity, 4);
        btnRow.addView(btnCopy, clp);

        AppCompatButton btnExport = null;
        if (onExport != null) {
            btnExport = new AppCompatButton(activity);
            btnExport.setText("EXPORT");
            btnExport.setTextColor(Color.parseColor("#FF4ADE80"));
            btnExport.setTextSize(10.5f);
            btnExport.setTypeface(null, android.graphics.Typeface.BOLD);
            btnExport.setBackgroundResource(R.drawable.btn_outline_cyan);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, dp(activity, 40), 0.9f);
            elp.leftMargin = dp(activity, 4);
            elp.rightMargin = dp(activity, 4);
            btnRow.addView(btnExport, elp);
        }

        AppCompatButton btnClose = new AppCompatButton(activity);
        btnClose.setText("CLOSE");
        btnClose.setTextColor(Color.parseColor("#FFF8FAFC"));
        btnClose.setTextSize(11f);
        btnClose.setTypeface(null, android.graphics.Typeface.BOLD);
        btnClose.setBackgroundResource(R.drawable.btn_primary);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0, dp(activity, 40), 0.9f);
        xlp.leftMargin = dp(activity, 4);
        btnRow.addView(btnClose, xlp);

        card.addView(btnRow, brlp);

        Dialog dlg = wrapInDarkDialog(activity, card, true);
        btnRef.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
            if (onRefresh != null) onRefresh.run();
        });
        btnCopy.setOnClickListener(v -> {
            if (onCopy != null) onCopy.run();
        });
        if (btnExport != null) {
            btnExport.setOnClickListener(v -> onExport.run());
        }
        btnClose.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        dlg.show();
    }

    public static void checkForUpdate(Activity activity, boolean silent) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (silent && alreadyPromptedThisSession) return;
        if (checkInFlight) {
            if (!silent) {
                showBanner(activity, "Already checking for updates...", BANNER_LOADING);
            }
            return;
        }

        checkInFlight = true;
        if (!silent) {
            showBanner(activity, "Checking for latest update...", BANNER_LOADING);
        }

        new Thread(() -> {
            UpdateInfo info = null;
            try {
                info = fetchLatestManifest();
            } catch (Exception ignored) {
            } finally {
                checkInFlight = false;
            }

            final UpdateInfo finalInfo = info;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (finalInfo == null) {
                    if (!silent) {
                        showBanner(activity, "Could not reach update server", BANNER_ERROR);
                    }
                    return;
                }

                boolean isNewer = finalInfo.versionCode > BuildConfig.VERSION_CODE;
                if (isNewer) {
                    alreadyPromptedThisSession = true;
                    showUpdateAvailableDialog(activity, finalInfo);
                } else if (!silent) {
                    showBanner(activity, "You're on the latest version (v" + BuildConfig.VERSION_NAME + ")", BANNER_SUCCESS);
                }
            });
        }).start();
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, int connectMs, int readMs) throws IOException {
        String current = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "AuroraApp/" + BuildConfig.VERSION_NAME);
            conn.setRequestProperty("Connection", "close");

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Empty redirect location");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static UpdateInfo fetchLatestManifest() throws Exception {
        HttpURLConnection conn = null;
        try {
            String manifest = manifestUrl();
            if (manifest.isEmpty()) throw new IOException("Update endpoint unavailable");
            conn = openFollowingRedirects(manifest, 10000, 12000);
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject obj = new JSONObject(sb.toString());
            UpdateInfo info = new UpdateInfo();
            info.tag = obj.optString("tag", "");
            info.versionCode = obj.optInt("versionCode", 0);
            info.versionName = obj.optString("versionName", info.tag);
            String fallbackApk = fallbackApkUrl();
            info.apkUrl = obj.optString("apkUrl", fallbackApk);
            info.changelog = obj.optString("changelog", "");
            if (info.apkUrl.isEmpty()) info.apkUrl = fallbackApk;
            return info;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void showUpdateAvailableDialog(Activity activity, UpdateInfo info) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeGradientCard(activity));
        int p = dp(activity, 22);
        card.setPadding(p, p, p, p);

        // Pulsing Circular Logo Badge
        FrameLayout logoWrap = buildCircularLogoBadge(activity, 68);
        card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 68), dp(activity, 68)));
        final ObjectAnimator pulseAnim = startPulseAnimation(logoWrap);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("New Update Available");
        tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
        tvTitle.setTextSize(19f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(activity, 14);
        card.addView(tvTitle, tlp);

        // Clean version pill (no build numbers)
        TextView verPill = new TextView(activity);
        verPill.setText("v" + BuildConfig.VERSION_NAME + "   →   v" + info.versionName);
        verPill.setTextColor(Color.parseColor("#FFA78BFA"));
        verPill.setTextSize(12f);
        verPill.setTypeface(null, android.graphics.Typeface.BOLD);
        verPill.setBackground(makeRoundedRect(
                Color.parseColor("#248B5CF6"), Color.parseColor("#668B5CF6"),
                dp(activity, 1), dp(activity, 14)));
        verPill.setPadding(dp(activity, 14), dp(activity, 5), dp(activity, 14), dp(activity, 5));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = dp(activity, 9);
        card.addView(verPill, vlp);

        // Simple player-friendly highlights box (no raw technical commit strings)
        LinearLayout notesBox = new LinearLayout(activity);
        notesBox.setOrientation(LinearLayout.VERTICAL);
        notesBox.setBackground(makeRoundedRect(
                Color.parseColor("#FF0B0E1A"), Color.parseColor("#384C5D8C"),
                dp(activity, 1), dp(activity, 14)));
        notesBox.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(activity, 16);

        TextView tvNotesHead = new TextView(activity);
        tvNotesHead.setText("WHAT'S NEW");
        tvNotesHead.setTextColor(Color.parseColor("#FFA78BFA"));
        tvNotesHead.setTextSize(10f);
        tvNotesHead.setLetterSpacing(0.14f);
        tvNotesHead.setTypeface(null, android.graphics.Typeface.BOLD);
        notesBox.addView(tvNotesHead);

        TextView tvNotesBody = new TextView(activity);
        tvNotesBody.setText(formatSimpleChangelog(info.changelog));
        tvNotesBody.setTextColor(Color.parseColor("#FFCBD5E1"));
        tvNotesBody.setTextSize(12.5f);
        tvNotesBody.setLineSpacing(dp(activity, 4), 1.0f);
        LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nblp.topMargin = dp(activity, 7);
        notesBox.addView(tvNotesBody, nblp);
        card.addView(notesBox, nlp);

        // Action row: LATER + UPDATE NOW
        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(activity, 18);

        AppCompatButton btnLater = new AppCompatButton(activity);
        btnLater.setText("LATER");
        btnLater.setTextColor(Color.parseColor("#FFCBD5E1"));
        btnLater.setTextSize(12f);
        btnLater.setTypeface(null, android.graphics.Typeface.BOLD);
        btnLater.setAllCaps(true);
        btnLater.setBackgroundResource(R.drawable.btn_outline_cyan);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
        llp.rightMargin = dp(activity, 6);
        btnRow.addView(btnLater, llp);

        AppCompatButton btnUpdate = new AppCompatButton(activity);
        btnUpdate.setText("UPDATE NOW");
        btnUpdate.setTextColor(Color.parseColor("#FFF8FAFC"));
        btnUpdate.setTextSize(12.5f);
        btnUpdate.setTypeface(null, android.graphics.Typeface.BOLD);
        btnUpdate.setAllCaps(true);
        btnUpdate.setBackgroundResource(R.drawable.btn_primary);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1.35f);
        ulp.leftMargin = dp(activity, 6);
        btnRow.addView(btnUpdate, ulp);

        card.addView(btnRow, rlp);

        Dialog dlg = wrapInDarkDialog(activity, card, true);
        dlg.setOnDismissListener(d -> {
            try { pulseAnim.cancel(); } catch (Throwable ignored) {}
        });
        btnLater.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
        });
        btnUpdate.setOnClickListener(v -> {
            try { dlg.dismiss(); } catch (Throwable ignored) {}
            startDownloadAndInstall(activity, info);
        });
        dlg.show();
    }

    private static String formatSimpleChangelog(String raw) {
        String fallback = "✦  Bug fixes and improvements\n✦  Better stability and performance";
        if (raw == null || raw.trim().isEmpty()) return fallback;
        String cleaned = raw.trim();
        int colonIdx = cleaned.indexOf(':');
        if (colonIdx > 0 && colonIdx < 40 && cleaned.substring(0, colonIdx).toLowerCase(Locale.US).contains("aurora")) {
            cleaned = cleaned.substring(colonIdx + 1).trim();
        }
        String[] parts = cleaned.contains("\n")
                ? cleaned.split("\\r?\\n")
                : cleaned.split("\\s*(?:;|\\s\\+\\s|\\s&\\s)\\s*");
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String p : parts) {
            if (p == null) continue;
            String item = p.trim().replaceAll("^[✦•\\-*]+\\s*", "").trim();
            if (item.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append("✦  ").append(item);
            if (++count >= 3) break;
        }
        return sb.length() > 0 ? sb.toString() : fallback;
    }

    private static void startDownloadAndInstall(Activity activity, UpdateInfo info) {
        final boolean[] cancelled = {false};
        final StyledProgressHandle prog = showStyledProgressDialog(
                activity,
                "Updating Aurora",
                "Aurora v" + info.versionName,
                "Connecting to server...",
                true,
                () -> cancelled[0] = true);
        prog.percentView.setText("0%");

        new Thread(() -> {
            File outDir = new File(activity.getCacheDir(), "updates");
            if (!outDir.exists()) outDir.mkdirs();
            File tmpFile = new File(outDir, "Aurora-update.apk.part");
            File apkFile = new File(outDir, "Aurora-update.apk");

            HttpURLConnection conn = null;
            try {
                conn = openFollowingRedirects(info.apkUrl, 15000, 30000);
                int code = conn.getResponseCode();
                if (code != 200) throw new IOException("HTTP " + code);

                long total = conn.getContentLengthLong();
                long downloaded = 0L;
                byte[] buf = new byte[16384];

                try (InputStream is = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    int n;
                    long lastUi = 0L;
                    while ((n = is.read(buf)) != -1) {
                        if (cancelled[0]) {
                            tmpFile.delete();
                            return;
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi >= 100L) {
                            lastUi = now;
                            final long dBytes = downloaded;
                            final long tBytes = total;
                            activity.runOnUiThread(() -> {
                                if (activity.isFinishing() || activity.isDestroyed()) return;
                                if (tBytes > 0) {
                                    int pct = (int) Math.min(100L, (dBytes * 100L) / tBytes);
                                    prog.setSmoothProgress(pct);
                                    prog.subtitleView.setText(String.format(Locale.US,
                                            "%.2f MB  /  %.2f MB",
                                            dBytes / 1048576.0, tBytes / 1048576.0));
                                } else {
                                    prog.percentView.setText("...");
                                    prog.subtitleView.setText(String.format(Locale.US,
                                            "Downloaded %.2f MB", dBytes / 1048576.0));
                                }
                            });
                        }
                    }
                    fos.flush();
                }

                if (tmpFile.length() < 100_000L) {
                    throw new IOException("Downloaded file too small");
                }
                if (apkFile.exists()) apkFile.delete();
                if (!tmpFile.renameTo(apkFile)) {
                    throw new IOException("Failed to stage APK file");
                }

                // Attempt silent automatic root install (pipe-streamed to bypass SELinux FD block) + auto-relaunch
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    prog.setSmoothProgress(100);
                    prog.subtitleView.setText("Installing update automatically...");
                });

                boolean rootAutoStarted = tryRootAutoInstallAndRelaunch(activity.getPackageName(), apkFile);
                if (rootAutoStarted) {
                    // Self-update pm install-commit kills this process and relaunches SplashActivity.
                    // Wait briefly; if still alive after timeout, fall back to system installer.
                    try { Thread.sleep(10000L); } catch (InterruptedException ignored) {}
                }

                activity.runOnUiThread(() -> {
                    prog.dismissSafe();
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        launchApkInstallerWithPermissionCheck(activity, apkFile);
                    }
                });
            } catch (Exception e) {
                tmpFile.delete();
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                activity.runOnUiThread(() -> {
                    prog.dismissSafe();
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        showBanner(activity, "Download failed: " + msg, BANNER_ERROR);
                    }
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    /**
     * Silently installs the downloaded Aurora APK via root using pm install-create + piped
     * pm install-write (avoiding SELinux Binder FD rejection) and commits + relaunches SplashActivity
     * in a detached root subshell so self-kill during package replacement doesn't abort the relaunch.
     */
    private static boolean tryRootAutoInstallAndRelaunch(String pkgName, File apkFile) {
        if (apkFile == null || !apkFile.exists() || apkFile.length() < 100_000L) return false;
        String safePkg = (pkgName != null ? pkgName : "com.aurora.hud").replaceAll("[^a-zA-Z0-9._-]", "");
        if (safePkg.isEmpty()) safePkg = "com.aurora.hud";
        String safePath = apkFile.getAbsolutePath().replace("'", "'\"'\"'");
        long size = apkFile.length();
        String script =
                "APK='" + safePath + "'; " +
                "SZ=" + size + "; " +
                "PKG='" + safePkg + "'; " +
                "SID=$(pm install-create -r -g --user 0 2>/dev/null | sed -n 's/.*\\[\\([0-9]*\\)\\].*/\\1/p' | head -n 1); " +
                "[ -n \"$SID\" ] || SID=$(pm install-create -r -g 2>/dev/null | sed -n 's/.*\\[\\([0-9]*\\)\\].*/\\1/p' | head -n 1); " +
                "[ -n \"$SID\" ] || SID=$(pm install-create -r 2>/dev/null | sed -n 's/.*\\[\\([0-9]*\\)\\].*/\\1/p' | head -n 1); " +
                "if [ -z \"$SID\" ]; then echo SG_OTA_FAIL; exit 0; fi; " +
                "if ! cat \"$APK\" | pm install-write -S \"$SZ\" \"$SID\" base.apk - >/dev/null 2>&1; then " +
                "  pm install-abandon \"$SID\" >/dev/null 2>&1 || true; echo SG_OTA_FAIL; exit 0; " +
                "fi; " +
                "COMMIT_CMD=\"if pm install-commit $SID >/dev/null 2>&1; then " +
                "rm -f '$APK' 2>/dev/null || true; sleep 0.7; " +
                "am start -n $PKG/com.main.SplashActivity -f 0x10008000 >/dev/null 2>&1 || " +
                "monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true; " +
                "else pm install-abandon $SID >/dev/null 2>&1 || true; fi\"; " +
                "if command -v setsid >/dev/null 2>&1; then setsid sh -c \"$COMMIT_CMD\" </dev/null >/dev/null 2>&1 & " +
                "else nohup sh -c \"$COMMIT_CMD\" </dev/null >/dev/null 2>&1 & fi; " +
                "echo SG_OTA_COMMITTING";
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", script});
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) out.append(line).append('\n');
            }
            p.waitFor();
            return out.toString().contains("SG_OTA_COMMITTING");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void launchApkInstallerWithPermissionCheck(Activity activity, File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setBackground(makeGradientCard(activity));
            int p = dp(activity, 22);
            card.setPadding(p, p, p, p);

            FrameLayout logoWrap = buildCircularLogoBadge(activity, 60);
            card.addView(logoWrap, new LinearLayout.LayoutParams(dp(activity, 60), dp(activity, 60)));

            TextView tvTitle = new TextView(activity);
            tvTitle.setText("Allow App Updates");
            tvTitle.setTextColor(Color.parseColor("#FFF8FAFC"));
            tvTitle.setTextSize(17.5f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(activity, 12);
            card.addView(tvTitle, tlp);

            TextView tvMsg = new TextView(activity);
            tvMsg.setText("Enable 'Allow from this source' for Aurora so updates can install directly inside the app.");
            tvMsg.setTextColor(Color.parseColor("#FFCBD5E1"));
            tvMsg.setTextSize(13f);
            tvMsg.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(activity, 10);
            card.addView(tvMsg, mlp);

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(activity, 18);

            AppCompatButton btnCancel = new AppCompatButton(activity);
            btnCancel.setText("CANCEL");
            btnCancel.setTextColor(Color.parseColor("#FFCBD5E1"));
            btnCancel.setTextSize(12f);
            btnCancel.setTypeface(null, android.graphics.Typeface.BOLD);
            btnCancel.setBackgroundResource(R.drawable.btn_outline_cyan);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
            clp.rightMargin = dp(activity, 6);
            row.addView(btnCancel, clp);

            AppCompatButton btnSettings = new AppCompatButton(activity);
            btnSettings.setText("OPEN SETTINGS");
            btnSettings.setTextColor(Color.parseColor("#FFF8FAFC"));
            btnSettings.setTextSize(12f);
            btnSettings.setTypeface(null, android.graphics.Typeface.BOLD);
            btnSettings.setBackgroundResource(R.drawable.btn_primary);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1.3f);
            slp.leftMargin = dp(activity, 6);
            row.addView(btnSettings, slp);
            card.addView(row, rlp);

            Dialog permDlg = wrapInDarkDialog(activity, card, true);
            btnCancel.setOnClickListener(v -> permDlg.dismiss());
            btnSettings.setOnClickListener(v -> {
                permDlg.dismiss();
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName()));
                    activity.startActivity(i);
                } catch (Exception e) {
                    showBanner(activity, "Open Settings -> Install unknown apps -> Aurora", BANNER_INFO);
                }
            });
            permDlg.show();
            return;
        }
        launchApkInstaller(activity, apkFile);
    }

    private static void launchApkInstaller(Activity activity, File apkFile) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            showBanner(activity, "Installer launch failed", BANNER_ERROR);
        }
    }
}
