package com.esp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import androidx.core.view.InputDeviceCompat;
import androidx.core.view.ViewCompat;
import com.cryonex.app.R;
import com.main.Overlay;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/* JADX INFO: loaded from: classes.dex */
public class ESPView extends View implements Runnable {
    private static final int[] OTH_NAME = {R.drawable.ic_clear_enemy, R.drawable.ic_clear_boot, R.drawable.ic_danger_enemy, R.drawable.ic_danger_boot};
    private static int Pos;
    private static int Size;
    private static int itemPosition;
    private static int itemSize;
    static long sleepTime;
    int FPS;
    Bitmap[] OTHER;
    Bitmap bitmap;
    SimpleDateFormat formatter;
    private int mFPS;
    private int mFPSCounter;
    private long mFPSTime;
    Paint mFilledPaint;
    Paint mFilledPaint2;
    Paint mStrokePaint;
    Paint mStrokePaint2;
    Paint mTextPaint;
    Paint mTextPaint2;
    Paint mTextPaint3;
    Thread mThread;
    Bitmap out;
    Paint p;
    Date time;

    public static void ChangePosition(int i) {
        Pos = i;
    }

    public static void ChangeSize(int i) {
        Size = i;
    }

    public static void ChangeitemPosition(int i) {
        itemPosition = i;
    }

    public static void ChangeitemSize(int i) {
        itemSize = i;
    }

    private String getWeapon(int i) {
        if (i == 101006) {
            return "AUG";
        }
        if (i == 101008) {
            return "M762";
        }
        if (i == 101003) {
            return "SCAR-L";
        }
        if (i == 101004) {
            return "M416";
        }
        if (i == 101002) {
            return "M16A-4";
        }
        if (i == 101009) {
            return "Mk47 Mutant";
        }
        if (i == 101010) {
            return "G36C";
        }
        if (i == 101007) {
            return "QBZ";
        }
        if (i == 101001) {
            return "AKM";
        }
        if (i == 101005) {
            return "Groza";
        }
        if (i == 102005) {
            return "Bizon";
        }
        if (i == 102004) {
            return "TommyGun";
        }
        if (i == 102007) {
            return "MP5K";
        }
        if (i == 102002) {
            return "UMP";
        }
        if (i == 102003) {
            return "Vector";
        }
        if (i == 102001) {
            return "Uzi";
        }
        if (i == 105002) {
            return "DP28";
        }
        if (i == 105001) {
            return "M249";
        }
        if (i == 103003) {
            return "AWM";
        }
        if (i == 103010) {
            return "QBU";
        }
        if (i == 103009) {
            return "SLR";
        }
        if (i == 103004) {
            return "SKS";
        }
        if (i == 103006) {
            return "Mini14";
        }
        if (i == 103002) {
            return "M24";
        }
        if (i == 103001) {
            return "Kar98k";
        }
        if (i == 103005) {
            return "VSS";
        }
        if (i == 103008) {
            return "Win94";
        }
        if (i == 103007) {
            return "Mk14";
        }
        if (i == 104003) {
            return "S12K";
        }
        if (i == 104004) {
            return "DBS";
        }
        if (i == 104001) {
            return "S686";
        }
        if (i == 104002) {
            return "S1897";
        }
        if (i == 108003) {
            return "Sickle";
        }
        if (i == 108001) {
            return "Machete";
        }
        if (i == 108002) {
            return "Crowbar";
        }
        if (i == 107001) {
            return "CrossBow";
        }
        if (i == 108004) {
            return "Pan";
        }
        if (i == 106006) {
            return "SawedOff";
        }
        if (i == 106003) {
            return "R1895";
        }
        if (i == 106008) {
            return "Vz61";
        }
        if (i == 106001) {
            return "P92";
        }
        if (i == 106004) {
            return "P18C";
        }
        if (i == 106005) {
            return "R45";
        }
        if (i == 106002) {
            return "P1911";
        }
        if (i == 106010) {
            return "DesertEagle";
        }
        if (i == 103011) {
            return "Mosin";
        }
        if (i == 107005) {
            return "PanzerFaust";
        }
        return null;
    }

    public static void ChangeFps(int i) {
        sleepTime = 1000 / (i + 20);
    }

    public ESPView(Context context) {
        super(context, null, 0);
        this.FPS = 60;
        this.mFPS = 0;
        this.mFPSCounter = 0;
        this.mFPSTime = 0L;
        this.OTHER = new Bitmap[4];
        InitializePaints();
        setFocusableInTouchMode(false);
        setBackgroundColor(0);
        this.time = new Date();
        this.formatter = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        sleepTime = 1000 / this.FPS;
        Thread thread = new Thread(this);
        this.mThread = thread;
        thread.start();
    }

    @Override // android.view.View
    protected void onDraw(Canvas canvas) {
        if (canvas == null || getVisibility() != 0) {
            return;
        }
        ClearCanvas(canvas);
        Overlay.DrawOn(this, canvas);
    }

    @Override // java.lang.Runnable
    public void run() {
        Process.setThreadPriority(10);
        while (this.mThread.isAlive() && !this.mThread.isInterrupted()) {
            try {
                long jCurrentTimeMillis = System.currentTimeMillis();
                postInvalidate();
                Thread.sleep(Math.max(Math.min(0L, sleepTime - (System.currentTimeMillis() - jCurrentTimeMillis)), sleepTime));
            } catch (Exception unused) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public void InitializePaints() {
        Paint paint = new Paint();
        this.mStrokePaint = paint;
        paint.setStyle(Paint.Style.STROKE);
        this.mStrokePaint.setAntiAlias(true);
        this.mStrokePaint.setColor(Color.rgb(0, 0, 0));
        Paint paint2 = new Paint();
        this.mFilledPaint = paint2;
        paint2.setStyle(Paint.Style.FILL);
        this.mFilledPaint.setAntiAlias(true);
        this.mFilledPaint.setColor(Color.rgb(0, 0, 0));
        Paint paint3 = new Paint();
        this.mStrokePaint2 = paint3;
        paint3.setStyle(Paint.Style.STROKE);
        this.mStrokePaint2.setAntiAlias(true);
        this.mStrokePaint2.setColor(Color.rgb(0, 0, 0));
        Paint paint4 = new Paint();
        this.mFilledPaint2 = paint4;
        paint4.setStyle(Paint.Style.FILL);
        this.mFilledPaint2.setAntiAlias(true);
        this.mFilledPaint2.setColor(Color.rgb(0, 0, 0));
        Paint paint5 = new Paint();
        this.mTextPaint = paint5;
        paint5.setStyle(Paint.Style.FILL_AND_STROKE);
        this.mTextPaint.setAntiAlias(true);
        this.mTextPaint.setColor(Color.rgb(0, 0, 0));
        this.mTextPaint.setTextAlign(Paint.Align.CENTER);
        this.mTextPaint.setStrokeWidth(1.1f);
        Paint paint6 = new Paint();
        this.mTextPaint2 = paint6;
        paint6.setStyle(Paint.Style.FILL_AND_STROKE);
        this.mTextPaint2.setAntiAlias(true);
        this.mTextPaint2.setColor(Color.rgb(0, 0, 0));
        this.mTextPaint2.setTextAlign(Paint.Align.CENTER);
        this.mTextPaint2.setStrokeWidth(1.1f);
        Paint paint7 = new Paint();
        this.mTextPaint3 = paint7;
        paint7.setStyle(Paint.Style.FILL_AND_STROKE);
        this.mTextPaint3.setAntiAlias(true);
        this.mTextPaint3.setColor(Color.rgb(0, 0, 0));
        this.mTextPaint3.setTextAlign(Paint.Align.CENTER);
        this.mTextPaint3.setStrokeWidth(1.1f);
        this.p = new Paint();
        int length = this.OTHER.length;
        for (int i = 0; i < length; i++) {
            this.OTHER[i] = BitmapFactory.decodeResource(getResources(), OTH_NAME[i]);
            Bitmap[] bitmapArr = this.OTHER;
            bitmapArr[i] = scale(bitmapArr[i], 80, 80);
        }
    }

    public void ClearCanvas(Canvas canvas) {
        canvas.drawColor(0, PorterDuff.Mode.CLEAR);
    }

    public void DrawLine(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4, float f5) {
        this.mStrokePaint.setColor(Color.rgb(i2, i3, i4));
        this.mStrokePaint.setAlpha(i);
        this.mStrokePaint.setStrokeWidth(f);
        canvas.drawLine(f2, f3, f4, f5, this.mStrokePaint);
    }

    public void DrawRect(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4, float f5) {
        this.mStrokePaint.setStrokeWidth(f);
        this.mStrokePaint.setColor(Color.rgb(i2, i3, i4));
        this.mStrokePaint.setAlpha(i);
        canvas.drawRect(f2, f3, f4, f5, this.mStrokePaint);
    }

    public void DrawFilledRect(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4) {
        this.mFilledPaint.setColor(Color.rgb(i2, i3, i4));
        this.mFilledPaint.setAlpha(i);
        canvas.drawRect(f, f2, f3, f4, this.mFilledPaint);
    }

    public void DrawFilledRect3(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4) {
        this.mFilledPaint2.setColor(Color.rgb(i2, i3, i4));
        this.mFilledPaint2.setAlpha(i);
        int i5 = Pos;
        canvas.drawRect(f - 65.0f, (f2 - 5.0f) - i5, f3 + 65.0f, (f4 - 3.0f) - i5, this.mFilledPaint2);
    }

    public void DrawRect2(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4, float f5) {
        this.mStrokePaint2.setStrokeWidth(f);
        this.mStrokePaint2.setColor(Color.rgb(i2, i3, i4));
        this.mStrokePaint2.setAlpha(i);
        int i5 = Pos;
        canvas.drawRect(f2 - 65.0f, (f3 - 5.0f) - i5, f4 + 65.0f, (f5 - 3.0f) - i5, this.mStrokePaint2);
    }

    public void DrawOTH(Canvas canvas, int i, float f, float f2) {
        canvas.drawBitmap(this.OTHER[i], f, f2, this.p);
    }

    public void DebugText(String str) {
        System.out.println(str);
    }

    public void DrawText(Canvas canvas, int i, int i2, int i3, int i4, String str, float f, float f2, float f3) {
        this.mTextPaint.setARGB(i, i2, i3, i4);
        this.mTextPaint.setTextSize(f3);
        canvas.drawText(str, f, f2, this.mTextPaint);
    }

    public void DrawTextDistance(Canvas canvas, int i, int i2, int i3, int i4, String str, float f, float f2, float f3) {
        this.mTextPaint.setColor(-1);
        this.mTextPaint.setTextSize(Size + 15);
        canvas.drawText(str, f - 62.0f, f2 - Pos, this.mTextPaint);
    }

    public void DrawTextAltert(Canvas canvas, int i, int i2, int i3, int i4, String str, float f, float f2, float f3) {
        this.mTextPaint.setARGB(i, i2, i3, i4);
        this.mTextPaint.setTextSize(f3);
        canvas.drawText(str, f, f2, this.mTextPaint);
    }

    public void DrawWeapon(Canvas canvas, int i, int i2, int i3, int i4, int i5, int i6, float f, float f2, float f3) {
        this.mTextPaint.setARGB(i, i2, i3, i4);
        this.mTextPaint.setTextSize(f3);
        String weapon = getWeapon(i5);
        if (weapon != null) {
            if (weapon == "Sickle" || weapon == "Machete" || weapon == "Crowbar" || weapon == "Pan") {
                canvas.drawText(weapon, f, f2, this.mTextPaint);
                return;
            }
            canvas.drawText(weapon + " > " + i6, f, (f2 + 12.0f) - Pos, this.mTextPaint);
        }
    }

    public void DrawTextName(Canvas canvas, int i, int i2, int i3, int i4, String str, float f, float f2, float f3) {
        this.mTextPaint.setARGB(i, i2, i3, i4);
        this.mTextPaint.setTextSize(f3);
        if (SystemClock.uptimeMillis() - this.mFPSTime > 1000) {
            this.mFPSTime = SystemClock.uptimeMillis();
            this.mFPS = this.mFPSCounter;
            this.mFPSCounter = 0;
        } else {
            this.mFPSCounter++;
        }
        canvas.drawText("CRYONEX FPS : " + this.mFPS, f - 885.0f, f2 + 940.0f, this.mTextPaint);
    }

    public void DrawName(Canvas canvas, int i, int i2, int i3, int i4, String str, int i5, float f, float f2, float f3) {
        String[] strArrSplit = str.split(":");
        char[] cArr = new char[strArrSplit.length];
        for (int i6 = 0; i6 < strArrSplit.length; i6++) {
            cArr[i6] = (char) Integer.parseInt(strArrSplit[i6]);
        }
        String str2 = new String(cArr);
        this.mTextPaint.setTextSize(Size + 15);
        this.mTextPaint.setColor(-1);
        canvas.drawText(str2, f, f2 - Pos, this.mTextPaint);
        canvas.drawText("" + i5, f - 84.0f, f2 - Pos, this.mTextPaint);
    }

    public void DrawFilledCircle(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3) {
        this.mFilledPaint.setColor(Color.rgb(i2, i3, i4));
        this.mFilledPaint.setAlpha(i);
        canvas.drawCircle(f, f2, f3, this.mFilledPaint);
    }

    public void DrawHead(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3) {
        this.mFilledPaint.setColor(Color.rgb(i2, i3, i4));
        this.mFilledPaint.setAlpha(i);
        this.mFilledPaint.setARGB(i, i2, i3, i4);
        canvas.drawCircle(f, f2, f3, this.mFilledPaint);
    }

    public void DrawCircle(Canvas canvas, int i, int i2, int i3, int i4, float f, float f2, float f3, float f4) {
        this.mStrokePaint.setARGB(i, i2, i3, i4);
        this.mStrokePaint.setStrokeWidth(f4);
        canvas.drawCircle(f, f2, f3, this.mStrokePaint);
    }

    /* JADX WARN: Can't fix incorrect switch cases order, some code will duplicate */
    /* JADX WARN: Code duplicated, block: B:10:0x0058  */
    /* JADX WARN: Code duplicated, block: B:347:0x0c20  */
    /* JADX WARN: Code duplicated, block: B:685:0x180c  */
    public void DrawItems(Canvas canvas, String str, float f, float f2, float f3, float f4) {
        String itemName = getItemName(str);
        this.mTextPaint.setTextSize(itemSize + 15);
        this.mTextPaint.setColor(-1);
        if (itemName == null || itemName.equals("")) {
            return;
        }
        if (Overlay.getConfig("Icon")) {
            itemName.hashCode();
            switch (itemName) {
                case "Kar98k":
                    Bitmap bitmapDecodeResource = BitmapFactory.decodeResource(getResources(), R.drawable.kar98k);
                    this.bitmap = bitmapDecodeResource;
                    Bitmap bitmapCreateScaledBitmap = Bitmap.createScaledBitmap(bitmapDecodeResource, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap;
                    canvas.drawBitmap(bitmapCreateScaledBitmap, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M16A-4":
                    Bitmap bitmapDecodeResource2 = BitmapFactory.decodeResource(getResources(), R.drawable.m16a4);
                    this.bitmap = bitmapDecodeResource2;
                    Bitmap bitmapCreateScaledBitmap2 = Bitmap.createScaledBitmap(bitmapDecodeResource2, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap2;
                    canvas.drawBitmap(bitmapCreateScaledBitmap2, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mini14":
                    Bitmap bitmapDecodeResource3 = BitmapFactory.decodeResource(getResources(), R.drawable.mini14);
                    this.bitmap = bitmapDecodeResource3;
                    Bitmap bitmapCreateScaledBitmap3 = Bitmap.createScaledBitmap(bitmapDecodeResource3, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap3;
                    canvas.drawBitmap(bitmapCreateScaledBitmap3, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SCAR-L":
                    Bitmap bitmapDecodeResource4 = BitmapFactory.decodeResource(getResources(), R.drawable.scar_l);
                    this.bitmap = bitmapDecodeResource4;
                    Bitmap bitmapCreateScaledBitmap4 = Bitmap.createScaledBitmap(bitmapDecodeResource4, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap4;
                    canvas.drawBitmap(bitmapCreateScaledBitmap4, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Painkiller":
                    Bitmap bitmapDecodeResource5 = BitmapFactory.decodeResource(getResources(), R.drawable.pain_killer);
                    this.bitmap = bitmapDecodeResource5;
                    Bitmap bitmapCreateScaledBitmap5 = Bitmap.createScaledBitmap(bitmapDecodeResource5, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap5;
                    canvas.drawBitmap(bitmapCreateScaledBitmap5, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vector":
                    Bitmap bitmapDecodeResource6 = BitmapFactory.decodeResource(getResources(), R.drawable.vector);
                    this.bitmap = bitmapDecodeResource6;
                    Bitmap bitmapCreateScaledBitmap6 = Bitmap.createScaledBitmap(bitmapDecodeResource6, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap6;
                    canvas.drawBitmap(bitmapCreateScaledBitmap6, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Red Dot":
                    Bitmap bitmapDecodeResource7 = BitmapFactory.decodeResource(getResources(), R.drawable.reddot);
                    this.bitmap = bitmapDecodeResource7;
                    Bitmap bitmapCreateScaledBitmap7 = Bitmap.createScaledBitmap(bitmapDecodeResource7, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap7;
                    canvas.drawBitmap(bitmapCreateScaledBitmap7, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Molotov":
                    Bitmap bitmapDecodeResource8 = BitmapFactory.decodeResource(getResources(), R.drawable.molotov);
                    this.bitmap = bitmapDecodeResource8;
                    Bitmap bitmapCreateScaledBitmap8 = Bitmap.createScaledBitmap(bitmapDecodeResource8, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap8;
                    canvas.drawBitmap(bitmapCreateScaledBitmap8, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "TommyGun":
                    Bitmap bitmapDecodeResource9 = BitmapFactory.decodeResource(getResources(), R.drawable.tommy);
                    this.bitmap = bitmapDecodeResource9;
                    Bitmap bitmapCreateScaledBitmap9 = Bitmap.createScaledBitmap(bitmapDecodeResource9, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap9;
                    canvas.drawBitmap(bitmapCreateScaledBitmap9, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Adrenaline":
                    Bitmap bitmapDecodeResource10 = BitmapFactory.decodeResource(getResources(), R.drawable.injection);
                    this.bitmap = bitmapDecodeResource10;
                    Bitmap bitmapCreateScaledBitmap10 = Bitmap.createScaledBitmap(bitmapDecodeResource10, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap10;
                    canvas.drawBitmap(bitmapCreateScaledBitmap10, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "3X":
                    Bitmap bitmapDecodeResource11 = BitmapFactory.decodeResource(getResources(), R.drawable.s3x);
                    this.bitmap = bitmapDecodeResource11;
                    Bitmap bitmapCreateScaledBitmap11 = Bitmap.createScaledBitmap(bitmapDecodeResource11, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap11;
                    canvas.drawBitmap(bitmapCreateScaledBitmap11, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "2x":
                    Bitmap bitmapDecodeResource12 = BitmapFactory.decodeResource(getResources(), R.drawable.s2x);
                    this.bitmap = bitmapDecodeResource12;
                    Bitmap bitmapCreateScaledBitmap12 = Bitmap.createScaledBitmap(bitmapDecodeResource12, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap12;
                    canvas.drawBitmap(bitmapCreateScaledBitmap12, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "4x":
                    Bitmap bitmapDecodeResource13 = BitmapFactory.decodeResource(getResources(), R.drawable.s4x);
                    this.bitmap = bitmapDecodeResource13;
                    Bitmap bitmapCreateScaledBitmap13 = Bitmap.createScaledBitmap(bitmapDecodeResource13, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap13;
                    canvas.drawBitmap(bitmapCreateScaledBitmap13, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "6x":
                    Bitmap bitmapDecodeResource14 = BitmapFactory.decodeResource(getResources(), R.drawable.s6x);
                    this.bitmap = bitmapDecodeResource14;
                    Bitmap bitmapCreateScaledBitmap14 = Bitmap.createScaledBitmap(bitmapDecodeResource14, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap14;
                    canvas.drawBitmap(bitmapCreateScaledBitmap14, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "8x":
                    Bitmap bitmapDecodeResource15 = BitmapFactory.decodeResource(getResources(), R.drawable.s8x);
                    this.bitmap = bitmapDecodeResource15;
                    Bitmap bitmapCreateScaledBitmap15 = Bitmap.createScaledBitmap(bitmapDecodeResource15, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap15;
                    canvas.drawBitmap(bitmapCreateScaledBitmap15, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "9mm":
                    Bitmap bitmapDecodeResource16 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo9mm);
                    this.bitmap = bitmapDecodeResource16;
                    Bitmap bitmapCreateScaledBitmap16 = Bitmap.createScaledBitmap(bitmapDecodeResource16, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap16;
                    canvas.drawBitmap(bitmapCreateScaledBitmap16, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AKM":
                    Bitmap bitmapDecodeResource17 = BitmapFactory.decodeResource(getResources(), R.drawable.akm);
                    this.bitmap = bitmapDecodeResource17;
                    Bitmap bitmapCreateScaledBitmap17 = Bitmap.createScaledBitmap(bitmapDecodeResource17, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap17;
                    canvas.drawBitmap(bitmapCreateScaledBitmap17, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AUG":
                    Bitmap bitmapDecodeResource18 = BitmapFactory.decodeResource(getResources(), R.drawable.aug);
                    this.bitmap = bitmapDecodeResource18;
                    Bitmap bitmapCreateScaledBitmap18 = Bitmap.createScaledBitmap(bitmapDecodeResource18, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap18;
                    canvas.drawBitmap(bitmapCreateScaledBitmap18, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AWM":
                    Bitmap bitmapDecodeResource19 = BitmapFactory.decodeResource(getResources(), R.drawable.awm);
                    this.bitmap = bitmapDecodeResource19;
                    Bitmap bitmapCreateScaledBitmap19 = Bitmap.createScaledBitmap(bitmapDecodeResource19, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap19;
                    canvas.drawBitmap(bitmapCreateScaledBitmap19, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "DBS":
                    Bitmap bitmapDecodeResource20 = BitmapFactory.decodeResource(getResources(), R.drawable.dbs);
                    this.bitmap = bitmapDecodeResource20;
                    Bitmap bitmapCreateScaledBitmap20 = Bitmap.createScaledBitmap(bitmapDecodeResource20, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap20;
                    canvas.drawBitmap(bitmapCreateScaledBitmap20, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M24":
                    Bitmap bitmapDecodeResource21 = BitmapFactory.decodeResource(getResources(), R.drawable.m24);
                    this.bitmap = bitmapDecodeResource21;
                    Bitmap bitmapCreateScaledBitmap21 = Bitmap.createScaledBitmap(bitmapDecodeResource21, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap21;
                    canvas.drawBitmap(bitmapCreateScaledBitmap21, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "MG3":
                    Bitmap bitmapDecodeResource22 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource22;
                    Bitmap bitmapCreateScaledBitmap22 = Bitmap.createScaledBitmap(bitmapDecodeResource22, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap22;
                    canvas.drawBitmap(bitmapCreateScaledBitmap22, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBU":
                    Bitmap bitmapDecodeResource23 = BitmapFactory.decodeResource(getResources(), R.drawable.qbu);
                    this.bitmap = bitmapDecodeResource23;
                    Bitmap bitmapCreateScaledBitmap23 = Bitmap.createScaledBitmap(bitmapDecodeResource23, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap23;
                    canvas.drawBitmap(bitmapCreateScaledBitmap23, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBZ":
                    Bitmap bitmapDecodeResource24 = BitmapFactory.decodeResource(getResources(), R.drawable.qbz);
                    this.bitmap = bitmapDecodeResource24;
                    Bitmap bitmapCreateScaledBitmap24 = Bitmap.createScaledBitmap(bitmapDecodeResource24, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap24;
                    canvas.drawBitmap(bitmapCreateScaledBitmap24, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Pan":
                    Bitmap bitmapDecodeResource25 = BitmapFactory.decodeResource(getResources(), R.drawable.pan);
                    this.bitmap = bitmapDecodeResource25;
                    Bitmap bitmapCreateScaledBitmap25 = Bitmap.createScaledBitmap(bitmapDecodeResource25, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap25;
                    canvas.drawBitmap(bitmapCreateScaledBitmap25, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SKS":
                    Bitmap bitmapDecodeResource26 = BitmapFactory.decodeResource(getResources(), R.drawable.sks);
                    this.bitmap = bitmapDecodeResource26;
                    Bitmap bitmapCreateScaledBitmap26 = Bitmap.createScaledBitmap(bitmapDecodeResource26, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap26;
                    canvas.drawBitmap(bitmapCreateScaledBitmap26, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SLR":
                    Bitmap bitmapDecodeResource27 = BitmapFactory.decodeResource(getResources(), R.drawable.slr);
                    this.bitmap = bitmapDecodeResource27;
                    Bitmap bitmapCreateScaledBitmap27 = Bitmap.createScaledBitmap(bitmapDecodeResource27, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap27;
                    canvas.drawBitmap(bitmapCreateScaledBitmap27, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "5.56":
                    Bitmap bitmapDecodeResource28 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo556);
                    this.bitmap = bitmapDecodeResource28;
                    Bitmap bitmapCreateScaledBitmap28 = Bitmap.createScaledBitmap(bitmapDecodeResource28, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap28;
                    canvas.drawBitmap(bitmapCreateScaledBitmap28, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "7.62":
                    Bitmap bitmapDecodeResource29 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo762);
                    this.bitmap = bitmapDecodeResource29;
                    Bitmap bitmapCreateScaledBitmap29 = Bitmap.createScaledBitmap(bitmapDecodeResource29, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap29;
                    canvas.drawBitmap(bitmapCreateScaledBitmap29, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DP28":
                    Bitmap bitmapDecodeResource30 = BitmapFactory.decodeResource(getResources(), R.drawable.dp);
                    this.bitmap = bitmapDecodeResource30;
                    Bitmap bitmapCreateScaledBitmap30 = Bitmap.createScaledBitmap(bitmapDecodeResource30, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap30;
                    canvas.drawBitmap(bitmapCreateScaledBitmap30, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "G36C":
                    Bitmap bitmapDecodeResource31 = BitmapFactory.decodeResource(getResources(), R.drawable.g36c);
                    this.bitmap = bitmapDecodeResource31;
                    Bitmap bitmapCreateScaledBitmap31 = Bitmap.createScaledBitmap(bitmapDecodeResource31, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap31;
                    canvas.drawBitmap(bitmapCreateScaledBitmap31, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M249":
                    Bitmap bitmapDecodeResource32 = BitmapFactory.decodeResource(getResources(), R.drawable.m249);
                    this.bitmap = bitmapDecodeResource32;
                    Bitmap bitmapCreateScaledBitmap32 = Bitmap.createScaledBitmap(bitmapDecodeResource32, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap32;
                    canvas.drawBitmap(bitmapCreateScaledBitmap32, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M416":
                    Bitmap bitmapDecodeResource33 = BitmapFactory.decodeResource(getResources(), R.drawable.m416);
                    this.bitmap = bitmapDecodeResource33;
                    Bitmap bitmapCreateScaledBitmap33 = Bitmap.createScaledBitmap(bitmapDecodeResource33, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap33;
                    canvas.drawBitmap(bitmapCreateScaledBitmap33, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M762":
                    Bitmap bitmapDecodeResource34 = BitmapFactory.decodeResource(getResources(), R.drawable.m762);
                    this.bitmap = bitmapDecodeResource34;
                    Bitmap bitmapCreateScaledBitmap34 = Bitmap.createScaledBitmap(bitmapDecodeResource34, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap34;
                    canvas.drawBitmap(bitmapCreateScaledBitmap34, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk14":
                    Bitmap bitmapDecodeResource35 = BitmapFactory.decodeResource(getResources(), R.drawable.mk14);
                    this.bitmap = bitmapDecodeResource35;
                    Bitmap bitmapCreateScaledBitmap35 = Bitmap.createScaledBitmap(bitmapDecodeResource35, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap35;
                    canvas.drawBitmap(bitmapCreateScaledBitmap35, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S12K":
                    Bitmap bitmapDecodeResource36 = BitmapFactory.decodeResource(getResources(), R.drawable.s12k);
                    this.bitmap = bitmapDecodeResource36;
                    Bitmap bitmapCreateScaledBitmap36 = Bitmap.createScaledBitmap(bitmapDecodeResource36, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap36;
                    canvas.drawBitmap(bitmapCreateScaledBitmap36, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "45ACP":
                    Bitmap bitmapDecodeResource37 = BitmapFactory.decodeResource(getResources(), R.drawable.ammocp);
                    this.bitmap = bitmapDecodeResource37;
                    Bitmap bitmapCreateScaledBitmap37 = Bitmap.createScaledBitmap(bitmapDecodeResource37, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap37;
                    canvas.drawBitmap(bitmapCreateScaledBitmap37, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Arrow":
                    Bitmap bitmapDecodeResource38 = BitmapFactory.decodeResource(getResources(), R.drawable.aarrow);
                    this.bitmap = bitmapDecodeResource38;
                    Bitmap bitmapCreateScaledBitmap38 = Bitmap.createScaledBitmap(bitmapDecodeResource38, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap38;
                    canvas.drawBitmap(bitmapCreateScaledBitmap38, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Groza":
                    Bitmap bitmapDecodeResource39 = BitmapFactory.decodeResource(getResources(), R.drawable.groza);
                    this.bitmap = bitmapDecodeResource39;
                    Bitmap bitmapCreateScaledBitmap39 = Bitmap.createScaledBitmap(bitmapDecodeResource39, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap39;
                    canvas.drawBitmap(bitmapCreateScaledBitmap39, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M1014":
                    Bitmap bitmapDecodeResource40 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource40;
                    Bitmap bitmapCreateScaledBitmap40 = Bitmap.createScaledBitmap(bitmapDecodeResource40, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap40;
                    canvas.drawBitmap(bitmapCreateScaledBitmap40, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mosin":
                    Bitmap bitmapDecodeResource41 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource41;
                    Bitmap bitmapCreateScaledBitmap41 = Bitmap.createScaledBitmap(bitmapDecodeResource41, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap41;
                    canvas.drawBitmap(bitmapCreateScaledBitmap41, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S1897":
                    Bitmap bitmapDecodeResource42 = BitmapFactory.decodeResource(getResources(), R.drawable.s1897);
                    this.bitmap = bitmapDecodeResource42;
                    Bitmap bitmapCreateScaledBitmap42 = Bitmap.createScaledBitmap(bitmapDecodeResource42, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap42;
                    canvas.drawBitmap(bitmapCreateScaledBitmap42, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Smoke":
                    Bitmap bitmapDecodeResource43 = BitmapFactory.decodeResource(getResources(), R.drawable.smoke);
                    this.bitmap = bitmapDecodeResource43;
                    Bitmap bitmapCreateScaledBitmap43 = Bitmap.createScaledBitmap(bitmapDecodeResource43, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap43;
                    canvas.drawBitmap(bitmapCreateScaledBitmap43, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Stung":
                    Bitmap bitmapDecodeResource44 = BitmapFactory.decodeResource(getResources(), R.drawable.stun);
                    this.bitmap = bitmapDecodeResource44;
                    Bitmap bitmapCreateScaledBitmap44 = Bitmap.createScaledBitmap(bitmapDecodeResource44, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap44;
                    canvas.drawBitmap(bitmapCreateScaledBitmap44, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "FirstAidKit":
                    Bitmap bitmapDecodeResource45 = BitmapFactory.decodeResource(getResources(), R.drawable.first_aid);
                    this.bitmap = bitmapDecodeResource45;
                    Bitmap bitmapCreateScaledBitmap45 = Bitmap.createScaledBitmap(bitmapDecodeResource45, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap45;
                    canvas.drawBitmap(bitmapCreateScaledBitmap45, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 1":
                    Bitmap bitmapDecodeResource46 = BitmapFactory.decodeResource(getResources(), R.drawable.bag1);
                    this.bitmap = bitmapDecodeResource46;
                    Bitmap bitmapCreateScaledBitmap46 = Bitmap.createScaledBitmap(bitmapDecodeResource46, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap46;
                    canvas.drawBitmap(bitmapCreateScaledBitmap46, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 2":
                    Bitmap bitmapDecodeResource47 = BitmapFactory.decodeResource(getResources(), R.drawable.bag2);
                    this.bitmap = bitmapDecodeResource47;
                    Bitmap bitmapCreateScaledBitmap47 = Bitmap.createScaledBitmap(bitmapDecodeResource47, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap47;
                    canvas.drawBitmap(bitmapCreateScaledBitmap47, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 3":
                    Bitmap bitmapDecodeResource48 = BitmapFactory.decodeResource(getResources(), R.drawable.bag3);
                    this.bitmap = bitmapDecodeResource48;
                    Bitmap bitmapCreateScaledBitmap48 = Bitmap.createScaledBitmap(bitmapDecodeResource48, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap48;
                    canvas.drawBitmap(bitmapCreateScaledBitmap48, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AirDrop":
                    Bitmap bitmapDecodeResource49 = BitmapFactory.decodeResource(getResources(), R.drawable.air_drop);
                    this.bitmap = bitmapDecodeResource49;
                    Bitmap bitmapCreateScaledBitmap49 = Bitmap.createScaledBitmap(bitmapDecodeResource49, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap49;
                    canvas.drawBitmap(bitmapCreateScaledBitmap49, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Flare Gun":
                    Bitmap bitmapDecodeResource50 = BitmapFactory.decodeResource(getResources(), R.drawable.flare_gun);
                    this.bitmap = bitmapDecodeResource50;
                    Bitmap bitmapCreateScaledBitmap50 = Bitmap.createScaledBitmap(bitmapDecodeResource50, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap50;
                    canvas.drawBitmap(bitmapCreateScaledBitmap50, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Hollow Sight":
                    Bitmap bitmapDecodeResource51 = BitmapFactory.decodeResource(getResources(), R.drawable.hollow);
                    this.bitmap = bitmapDecodeResource51;
                    Bitmap bitmapCreateScaledBitmap51 = Bitmap.createScaledBitmap(bitmapDecodeResource51, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap51;
                    canvas.drawBitmap(bitmapCreateScaledBitmap51, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 1":
                    Bitmap bitmapDecodeResource52 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet1);
                    this.bitmap = bitmapDecodeResource52;
                    Bitmap bitmapCreateScaledBitmap52 = Bitmap.createScaledBitmap(bitmapDecodeResource52, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap52;
                    canvas.drawBitmap(bitmapCreateScaledBitmap52, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 2":
                    Bitmap bitmapDecodeResource53 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet2);
                    this.bitmap = bitmapDecodeResource53;
                    Bitmap bitmapCreateScaledBitmap53 = Bitmap.createScaledBitmap(bitmapDecodeResource53, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap53;
                    canvas.drawBitmap(bitmapCreateScaledBitmap53, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 3":
                    Bitmap bitmapDecodeResource54 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet3);
                    this.bitmap = bitmapDecodeResource54;
                    Bitmap bitmapCreateScaledBitmap54 = Bitmap.createScaledBitmap(bitmapDecodeResource54, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap54;
                    canvas.drawBitmap(bitmapCreateScaledBitmap54, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bandage":
                    Bitmap bitmapDecodeResource55 = BitmapFactory.decodeResource(getResources(), R.drawable.bandage);
                    this.bitmap = bitmapDecodeResource55;
                    Bitmap bitmapCreateScaledBitmap55 = Bitmap.createScaledBitmap(bitmapDecodeResource55, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap55;
                    canvas.drawBitmap(bitmapCreateScaledBitmap55, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DropPlane":
                    Bitmap bitmapDecodeResource56 = BitmapFactory.decodeResource(getResources(), R.drawable.plane);
                    this.bitmap = bitmapDecodeResource56;
                    Bitmap bitmapCreateScaledBitmap56 = Bitmap.createScaledBitmap(bitmapDecodeResource56, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap56;
                    canvas.drawBitmap(bitmapCreateScaledBitmap56, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 1":
                    Bitmap bitmapDecodeResource57 = BitmapFactory.decodeResource(getResources(), R.drawable.vest1);
                    this.bitmap = bitmapDecodeResource57;
                    Bitmap bitmapCreateScaledBitmap57 = Bitmap.createScaledBitmap(bitmapDecodeResource57, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap57;
                    canvas.drawBitmap(bitmapCreateScaledBitmap57, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 2":
                    Bitmap bitmapDecodeResource58 = BitmapFactory.decodeResource(getResources(), R.drawable.vest2);
                    this.bitmap = bitmapDecodeResource58;
                    Bitmap bitmapCreateScaledBitmap58 = Bitmap.createScaledBitmap(bitmapDecodeResource58, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap58;
                    canvas.drawBitmap(bitmapCreateScaledBitmap58, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 3":
                    Bitmap bitmapDecodeResource59 = BitmapFactory.decodeResource(getResources(), R.drawable.vest3);
                    this.bitmap = bitmapDecodeResource59;
                    Bitmap bitmapCreateScaledBitmap59 = Bitmap.createScaledBitmap(bitmapDecodeResource59, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap59;
                    canvas.drawBitmap(bitmapCreateScaledBitmap59, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "12 Guage":
                    Bitmap bitmapDecodeResource60 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo12uage);
                    this.bitmap = bitmapDecodeResource60;
                    Bitmap bitmapCreateScaledBitmap60 = Bitmap.createScaledBitmap(bitmapDecodeResource60, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap60;
                    canvas.drawBitmap(bitmapCreateScaledBitmap60, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Grenade":
                    Bitmap bitmapDecodeResource61 = BitmapFactory.decodeResource(getResources(), R.drawable.frag_nad);
                    this.bitmap = bitmapDecodeResource61;
                    Bitmap bitmapCreateScaledBitmap61 = Bitmap.createScaledBitmap(bitmapDecodeResource61, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap61;
                    canvas.drawBitmap(bitmapCreateScaledBitmap61, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Canted Sight":
                    Bitmap bitmapDecodeResource62 = BitmapFactory.decodeResource(getResources(), R.drawable.canted);
                    this.bitmap = bitmapDecodeResource62;
                    Bitmap bitmapCreateScaledBitmap62 = Bitmap.createScaledBitmap(bitmapDecodeResource62, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap62;
                    canvas.drawBitmap(bitmapCreateScaledBitmap62, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "300Magnum":
                    Bitmap bitmapDecodeResource63 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo300magnum);
                    this.bitmap = bitmapDecodeResource63;
                    Bitmap bitmapCreateScaledBitmap63 = Bitmap.createScaledBitmap(bitmapDecodeResource63, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap63;
                    canvas.drawBitmap(bitmapCreateScaledBitmap63, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk47 Mutant":
                    Bitmap bitmapDecodeResource64 = BitmapFactory.decodeResource(getResources(), R.drawable.mk47);
                    this.bitmap = bitmapDecodeResource64;
                    Bitmap bitmapCreateScaledBitmap64 = Bitmap.createScaledBitmap(bitmapDecodeResource64, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap64;
                    canvas.drawBitmap(bitmapCreateScaledBitmap64, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Energy Drink":
                    Bitmap bitmapDecodeResource65 = BitmapFactory.decodeResource(getResources(), R.drawable.energy_drink);
                    this.bitmap = bitmapDecodeResource65;
                    Bitmap bitmapCreateScaledBitmap65 = Bitmap.createScaledBitmap(bitmapDecodeResource65, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap65;
                    canvas.drawBitmap(bitmapCreateScaledBitmap65, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "GasCan":
                    Bitmap bitmapDecodeResource66 = BitmapFactory.decodeResource(getResources(), R.drawable.gas_can);
                    this.bitmap = bitmapDecodeResource66;
                    Bitmap bitmapCreateScaledBitmap66 = Bitmap.createScaledBitmap(bitmapDecodeResource66, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap66;
                    canvas.drawBitmap(bitmapCreateScaledBitmap66, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
            }
        }
        if (Overlay.getConfig("Icon Distance Name")) {
            itemName.hashCode();
            switch (itemName) {
                case "Kar98k":
                    Bitmap bitmapDecodeResource67 = BitmapFactory.decodeResource(getResources(), R.drawable.kar98k);
                    this.bitmap = bitmapDecodeResource67;
                    Bitmap bitmapCreateScaledBitmap67 = Bitmap.createScaledBitmap(bitmapDecodeResource67, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap67;
                    canvas.drawBitmap(bitmapCreateScaledBitmap67, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M16A-4":
                    Bitmap bitmapDecodeResource68 = BitmapFactory.decodeResource(getResources(), R.drawable.m16a4);
                    this.bitmap = bitmapDecodeResource68;
                    Bitmap bitmapCreateScaledBitmap68 = Bitmap.createScaledBitmap(bitmapDecodeResource68, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap68;
                    canvas.drawBitmap(bitmapCreateScaledBitmap68, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mini14":
                    Bitmap bitmapDecodeResource69 = BitmapFactory.decodeResource(getResources(), R.drawable.mini14);
                    this.bitmap = bitmapDecodeResource69;
                    Bitmap bitmapCreateScaledBitmap69 = Bitmap.createScaledBitmap(bitmapDecodeResource69, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap69;
                    canvas.drawBitmap(bitmapCreateScaledBitmap69, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SCAR-L":
                    Bitmap bitmapDecodeResource70 = BitmapFactory.decodeResource(getResources(), R.drawable.scar_l);
                    this.bitmap = bitmapDecodeResource70;
                    Bitmap bitmapCreateScaledBitmap70 = Bitmap.createScaledBitmap(bitmapDecodeResource70, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap70;
                    canvas.drawBitmap(bitmapCreateScaledBitmap70, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Painkiller":
                    Bitmap bitmapDecodeResource71 = BitmapFactory.decodeResource(getResources(), R.drawable.pain_killer);
                    this.bitmap = bitmapDecodeResource71;
                    Bitmap bitmapCreateScaledBitmap71 = Bitmap.createScaledBitmap(bitmapDecodeResource71, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap71;
                    canvas.drawBitmap(bitmapCreateScaledBitmap71, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vector":
                    Bitmap bitmapDecodeResource72 = BitmapFactory.decodeResource(getResources(), R.drawable.vector);
                    this.bitmap = bitmapDecodeResource72;
                    Bitmap bitmapCreateScaledBitmap72 = Bitmap.createScaledBitmap(bitmapDecodeResource72, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap72;
                    canvas.drawBitmap(bitmapCreateScaledBitmap72, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Red Dot":
                    Bitmap bitmapDecodeResource73 = BitmapFactory.decodeResource(getResources(), R.drawable.reddot);
                    this.bitmap = bitmapDecodeResource73;
                    Bitmap bitmapCreateScaledBitmap73 = Bitmap.createScaledBitmap(bitmapDecodeResource73, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap73;
                    canvas.drawBitmap(bitmapCreateScaledBitmap73, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Molotov":
                    Bitmap bitmapDecodeResource74 = BitmapFactory.decodeResource(getResources(), R.drawable.molotov);
                    this.bitmap = bitmapDecodeResource74;
                    Bitmap bitmapCreateScaledBitmap74 = Bitmap.createScaledBitmap(bitmapDecodeResource74, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap74;
                    canvas.drawBitmap(bitmapCreateScaledBitmap74, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "TommyGun":
                    Bitmap bitmapDecodeResource75 = BitmapFactory.decodeResource(getResources(), R.drawable.tommy);
                    this.bitmap = bitmapDecodeResource75;
                    Bitmap bitmapCreateScaledBitmap75 = Bitmap.createScaledBitmap(bitmapDecodeResource75, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap75;
                    canvas.drawBitmap(bitmapCreateScaledBitmap75, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Adrenaline":
                    Bitmap bitmapDecodeResource76 = BitmapFactory.decodeResource(getResources(), R.drawable.injection);
                    this.bitmap = bitmapDecodeResource76;
                    Bitmap bitmapCreateScaledBitmap76 = Bitmap.createScaledBitmap(bitmapDecodeResource76, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap76;
                    canvas.drawBitmap(bitmapCreateScaledBitmap76, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "3X":
                    Bitmap bitmapDecodeResource77 = BitmapFactory.decodeResource(getResources(), R.drawable.s3x);
                    this.bitmap = bitmapDecodeResource77;
                    Bitmap bitmapCreateScaledBitmap77 = Bitmap.createScaledBitmap(bitmapDecodeResource77, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap77;
                    canvas.drawBitmap(bitmapCreateScaledBitmap77, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "2x":
                    Bitmap bitmapDecodeResource78 = BitmapFactory.decodeResource(getResources(), R.drawable.s2x);
                    this.bitmap = bitmapDecodeResource78;
                    Bitmap bitmapCreateScaledBitmap78 = Bitmap.createScaledBitmap(bitmapDecodeResource78, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap78;
                    canvas.drawBitmap(bitmapCreateScaledBitmap78, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "4x":
                    Bitmap bitmapDecodeResource79 = BitmapFactory.decodeResource(getResources(), R.drawable.s4x);
                    this.bitmap = bitmapDecodeResource79;
                    Bitmap bitmapCreateScaledBitmap79 = Bitmap.createScaledBitmap(bitmapDecodeResource79, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap79;
                    canvas.drawBitmap(bitmapCreateScaledBitmap79, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "6x":
                    Bitmap bitmapDecodeResource80 = BitmapFactory.decodeResource(getResources(), R.drawable.s6x);
                    this.bitmap = bitmapDecodeResource80;
                    Bitmap bitmapCreateScaledBitmap80 = Bitmap.createScaledBitmap(bitmapDecodeResource80, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap80;
                    canvas.drawBitmap(bitmapCreateScaledBitmap80, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "8x":
                    Bitmap bitmapDecodeResource81 = BitmapFactory.decodeResource(getResources(), R.drawable.s8x);
                    this.bitmap = bitmapDecodeResource81;
                    Bitmap bitmapCreateScaledBitmap81 = Bitmap.createScaledBitmap(bitmapDecodeResource81, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap81;
                    canvas.drawBitmap(bitmapCreateScaledBitmap81, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "9mm":
                    Bitmap bitmapDecodeResource82 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo9mm);
                    this.bitmap = bitmapDecodeResource82;
                    Bitmap bitmapCreateScaledBitmap82 = Bitmap.createScaledBitmap(bitmapDecodeResource82, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap82;
                    canvas.drawBitmap(bitmapCreateScaledBitmap82, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AKM":
                    Bitmap bitmapDecodeResource83 = BitmapFactory.decodeResource(getResources(), R.drawable.akm);
                    this.bitmap = bitmapDecodeResource83;
                    Bitmap bitmapCreateScaledBitmap83 = Bitmap.createScaledBitmap(bitmapDecodeResource83, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap83;
                    canvas.drawBitmap(bitmapCreateScaledBitmap83, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AUG":
                    Bitmap bitmapDecodeResource84 = BitmapFactory.decodeResource(getResources(), R.drawable.aug);
                    this.bitmap = bitmapDecodeResource84;
                    Bitmap bitmapCreateScaledBitmap84 = Bitmap.createScaledBitmap(bitmapDecodeResource84, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap84;
                    canvas.drawBitmap(bitmapCreateScaledBitmap84, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AWM":
                    Bitmap bitmapDecodeResource85 = BitmapFactory.decodeResource(getResources(), R.drawable.awm);
                    this.bitmap = bitmapDecodeResource85;
                    Bitmap bitmapCreateScaledBitmap85 = Bitmap.createScaledBitmap(bitmapDecodeResource85, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap85;
                    canvas.drawBitmap(bitmapCreateScaledBitmap85, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "DBS":
                    Bitmap bitmapDecodeResource86 = BitmapFactory.decodeResource(getResources(), R.drawable.dbs);
                    this.bitmap = bitmapDecodeResource86;
                    Bitmap bitmapCreateScaledBitmap86 = Bitmap.createScaledBitmap(bitmapDecodeResource86, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap86;
                    canvas.drawBitmap(bitmapCreateScaledBitmap86, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M24":
                    Bitmap bitmapDecodeResource87 = BitmapFactory.decodeResource(getResources(), R.drawable.m24);
                    this.bitmap = bitmapDecodeResource87;
                    Bitmap bitmapCreateScaledBitmap87 = Bitmap.createScaledBitmap(bitmapDecodeResource87, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap87;
                    canvas.drawBitmap(bitmapCreateScaledBitmap87, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "MG3":
                    Bitmap bitmapDecodeResource88 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource88;
                    Bitmap bitmapCreateScaledBitmap88 = Bitmap.createScaledBitmap(bitmapDecodeResource88, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap88;
                    canvas.drawBitmap(bitmapCreateScaledBitmap88, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBU":
                    Bitmap bitmapDecodeResource89 = BitmapFactory.decodeResource(getResources(), R.drawable.qbu);
                    this.bitmap = bitmapDecodeResource89;
                    Bitmap bitmapCreateScaledBitmap89 = Bitmap.createScaledBitmap(bitmapDecodeResource89, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap89;
                    canvas.drawBitmap(bitmapCreateScaledBitmap89, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBZ":
                    Bitmap bitmapDecodeResource90 = BitmapFactory.decodeResource(getResources(), R.drawable.qbz);
                    this.bitmap = bitmapDecodeResource90;
                    Bitmap bitmapCreateScaledBitmap90 = Bitmap.createScaledBitmap(bitmapDecodeResource90, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap90;
                    canvas.drawBitmap(bitmapCreateScaledBitmap90, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Pan":
                    Bitmap bitmapDecodeResource91 = BitmapFactory.decodeResource(getResources(), R.drawable.pan);
                    this.bitmap = bitmapDecodeResource91;
                    Bitmap bitmapCreateScaledBitmap91 = Bitmap.createScaledBitmap(bitmapDecodeResource91, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap91;
                    canvas.drawBitmap(bitmapCreateScaledBitmap91, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SKS":
                    Bitmap bitmapDecodeResource92 = BitmapFactory.decodeResource(getResources(), R.drawable.sks);
                    this.bitmap = bitmapDecodeResource92;
                    Bitmap bitmapCreateScaledBitmap92 = Bitmap.createScaledBitmap(bitmapDecodeResource92, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap92;
                    canvas.drawBitmap(bitmapCreateScaledBitmap92, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SLR":
                    Bitmap bitmapDecodeResource93 = BitmapFactory.decodeResource(getResources(), R.drawable.slr);
                    this.bitmap = bitmapDecodeResource93;
                    Bitmap bitmapCreateScaledBitmap93 = Bitmap.createScaledBitmap(bitmapDecodeResource93, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap93;
                    canvas.drawBitmap(bitmapCreateScaledBitmap93, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "5.56":
                    Bitmap bitmapDecodeResource94 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo556);
                    this.bitmap = bitmapDecodeResource94;
                    Bitmap bitmapCreateScaledBitmap94 = Bitmap.createScaledBitmap(bitmapDecodeResource94, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap94;
                    canvas.drawBitmap(bitmapCreateScaledBitmap94, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "7.62":
                    Bitmap bitmapDecodeResource95 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo762);
                    this.bitmap = bitmapDecodeResource95;
                    Bitmap bitmapCreateScaledBitmap95 = Bitmap.createScaledBitmap(bitmapDecodeResource95, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap95;
                    canvas.drawBitmap(bitmapCreateScaledBitmap95, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DP28":
                    Bitmap bitmapDecodeResource96 = BitmapFactory.decodeResource(getResources(), R.drawable.dp);
                    this.bitmap = bitmapDecodeResource96;
                    Bitmap bitmapCreateScaledBitmap96 = Bitmap.createScaledBitmap(bitmapDecodeResource96, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap96;
                    canvas.drawBitmap(bitmapCreateScaledBitmap96, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "G36C":
                    Bitmap bitmapDecodeResource97 = BitmapFactory.decodeResource(getResources(), R.drawable.g36c);
                    this.bitmap = bitmapDecodeResource97;
                    Bitmap bitmapCreateScaledBitmap97 = Bitmap.createScaledBitmap(bitmapDecodeResource97, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap97;
                    canvas.drawBitmap(bitmapCreateScaledBitmap97, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M249":
                    Bitmap bitmapDecodeResource98 = BitmapFactory.decodeResource(getResources(), R.drawable.m249);
                    this.bitmap = bitmapDecodeResource98;
                    Bitmap bitmapCreateScaledBitmap98 = Bitmap.createScaledBitmap(bitmapDecodeResource98, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap98;
                    canvas.drawBitmap(bitmapCreateScaledBitmap98, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M416":
                    Bitmap bitmapDecodeResource99 = BitmapFactory.decodeResource(getResources(), R.drawable.m416);
                    this.bitmap = bitmapDecodeResource99;
                    Bitmap bitmapCreateScaledBitmap99 = Bitmap.createScaledBitmap(bitmapDecodeResource99, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap99;
                    canvas.drawBitmap(bitmapCreateScaledBitmap99, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M762":
                    Bitmap bitmapDecodeResource100 = BitmapFactory.decodeResource(getResources(), R.drawable.m762);
                    this.bitmap = bitmapDecodeResource100;
                    Bitmap bitmapCreateScaledBitmap100 = Bitmap.createScaledBitmap(bitmapDecodeResource100, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap100;
                    canvas.drawBitmap(bitmapCreateScaledBitmap100, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk14":
                    Bitmap bitmapDecodeResource101 = BitmapFactory.decodeResource(getResources(), R.drawable.mk14);
                    this.bitmap = bitmapDecodeResource101;
                    Bitmap bitmapCreateScaledBitmap101 = Bitmap.createScaledBitmap(bitmapDecodeResource101, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap101;
                    canvas.drawBitmap(bitmapCreateScaledBitmap101, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S12K":
                    Bitmap bitmapDecodeResource102 = BitmapFactory.decodeResource(getResources(), R.drawable.s12k);
                    this.bitmap = bitmapDecodeResource102;
                    Bitmap bitmapCreateScaledBitmap102 = Bitmap.createScaledBitmap(bitmapDecodeResource102, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap102;
                    canvas.drawBitmap(bitmapCreateScaledBitmap102, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "45ACP":
                    Bitmap bitmapDecodeResource103 = BitmapFactory.decodeResource(getResources(), R.drawable.ammocp);
                    this.bitmap = bitmapDecodeResource103;
                    Bitmap bitmapCreateScaledBitmap103 = Bitmap.createScaledBitmap(bitmapDecodeResource103, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap103;
                    canvas.drawBitmap(bitmapCreateScaledBitmap103, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Arrow":
                    Bitmap bitmapDecodeResource104 = BitmapFactory.decodeResource(getResources(), R.drawable.aarrow);
                    this.bitmap = bitmapDecodeResource104;
                    Bitmap bitmapCreateScaledBitmap104 = Bitmap.createScaledBitmap(bitmapDecodeResource104, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap104;
                    canvas.drawBitmap(bitmapCreateScaledBitmap104, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Groza":
                    Bitmap bitmapDecodeResource105 = BitmapFactory.decodeResource(getResources(), R.drawable.groza);
                    this.bitmap = bitmapDecodeResource105;
                    Bitmap bitmapCreateScaledBitmap105 = Bitmap.createScaledBitmap(bitmapDecodeResource105, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap105;
                    canvas.drawBitmap(bitmapCreateScaledBitmap105, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M1014":
                    Bitmap bitmapDecodeResource106 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource106;
                    Bitmap bitmapCreateScaledBitmap106 = Bitmap.createScaledBitmap(bitmapDecodeResource106, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap106;
                    canvas.drawBitmap(bitmapCreateScaledBitmap106, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mosin":
                    Bitmap bitmapDecodeResource107 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource107;
                    Bitmap bitmapCreateScaledBitmap107 = Bitmap.createScaledBitmap(bitmapDecodeResource107, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap107;
                    canvas.drawBitmap(bitmapCreateScaledBitmap107, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S1897":
                    Bitmap bitmapDecodeResource108 = BitmapFactory.decodeResource(getResources(), R.drawable.s1897);
                    this.bitmap = bitmapDecodeResource108;
                    Bitmap bitmapCreateScaledBitmap108 = Bitmap.createScaledBitmap(bitmapDecodeResource108, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap108;
                    canvas.drawBitmap(bitmapCreateScaledBitmap108, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Smoke":
                    Bitmap bitmapDecodeResource109 = BitmapFactory.decodeResource(getResources(), R.drawable.smoke);
                    this.bitmap = bitmapDecodeResource109;
                    Bitmap bitmapCreateScaledBitmap109 = Bitmap.createScaledBitmap(bitmapDecodeResource109, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap109;
                    canvas.drawBitmap(bitmapCreateScaledBitmap109, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Stung":
                    Bitmap bitmapDecodeResource110 = BitmapFactory.decodeResource(getResources(), R.drawable.stun);
                    this.bitmap = bitmapDecodeResource110;
                    Bitmap bitmapCreateScaledBitmap110 = Bitmap.createScaledBitmap(bitmapDecodeResource110, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap110;
                    canvas.drawBitmap(bitmapCreateScaledBitmap110, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "FirstAidKit":
                    Bitmap bitmapDecodeResource111 = BitmapFactory.decodeResource(getResources(), R.drawable.first_aid);
                    this.bitmap = bitmapDecodeResource111;
                    Bitmap bitmapCreateScaledBitmap111 = Bitmap.createScaledBitmap(bitmapDecodeResource111, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap111;
                    canvas.drawBitmap(bitmapCreateScaledBitmap111, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 1":
                    Bitmap bitmapDecodeResource112 = BitmapFactory.decodeResource(getResources(), R.drawable.bag1);
                    this.bitmap = bitmapDecodeResource112;
                    Bitmap bitmapCreateScaledBitmap112 = Bitmap.createScaledBitmap(bitmapDecodeResource112, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap112;
                    canvas.drawBitmap(bitmapCreateScaledBitmap112, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 2":
                    Bitmap bitmapDecodeResource113 = BitmapFactory.decodeResource(getResources(), R.drawable.bag2);
                    this.bitmap = bitmapDecodeResource113;
                    Bitmap bitmapCreateScaledBitmap113 = Bitmap.createScaledBitmap(bitmapDecodeResource113, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap113;
                    canvas.drawBitmap(bitmapCreateScaledBitmap113, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 3":
                    Bitmap bitmapDecodeResource114 = BitmapFactory.decodeResource(getResources(), R.drawable.bag3);
                    this.bitmap = bitmapDecodeResource114;
                    Bitmap bitmapCreateScaledBitmap114 = Bitmap.createScaledBitmap(bitmapDecodeResource114, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap114;
                    canvas.drawBitmap(bitmapCreateScaledBitmap114, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AirDrop":
                    Bitmap bitmapDecodeResource115 = BitmapFactory.decodeResource(getResources(), R.drawable.air_drop);
                    this.bitmap = bitmapDecodeResource115;
                    Bitmap bitmapCreateScaledBitmap115 = Bitmap.createScaledBitmap(bitmapDecodeResource115, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap115;
                    canvas.drawBitmap(bitmapCreateScaledBitmap115, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Flare Gun":
                    Bitmap bitmapDecodeResource116 = BitmapFactory.decodeResource(getResources(), R.drawable.flare_gun);
                    this.bitmap = bitmapDecodeResource116;
                    Bitmap bitmapCreateScaledBitmap116 = Bitmap.createScaledBitmap(bitmapDecodeResource116, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap116;
                    canvas.drawBitmap(bitmapCreateScaledBitmap116, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Hollow Sight":
                    Bitmap bitmapDecodeResource117 = BitmapFactory.decodeResource(getResources(), R.drawable.hollow);
                    this.bitmap = bitmapDecodeResource117;
                    Bitmap bitmapCreateScaledBitmap117 = Bitmap.createScaledBitmap(bitmapDecodeResource117, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap117;
                    canvas.drawBitmap(bitmapCreateScaledBitmap117, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 1":
                    Bitmap bitmapDecodeResource118 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet1);
                    this.bitmap = bitmapDecodeResource118;
                    Bitmap bitmapCreateScaledBitmap118 = Bitmap.createScaledBitmap(bitmapDecodeResource118, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap118;
                    canvas.drawBitmap(bitmapCreateScaledBitmap118, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 2":
                    Bitmap bitmapDecodeResource119 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet2);
                    this.bitmap = bitmapDecodeResource119;
                    Bitmap bitmapCreateScaledBitmap119 = Bitmap.createScaledBitmap(bitmapDecodeResource119, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap119;
                    canvas.drawBitmap(bitmapCreateScaledBitmap119, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 3":
                    Bitmap bitmapDecodeResource120 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet3);
                    this.bitmap = bitmapDecodeResource120;
                    Bitmap bitmapCreateScaledBitmap120 = Bitmap.createScaledBitmap(bitmapDecodeResource120, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap120;
                    canvas.drawBitmap(bitmapCreateScaledBitmap120, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bandage":
                    Bitmap bitmapDecodeResource121 = BitmapFactory.decodeResource(getResources(), R.drawable.bandage);
                    this.bitmap = bitmapDecodeResource121;
                    Bitmap bitmapCreateScaledBitmap121 = Bitmap.createScaledBitmap(bitmapDecodeResource121, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap121;
                    canvas.drawBitmap(bitmapCreateScaledBitmap121, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DropPlane":
                    Bitmap bitmapDecodeResource122 = BitmapFactory.decodeResource(getResources(), R.drawable.plane);
                    this.bitmap = bitmapDecodeResource122;
                    Bitmap bitmapCreateScaledBitmap122 = Bitmap.createScaledBitmap(bitmapDecodeResource122, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap122;
                    canvas.drawBitmap(bitmapCreateScaledBitmap122, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 1":
                    Bitmap bitmapDecodeResource123 = BitmapFactory.decodeResource(getResources(), R.drawable.vest1);
                    this.bitmap = bitmapDecodeResource123;
                    Bitmap bitmapCreateScaledBitmap123 = Bitmap.createScaledBitmap(bitmapDecodeResource123, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap123;
                    canvas.drawBitmap(bitmapCreateScaledBitmap123, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 2":
                    Bitmap bitmapDecodeResource124 = BitmapFactory.decodeResource(getResources(), R.drawable.vest2);
                    this.bitmap = bitmapDecodeResource124;
                    Bitmap bitmapCreateScaledBitmap124 = Bitmap.createScaledBitmap(bitmapDecodeResource124, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap124;
                    canvas.drawBitmap(bitmapCreateScaledBitmap124, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 3":
                    Bitmap bitmapDecodeResource125 = BitmapFactory.decodeResource(getResources(), R.drawable.vest3);
                    this.bitmap = bitmapDecodeResource125;
                    Bitmap bitmapCreateScaledBitmap125 = Bitmap.createScaledBitmap(bitmapDecodeResource125, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap125;
                    canvas.drawBitmap(bitmapCreateScaledBitmap125, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "12 Guage":
                    Bitmap bitmapDecodeResource126 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo12uage);
                    this.bitmap = bitmapDecodeResource126;
                    Bitmap bitmapCreateScaledBitmap126 = Bitmap.createScaledBitmap(bitmapDecodeResource126, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap126;
                    canvas.drawBitmap(bitmapCreateScaledBitmap126, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Grenade":
                    Bitmap bitmapDecodeResource127 = BitmapFactory.decodeResource(getResources(), R.drawable.frag_nad);
                    this.bitmap = bitmapDecodeResource127;
                    Bitmap bitmapCreateScaledBitmap127 = Bitmap.createScaledBitmap(bitmapDecodeResource127, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap127;
                    canvas.drawBitmap(bitmapCreateScaledBitmap127, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Canted Sight":
                    Bitmap bitmapDecodeResource128 = BitmapFactory.decodeResource(getResources(), R.drawable.canted);
                    this.bitmap = bitmapDecodeResource128;
                    Bitmap bitmapCreateScaledBitmap128 = Bitmap.createScaledBitmap(bitmapDecodeResource128, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap128;
                    canvas.drawBitmap(bitmapCreateScaledBitmap128, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "300Magnum":
                    Bitmap bitmapDecodeResource129 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo300magnum);
                    this.bitmap = bitmapDecodeResource129;
                    Bitmap bitmapCreateScaledBitmap129 = Bitmap.createScaledBitmap(bitmapDecodeResource129, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap129;
                    canvas.drawBitmap(bitmapCreateScaledBitmap129, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk47 Mutant":
                    Bitmap bitmapDecodeResource130 = BitmapFactory.decodeResource(getResources(), R.drawable.mk47);
                    this.bitmap = bitmapDecodeResource130;
                    Bitmap bitmapCreateScaledBitmap130 = Bitmap.createScaledBitmap(bitmapDecodeResource130, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap130;
                    canvas.drawBitmap(bitmapCreateScaledBitmap130, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Energy Drink":
                    Bitmap bitmapDecodeResource131 = BitmapFactory.decodeResource(getResources(), R.drawable.energy_drink);
                    this.bitmap = bitmapDecodeResource131;
                    Bitmap bitmapCreateScaledBitmap131 = Bitmap.createScaledBitmap(bitmapDecodeResource131, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap131;
                    canvas.drawBitmap(bitmapCreateScaledBitmap131, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "GasCan":
                    Bitmap bitmapDecodeResource132 = BitmapFactory.decodeResource(getResources(), R.drawable.gas_can);
                    this.bitmap = bitmapDecodeResource132;
                    Bitmap bitmapCreateScaledBitmap132 = Bitmap.createScaledBitmap(bitmapDecodeResource132, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap132;
                    canvas.drawBitmap(bitmapCreateScaledBitmap132, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
            }
            canvas.drawText(itemName + " (" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
            return;
        }
        if (Overlay.getConfig("Icon Distance")) {
            itemName.hashCode();
            switch (itemName) {
                case "Kar98k":
                    Bitmap bitmapDecodeResource133 = BitmapFactory.decodeResource(getResources(), R.drawable.kar98k);
                    this.bitmap = bitmapDecodeResource133;
                    Bitmap bitmapCreateScaledBitmap133 = Bitmap.createScaledBitmap(bitmapDecodeResource133, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap133;
                    canvas.drawBitmap(bitmapCreateScaledBitmap133, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M16A-4":
                    Bitmap bitmapDecodeResource134 = BitmapFactory.decodeResource(getResources(), R.drawable.m16a4);
                    this.bitmap = bitmapDecodeResource134;
                    Bitmap bitmapCreateScaledBitmap134 = Bitmap.createScaledBitmap(bitmapDecodeResource134, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap134;
                    canvas.drawBitmap(bitmapCreateScaledBitmap134, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mini14":
                    Bitmap bitmapDecodeResource135 = BitmapFactory.decodeResource(getResources(), R.drawable.mini14);
                    this.bitmap = bitmapDecodeResource135;
                    Bitmap bitmapCreateScaledBitmap135 = Bitmap.createScaledBitmap(bitmapDecodeResource135, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap135;
                    canvas.drawBitmap(bitmapCreateScaledBitmap135, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SCAR-L":
                    Bitmap bitmapDecodeResource136 = BitmapFactory.decodeResource(getResources(), R.drawable.scar_l);
                    this.bitmap = bitmapDecodeResource136;
                    Bitmap bitmapCreateScaledBitmap136 = Bitmap.createScaledBitmap(bitmapDecodeResource136, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap136;
                    canvas.drawBitmap(bitmapCreateScaledBitmap136, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Painkiller":
                    Bitmap bitmapDecodeResource137 = BitmapFactory.decodeResource(getResources(), R.drawable.pain_killer);
                    this.bitmap = bitmapDecodeResource137;
                    Bitmap bitmapCreateScaledBitmap137 = Bitmap.createScaledBitmap(bitmapDecodeResource137, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap137;
                    canvas.drawBitmap(bitmapCreateScaledBitmap137, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vector":
                    Bitmap bitmapDecodeResource138 = BitmapFactory.decodeResource(getResources(), R.drawable.vector);
                    this.bitmap = bitmapDecodeResource138;
                    Bitmap bitmapCreateScaledBitmap138 = Bitmap.createScaledBitmap(bitmapDecodeResource138, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap138;
                    canvas.drawBitmap(bitmapCreateScaledBitmap138, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Red Dot":
                    Bitmap bitmapDecodeResource139 = BitmapFactory.decodeResource(getResources(), R.drawable.reddot);
                    this.bitmap = bitmapDecodeResource139;
                    Bitmap bitmapCreateScaledBitmap139 = Bitmap.createScaledBitmap(bitmapDecodeResource139, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap139;
                    canvas.drawBitmap(bitmapCreateScaledBitmap139, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Molotov":
                    Bitmap bitmapDecodeResource140 = BitmapFactory.decodeResource(getResources(), R.drawable.molotov);
                    this.bitmap = bitmapDecodeResource140;
                    Bitmap bitmapCreateScaledBitmap140 = Bitmap.createScaledBitmap(bitmapDecodeResource140, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap140;
                    canvas.drawBitmap(bitmapCreateScaledBitmap140, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "TommyGun":
                    Bitmap bitmapDecodeResource141 = BitmapFactory.decodeResource(getResources(), R.drawable.tommy);
                    this.bitmap = bitmapDecodeResource141;
                    Bitmap bitmapCreateScaledBitmap141 = Bitmap.createScaledBitmap(bitmapDecodeResource141, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap141;
                    canvas.drawBitmap(bitmapCreateScaledBitmap141, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Adrenaline":
                    Bitmap bitmapDecodeResource142 = BitmapFactory.decodeResource(getResources(), R.drawable.injection);
                    this.bitmap = bitmapDecodeResource142;
                    Bitmap bitmapCreateScaledBitmap142 = Bitmap.createScaledBitmap(bitmapDecodeResource142, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap142;
                    canvas.drawBitmap(bitmapCreateScaledBitmap142, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "3X":
                    Bitmap bitmapDecodeResource143 = BitmapFactory.decodeResource(getResources(), R.drawable.s3x);
                    this.bitmap = bitmapDecodeResource143;
                    Bitmap bitmapCreateScaledBitmap143 = Bitmap.createScaledBitmap(bitmapDecodeResource143, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap143;
                    canvas.drawBitmap(bitmapCreateScaledBitmap143, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "2x":
                    Bitmap bitmapDecodeResource144 = BitmapFactory.decodeResource(getResources(), R.drawable.s2x);
                    this.bitmap = bitmapDecodeResource144;
                    Bitmap bitmapCreateScaledBitmap144 = Bitmap.createScaledBitmap(bitmapDecodeResource144, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap144;
                    canvas.drawBitmap(bitmapCreateScaledBitmap144, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "4x":
                    Bitmap bitmapDecodeResource145 = BitmapFactory.decodeResource(getResources(), R.drawable.s4x);
                    this.bitmap = bitmapDecodeResource145;
                    Bitmap bitmapCreateScaledBitmap145 = Bitmap.createScaledBitmap(bitmapDecodeResource145, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap145;
                    canvas.drawBitmap(bitmapCreateScaledBitmap145, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "6x":
                    Bitmap bitmapDecodeResource146 = BitmapFactory.decodeResource(getResources(), R.drawable.s6x);
                    this.bitmap = bitmapDecodeResource146;
                    Bitmap bitmapCreateScaledBitmap146 = Bitmap.createScaledBitmap(bitmapDecodeResource146, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap146;
                    canvas.drawBitmap(bitmapCreateScaledBitmap146, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "8x":
                    Bitmap bitmapDecodeResource147 = BitmapFactory.decodeResource(getResources(), R.drawable.s8x);
                    this.bitmap = bitmapDecodeResource147;
                    Bitmap bitmapCreateScaledBitmap147 = Bitmap.createScaledBitmap(bitmapDecodeResource147, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap147;
                    canvas.drawBitmap(bitmapCreateScaledBitmap147, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "9mm":
                    Bitmap bitmapDecodeResource148 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo9mm);
                    this.bitmap = bitmapDecodeResource148;
                    Bitmap bitmapCreateScaledBitmap148 = Bitmap.createScaledBitmap(bitmapDecodeResource148, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap148;
                    canvas.drawBitmap(bitmapCreateScaledBitmap148, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AKM":
                    Bitmap bitmapDecodeResource149 = BitmapFactory.decodeResource(getResources(), R.drawable.akm);
                    this.bitmap = bitmapDecodeResource149;
                    Bitmap bitmapCreateScaledBitmap149 = Bitmap.createScaledBitmap(bitmapDecodeResource149, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap149;
                    canvas.drawBitmap(bitmapCreateScaledBitmap149, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AUG":
                    Bitmap bitmapDecodeResource150 = BitmapFactory.decodeResource(getResources(), R.drawable.aug);
                    this.bitmap = bitmapDecodeResource150;
                    Bitmap bitmapCreateScaledBitmap150 = Bitmap.createScaledBitmap(bitmapDecodeResource150, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap150;
                    canvas.drawBitmap(bitmapCreateScaledBitmap150, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "AWM":
                    Bitmap bitmapDecodeResource151 = BitmapFactory.decodeResource(getResources(), R.drawable.awm);
                    this.bitmap = bitmapDecodeResource151;
                    Bitmap bitmapCreateScaledBitmap151 = Bitmap.createScaledBitmap(bitmapDecodeResource151, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap151;
                    canvas.drawBitmap(bitmapCreateScaledBitmap151, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "DBS":
                    Bitmap bitmapDecodeResource152 = BitmapFactory.decodeResource(getResources(), R.drawable.dbs);
                    this.bitmap = bitmapDecodeResource152;
                    Bitmap bitmapCreateScaledBitmap152 = Bitmap.createScaledBitmap(bitmapDecodeResource152, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap152;
                    canvas.drawBitmap(bitmapCreateScaledBitmap152, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M24":
                    Bitmap bitmapDecodeResource153 = BitmapFactory.decodeResource(getResources(), R.drawable.m24);
                    this.bitmap = bitmapDecodeResource153;
                    Bitmap bitmapCreateScaledBitmap153 = Bitmap.createScaledBitmap(bitmapDecodeResource153, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap153;
                    canvas.drawBitmap(bitmapCreateScaledBitmap153, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "MG3":
                    Bitmap bitmapDecodeResource154 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource154;
                    Bitmap bitmapCreateScaledBitmap154 = Bitmap.createScaledBitmap(bitmapDecodeResource154, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap154;
                    canvas.drawBitmap(bitmapCreateScaledBitmap154, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBU":
                    Bitmap bitmapDecodeResource155 = BitmapFactory.decodeResource(getResources(), R.drawable.qbu);
                    this.bitmap = bitmapDecodeResource155;
                    Bitmap bitmapCreateScaledBitmap155 = Bitmap.createScaledBitmap(bitmapDecodeResource155, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap155;
                    canvas.drawBitmap(bitmapCreateScaledBitmap155, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "QBZ":
                    Bitmap bitmapDecodeResource156 = BitmapFactory.decodeResource(getResources(), R.drawable.qbz);
                    this.bitmap = bitmapDecodeResource156;
                    Bitmap bitmapCreateScaledBitmap156 = Bitmap.createScaledBitmap(bitmapDecodeResource156, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap156;
                    canvas.drawBitmap(bitmapCreateScaledBitmap156, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Pan":
                    Bitmap bitmapDecodeResource157 = BitmapFactory.decodeResource(getResources(), R.drawable.pan);
                    this.bitmap = bitmapDecodeResource157;
                    Bitmap bitmapCreateScaledBitmap157 = Bitmap.createScaledBitmap(bitmapDecodeResource157, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap157;
                    canvas.drawBitmap(bitmapCreateScaledBitmap157, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SKS":
                    Bitmap bitmapDecodeResource158 = BitmapFactory.decodeResource(getResources(), R.drawable.sks);
                    this.bitmap = bitmapDecodeResource158;
                    Bitmap bitmapCreateScaledBitmap158 = Bitmap.createScaledBitmap(bitmapDecodeResource158, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap158;
                    canvas.drawBitmap(bitmapCreateScaledBitmap158, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "SLR":
                    Bitmap bitmapDecodeResource159 = BitmapFactory.decodeResource(getResources(), R.drawable.slr);
                    this.bitmap = bitmapDecodeResource159;
                    Bitmap bitmapCreateScaledBitmap159 = Bitmap.createScaledBitmap(bitmapDecodeResource159, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap159;
                    canvas.drawBitmap(bitmapCreateScaledBitmap159, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "5.56":
                    Bitmap bitmapDecodeResource160 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo556);
                    this.bitmap = bitmapDecodeResource160;
                    Bitmap bitmapCreateScaledBitmap160 = Bitmap.createScaledBitmap(bitmapDecodeResource160, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap160;
                    canvas.drawBitmap(bitmapCreateScaledBitmap160, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "7.62":
                    Bitmap bitmapDecodeResource161 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo762);
                    this.bitmap = bitmapDecodeResource161;
                    Bitmap bitmapCreateScaledBitmap161 = Bitmap.createScaledBitmap(bitmapDecodeResource161, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap161;
                    canvas.drawBitmap(bitmapCreateScaledBitmap161, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DP28":
                    Bitmap bitmapDecodeResource162 = BitmapFactory.decodeResource(getResources(), R.drawable.dp);
                    this.bitmap = bitmapDecodeResource162;
                    Bitmap bitmapCreateScaledBitmap162 = Bitmap.createScaledBitmap(bitmapDecodeResource162, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap162;
                    canvas.drawBitmap(bitmapCreateScaledBitmap162, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "G36C":
                    Bitmap bitmapDecodeResource163 = BitmapFactory.decodeResource(getResources(), R.drawable.g36c);
                    this.bitmap = bitmapDecodeResource163;
                    Bitmap bitmapCreateScaledBitmap163 = Bitmap.createScaledBitmap(bitmapDecodeResource163, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap163;
                    canvas.drawBitmap(bitmapCreateScaledBitmap163, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M249":
                    Bitmap bitmapDecodeResource164 = BitmapFactory.decodeResource(getResources(), R.drawable.m249);
                    this.bitmap = bitmapDecodeResource164;
                    Bitmap bitmapCreateScaledBitmap164 = Bitmap.createScaledBitmap(bitmapDecodeResource164, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap164;
                    canvas.drawBitmap(bitmapCreateScaledBitmap164, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M416":
                    Bitmap bitmapDecodeResource165 = BitmapFactory.decodeResource(getResources(), R.drawable.m416);
                    this.bitmap = bitmapDecodeResource165;
                    Bitmap bitmapCreateScaledBitmap165 = Bitmap.createScaledBitmap(bitmapDecodeResource165, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap165;
                    canvas.drawBitmap(bitmapCreateScaledBitmap165, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M762":
                    Bitmap bitmapDecodeResource166 = BitmapFactory.decodeResource(getResources(), R.drawable.m762);
                    this.bitmap = bitmapDecodeResource166;
                    Bitmap bitmapCreateScaledBitmap166 = Bitmap.createScaledBitmap(bitmapDecodeResource166, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap166;
                    canvas.drawBitmap(bitmapCreateScaledBitmap166, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk14":
                    Bitmap bitmapDecodeResource167 = BitmapFactory.decodeResource(getResources(), R.drawable.mk14);
                    this.bitmap = bitmapDecodeResource167;
                    Bitmap bitmapCreateScaledBitmap167 = Bitmap.createScaledBitmap(bitmapDecodeResource167, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap167;
                    canvas.drawBitmap(bitmapCreateScaledBitmap167, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S12K":
                    Bitmap bitmapDecodeResource168 = BitmapFactory.decodeResource(getResources(), R.drawable.s12k);
                    this.bitmap = bitmapDecodeResource168;
                    Bitmap bitmapCreateScaledBitmap168 = Bitmap.createScaledBitmap(bitmapDecodeResource168, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap168;
                    canvas.drawBitmap(bitmapCreateScaledBitmap168, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "45ACP":
                    Bitmap bitmapDecodeResource169 = BitmapFactory.decodeResource(getResources(), R.drawable.ammocp);
                    this.bitmap = bitmapDecodeResource169;
                    Bitmap bitmapCreateScaledBitmap169 = Bitmap.createScaledBitmap(bitmapDecodeResource169, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap169;
                    canvas.drawBitmap(bitmapCreateScaledBitmap169, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Arrow":
                    Bitmap bitmapDecodeResource170 = BitmapFactory.decodeResource(getResources(), R.drawable.aarrow);
                    this.bitmap = bitmapDecodeResource170;
                    Bitmap bitmapCreateScaledBitmap170 = Bitmap.createScaledBitmap(bitmapDecodeResource170, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap170;
                    canvas.drawBitmap(bitmapCreateScaledBitmap170, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Groza":
                    Bitmap bitmapDecodeResource171 = BitmapFactory.decodeResource(getResources(), R.drawable.groza);
                    this.bitmap = bitmapDecodeResource171;
                    Bitmap bitmapCreateScaledBitmap171 = Bitmap.createScaledBitmap(bitmapDecodeResource171, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap171;
                    canvas.drawBitmap(bitmapCreateScaledBitmap171, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "M1014":
                    Bitmap bitmapDecodeResource172 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource172;
                    Bitmap bitmapCreateScaledBitmap172 = Bitmap.createScaledBitmap(bitmapDecodeResource172, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap172;
                    canvas.drawBitmap(bitmapCreateScaledBitmap172, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Mosin":
                    Bitmap bitmapDecodeResource173 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_weapon);
                    this.bitmap = bitmapDecodeResource173;
                    Bitmap bitmapCreateScaledBitmap173 = Bitmap.createScaledBitmap(bitmapDecodeResource173, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap173;
                    canvas.drawBitmap(bitmapCreateScaledBitmap173, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "S1897":
                    Bitmap bitmapDecodeResource174 = BitmapFactory.decodeResource(getResources(), R.drawable.s1897);
                    this.bitmap = bitmapDecodeResource174;
                    Bitmap bitmapCreateScaledBitmap174 = Bitmap.createScaledBitmap(bitmapDecodeResource174, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap174;
                    canvas.drawBitmap(bitmapCreateScaledBitmap174, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Smoke":
                    Bitmap bitmapDecodeResource175 = BitmapFactory.decodeResource(getResources(), R.drawable.smoke);
                    this.bitmap = bitmapDecodeResource175;
                    Bitmap bitmapCreateScaledBitmap175 = Bitmap.createScaledBitmap(bitmapDecodeResource175, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap175;
                    canvas.drawBitmap(bitmapCreateScaledBitmap175, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Stung":
                    Bitmap bitmapDecodeResource176 = BitmapFactory.decodeResource(getResources(), R.drawable.stun);
                    this.bitmap = bitmapDecodeResource176;
                    Bitmap bitmapCreateScaledBitmap176 = Bitmap.createScaledBitmap(bitmapDecodeResource176, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap176;
                    canvas.drawBitmap(bitmapCreateScaledBitmap176, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "FirstAidKit":
                    Bitmap bitmapDecodeResource177 = BitmapFactory.decodeResource(getResources(), R.drawable.first_aid);
                    this.bitmap = bitmapDecodeResource177;
                    Bitmap bitmapCreateScaledBitmap177 = Bitmap.createScaledBitmap(bitmapDecodeResource177, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap177;
                    canvas.drawBitmap(bitmapCreateScaledBitmap177, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 1":
                    Bitmap bitmapDecodeResource178 = BitmapFactory.decodeResource(getResources(), R.drawable.bag1);
                    this.bitmap = bitmapDecodeResource178;
                    Bitmap bitmapCreateScaledBitmap178 = Bitmap.createScaledBitmap(bitmapDecodeResource178, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap178;
                    canvas.drawBitmap(bitmapCreateScaledBitmap178, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 2":
                    Bitmap bitmapDecodeResource179 = BitmapFactory.decodeResource(getResources(), R.drawable.bag2);
                    this.bitmap = bitmapDecodeResource179;
                    Bitmap bitmapCreateScaledBitmap179 = Bitmap.createScaledBitmap(bitmapDecodeResource179, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap179;
                    canvas.drawBitmap(bitmapCreateScaledBitmap179, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bag lvl 3":
                    Bitmap bitmapDecodeResource180 = BitmapFactory.decodeResource(getResources(), R.drawable.bag3);
                    this.bitmap = bitmapDecodeResource180;
                    Bitmap bitmapCreateScaledBitmap180 = Bitmap.createScaledBitmap(bitmapDecodeResource180, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap180;
                    canvas.drawBitmap(bitmapCreateScaledBitmap180, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "AirDrop":
                    Bitmap bitmapDecodeResource181 = BitmapFactory.decodeResource(getResources(), R.drawable.air_drop);
                    this.bitmap = bitmapDecodeResource181;
                    Bitmap bitmapCreateScaledBitmap181 = Bitmap.createScaledBitmap(bitmapDecodeResource181, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap181;
                    canvas.drawBitmap(bitmapCreateScaledBitmap181, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Flare Gun":
                    Bitmap bitmapDecodeResource182 = BitmapFactory.decodeResource(getResources(), R.drawable.flare_gun);
                    this.bitmap = bitmapDecodeResource182;
                    Bitmap bitmapCreateScaledBitmap182 = Bitmap.createScaledBitmap(bitmapDecodeResource182, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap182;
                    canvas.drawBitmap(bitmapCreateScaledBitmap182, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Hollow Sight":
                    Bitmap bitmapDecodeResource183 = BitmapFactory.decodeResource(getResources(), R.drawable.hollow);
                    this.bitmap = bitmapDecodeResource183;
                    Bitmap bitmapCreateScaledBitmap183 = Bitmap.createScaledBitmap(bitmapDecodeResource183, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap183;
                    canvas.drawBitmap(bitmapCreateScaledBitmap183, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 1":
                    Bitmap bitmapDecodeResource184 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet1);
                    this.bitmap = bitmapDecodeResource184;
                    Bitmap bitmapCreateScaledBitmap184 = Bitmap.createScaledBitmap(bitmapDecodeResource184, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap184;
                    canvas.drawBitmap(bitmapCreateScaledBitmap184, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 2":
                    Bitmap bitmapDecodeResource185 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet2);
                    this.bitmap = bitmapDecodeResource185;
                    Bitmap bitmapCreateScaledBitmap185 = Bitmap.createScaledBitmap(bitmapDecodeResource185, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap185;
                    canvas.drawBitmap(bitmapCreateScaledBitmap185, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Helmet lvl 3":
                    Bitmap bitmapDecodeResource186 = BitmapFactory.decodeResource(getResources(), R.drawable.helmet3);
                    this.bitmap = bitmapDecodeResource186;
                    Bitmap bitmapCreateScaledBitmap186 = Bitmap.createScaledBitmap(bitmapDecodeResource186, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap186;
                    canvas.drawBitmap(bitmapCreateScaledBitmap186, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Bandage":
                    Bitmap bitmapDecodeResource187 = BitmapFactory.decodeResource(getResources(), R.drawable.bandage);
                    this.bitmap = bitmapDecodeResource187;
                    Bitmap bitmapCreateScaledBitmap187 = Bitmap.createScaledBitmap(bitmapDecodeResource187, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap187;
                    canvas.drawBitmap(bitmapCreateScaledBitmap187, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "DropPlane":
                    Bitmap bitmapDecodeResource188 = BitmapFactory.decodeResource(getResources(), R.drawable.plane);
                    this.bitmap = bitmapDecodeResource188;
                    Bitmap bitmapCreateScaledBitmap188 = Bitmap.createScaledBitmap(bitmapDecodeResource188, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap188;
                    canvas.drawBitmap(bitmapCreateScaledBitmap188, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 1":
                    Bitmap bitmapDecodeResource189 = BitmapFactory.decodeResource(getResources(), R.drawable.vest1);
                    this.bitmap = bitmapDecodeResource189;
                    Bitmap bitmapCreateScaledBitmap189 = Bitmap.createScaledBitmap(bitmapDecodeResource189, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap189;
                    canvas.drawBitmap(bitmapCreateScaledBitmap189, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 2":
                    Bitmap bitmapDecodeResource190 = BitmapFactory.decodeResource(getResources(), R.drawable.vest2);
                    this.bitmap = bitmapDecodeResource190;
                    Bitmap bitmapCreateScaledBitmap190 = Bitmap.createScaledBitmap(bitmapDecodeResource190, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap190;
                    canvas.drawBitmap(bitmapCreateScaledBitmap190, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Vest lvl 3":
                    Bitmap bitmapDecodeResource191 = BitmapFactory.decodeResource(getResources(), R.drawable.vest3);
                    this.bitmap = bitmapDecodeResource191;
                    Bitmap bitmapCreateScaledBitmap191 = Bitmap.createScaledBitmap(bitmapDecodeResource191, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap191;
                    canvas.drawBitmap(bitmapCreateScaledBitmap191, f2 - 40.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "12 Guage":
                    Bitmap bitmapDecodeResource192 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo12uage);
                    this.bitmap = bitmapDecodeResource192;
                    Bitmap bitmapCreateScaledBitmap192 = Bitmap.createScaledBitmap(bitmapDecodeResource192, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap192;
                    canvas.drawBitmap(bitmapCreateScaledBitmap192, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Grenade":
                    Bitmap bitmapDecodeResource193 = BitmapFactory.decodeResource(getResources(), R.drawable.frag_nad);
                    this.bitmap = bitmapDecodeResource193;
                    Bitmap bitmapCreateScaledBitmap193 = Bitmap.createScaledBitmap(bitmapDecodeResource193, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap193;
                    canvas.drawBitmap(bitmapCreateScaledBitmap193, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Canted Sight":
                    Bitmap bitmapDecodeResource194 = BitmapFactory.decodeResource(getResources(), R.drawable.canted);
                    this.bitmap = bitmapDecodeResource194;
                    Bitmap bitmapCreateScaledBitmap194 = Bitmap.createScaledBitmap(bitmapDecodeResource194, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap194;
                    canvas.drawBitmap(bitmapCreateScaledBitmap194, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "300Magnum":
                    Bitmap bitmapDecodeResource195 = BitmapFactory.decodeResource(getResources(), R.drawable.ammo300magnum);
                    this.bitmap = bitmapDecodeResource195;
                    Bitmap bitmapCreateScaledBitmap195 = Bitmap.createScaledBitmap(bitmapDecodeResource195, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap195;
                    canvas.drawBitmap(bitmapCreateScaledBitmap195, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "Mk47 Mutant":
                    Bitmap bitmapDecodeResource196 = BitmapFactory.decodeResource(getResources(), R.drawable.mk47);
                    this.bitmap = bitmapDecodeResource196;
                    Bitmap bitmapCreateScaledBitmap196 = Bitmap.createScaledBitmap(bitmapDecodeResource196, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap196;
                    canvas.drawBitmap(bitmapCreateScaledBitmap196, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
                case "Energy Drink":
                    Bitmap bitmapDecodeResource197 = BitmapFactory.decodeResource(getResources(), R.drawable.energy_drink);
                    this.bitmap = bitmapDecodeResource197;
                    Bitmap bitmapCreateScaledBitmap197 = Bitmap.createScaledBitmap(bitmapDecodeResource197, 60, 60, false);
                    this.out = bitmapCreateScaledBitmap197;
                    canvas.drawBitmap(bitmapCreateScaledBitmap197, f2 - 30.0f, (f3 - 85.0f) - itemPosition, (Paint) null);
                    break;
                case "GasCan":
                    Bitmap bitmapDecodeResource198 = BitmapFactory.decodeResource(getResources(), R.drawable.gas_can);
                    this.bitmap = bitmapDecodeResource198;
                    Bitmap bitmapCreateScaledBitmap198 = Bitmap.createScaledBitmap(bitmapDecodeResource198, 100, 50, false);
                    this.out = bitmapCreateScaledBitmap198;
                    canvas.drawBitmap(bitmapCreateScaledBitmap198, f2 - 50.0f, (f3 - 70.0f) - itemPosition, (Paint) null);
                    break;
            }
            canvas.drawText("(" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
            return;
        }
        canvas.drawText(itemName + " (" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
    }

    /* JADX WARN: Can't fix incorrect switch cases order, some code will duplicate */
    /* JADX WARN: Code duplicated, block: B:115:0x03e7  */
    /* JADX WARN: Code duplicated, block: B:223:0x079d  */
    /* JADX WARN: Code duplicated, block: B:8:0x0055  */
    public void DrawVehicles(Canvas canvas, String str, float f, float f2, float f3, float f4) {
        String vehicleName = getVehicleName(str);
        this.mTextPaint.setTextSize(itemSize + 15);
        this.mTextPaint.setColor(-1);
        if (vehicleName.equals("")) {
            return;
        }
        if (Overlay.getConfig("Icon")) {
            vehicleName.hashCode();
            switch (vehicleName) {
                case "Mirado":
                    Bitmap bitmapDecodeResource = BitmapFactory.decodeResource(getResources(), R.drawable.mirado);
                    this.bitmap = bitmapDecodeResource;
                    Bitmap bitmapCreateScaledBitmap = Bitmap.createScaledBitmap(bitmapDecodeResource, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap;
                    canvas.drawBitmap(bitmapCreateScaledBitmap, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Pickup":
                    Bitmap bitmapDecodeResource2 = BitmapFactory.decodeResource(getResources(), R.drawable.pickup);
                    this.bitmap = bitmapDecodeResource2;
                    Bitmap bitmapCreateScaledBitmap2 = Bitmap.createScaledBitmap(bitmapDecodeResource2, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap2;
                    canvas.drawBitmap(bitmapCreateScaledBitmap2, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "LadaNiva":
                    Bitmap bitmapDecodeResource3 = BitmapFactory.decodeResource(getResources(), R.drawable.lada_niva);
                    this.bitmap = bitmapDecodeResource3;
                    Bitmap bitmapCreateScaledBitmap3 = Bitmap.createScaledBitmap(bitmapDecodeResource3, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap3;
                    canvas.drawBitmap(bitmapCreateScaledBitmap3, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "CoupeRB":
                    Bitmap bitmapDecodeResource4 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource4;
                    Bitmap bitmapCreateScaledBitmap4 = Bitmap.createScaledBitmap(bitmapDecodeResource4, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap4;
                    canvas.drawBitmap(bitmapCreateScaledBitmap4, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Scooter":
                    Bitmap bitmapDecodeResource5 = BitmapFactory.decodeResource(getResources(), R.drawable.scooter);
                    this.bitmap = bitmapDecodeResource5;
                    Bitmap bitmapCreateScaledBitmap5 = Bitmap.createScaledBitmap(bitmapDecodeResource5, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap5;
                    canvas.drawBitmap(bitmapCreateScaledBitmap5, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bus":
                    Bitmap bitmapDecodeResource6 = BitmapFactory.decodeResource(getResources(), R.drawable.mini_bus);
                    this.bitmap = bitmapDecodeResource6;
                    Bitmap bitmapCreateScaledBitmap6 = Bitmap.createScaledBitmap(bitmapDecodeResource6, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap6;
                    canvas.drawBitmap(bitmapCreateScaledBitmap6, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Jet":
                    Bitmap bitmapDecodeResource7 = BitmapFactory.decodeResource(getResources(), R.drawable.aquarail);
                    this.bitmap = bitmapDecodeResource7;
                    Bitmap bitmapCreateScaledBitmap7 = Bitmap.createScaledBitmap(bitmapDecodeResource7, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap7;
                    canvas.drawBitmap(bitmapCreateScaledBitmap7, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "UAZ":
                    Bitmap bitmapDecodeResource8 = BitmapFactory.decodeResource(getResources(), R.drawable.uaz);
                    this.bitmap = bitmapDecodeResource8;
                    Bitmap bitmapCreateScaledBitmap8 = Bitmap.createScaledBitmap(bitmapDecodeResource8, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap8;
                    canvas.drawBitmap(bitmapCreateScaledBitmap8, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "UTV":
                    Bitmap bitmapDecodeResource9 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource9;
                    Bitmap bitmapCreateScaledBitmap9 = Bitmap.createScaledBitmap(bitmapDecodeResource9, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap9;
                    canvas.drawBitmap(bitmapCreateScaledBitmap9, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "BRDM":
                    Bitmap bitmapDecodeResource10 = BitmapFactory.decodeResource(getResources(), R.drawable.brdm);
                    this.bitmap = bitmapDecodeResource10;
                    Bitmap bitmapCreateScaledBitmap10 = Bitmap.createScaledBitmap(bitmapDecodeResource10, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap10;
                    canvas.drawBitmap(bitmapCreateScaledBitmap10, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bike":
                    Bitmap bitmapDecodeResource11 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle);
                    this.bitmap = bitmapDecodeResource11;
                    Bitmap bitmapCreateScaledBitmap11 = Bitmap.createScaledBitmap(bitmapDecodeResource11, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap11;
                    canvas.drawBitmap(bitmapCreateScaledBitmap11, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Boat":
                    Bitmap bitmapDecodeResource12 = BitmapFactory.decodeResource(getResources(), R.drawable.big_boat);
                    this.bitmap = bitmapDecodeResource12;
                    Bitmap bitmapCreateScaledBitmap12 = Bitmap.createScaledBitmap(bitmapDecodeResource12, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap12;
                    canvas.drawBitmap(bitmapCreateScaledBitmap12, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Rony":
                    Bitmap bitmapDecodeResource13 = BitmapFactory.decodeResource(getResources(), R.drawable.rony);
                    this.bitmap = bitmapDecodeResource13;
                    Bitmap bitmapCreateScaledBitmap13 = Bitmap.createScaledBitmap(bitmapDecodeResource13, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap13;
                    canvas.drawBitmap(bitmapCreateScaledBitmap13, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Buggy":
                    Bitmap bitmapDecodeResource14 = BitmapFactory.decodeResource(getResources(), R.drawable.buggy);
                    this.bitmap = bitmapDecodeResource14;
                    Bitmap bitmapCreateScaledBitmap14 = Bitmap.createScaledBitmap(bitmapDecodeResource14, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap14;
                    canvas.drawBitmap(bitmapCreateScaledBitmap14, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Dacia":
                    Bitmap bitmapDecodeResource15 = BitmapFactory.decodeResource(getResources(), R.drawable.dacia);
                    this.bitmap = bitmapDecodeResource15;
                    Bitmap bitmapCreateScaledBitmap15 = Bitmap.createScaledBitmap(bitmapDecodeResource15, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap15;
                    canvas.drawBitmap(bitmapCreateScaledBitmap15, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Tempo":
                    Bitmap bitmapDecodeResource16 = BitmapFactory.decodeResource(getResources(), R.drawable.tuktuk);
                    this.bitmap = bitmapDecodeResource16;
                    Bitmap bitmapCreateScaledBitmap16 = Bitmap.createScaledBitmap(bitmapDecodeResource16, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap16;
                    canvas.drawBitmap(bitmapCreateScaledBitmap16, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Trike":
                    Bitmap bitmapDecodeResource17 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle_cart);
                    this.bitmap = bitmapDecodeResource17;
                    Bitmap bitmapCreateScaledBitmap17 = Bitmap.createScaledBitmap(bitmapDecodeResource17, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap17;
                    canvas.drawBitmap(bitmapCreateScaledBitmap17, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowbike":
                    Bitmap bitmapDecodeResource18 = BitmapFactory.decodeResource(getResources(), R.drawable.snowbike);
                    this.bitmap = bitmapDecodeResource18;
                    Bitmap bitmapCreateScaledBitmap18 = Bitmap.createScaledBitmap(bitmapDecodeResource18, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap18;
                    canvas.drawBitmap(bitmapCreateScaledBitmap18, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowmobile":
                    Bitmap bitmapDecodeResource19 = BitmapFactory.decodeResource(getResources(), R.drawable.snow_mobile);
                    this.bitmap = bitmapDecodeResource19;
                    Bitmap bitmapCreateScaledBitmap19 = Bitmap.createScaledBitmap(bitmapDecodeResource19, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap19;
                    canvas.drawBitmap(bitmapCreateScaledBitmap19, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bigfoot":
                    Bitmap bitmapDecodeResource20 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource20;
                    Bitmap bitmapCreateScaledBitmap20 = Bitmap.createScaledBitmap(bitmapDecodeResource20, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap20;
                    canvas.drawBitmap(bitmapCreateScaledBitmap20, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
            }
        }
        if (Overlay.getConfig("Icon Distance Name")) {
            vehicleName.hashCode();
            switch (vehicleName) {
                case "Mirado":
                    Bitmap bitmapDecodeResource21 = BitmapFactory.decodeResource(getResources(), R.drawable.mirado);
                    this.bitmap = bitmapDecodeResource21;
                    Bitmap bitmapCreateScaledBitmap21 = Bitmap.createScaledBitmap(bitmapDecodeResource21, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap21;
                    canvas.drawBitmap(bitmapCreateScaledBitmap21, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Pickup":
                    Bitmap bitmapDecodeResource22 = BitmapFactory.decodeResource(getResources(), R.drawable.pickup);
                    this.bitmap = bitmapDecodeResource22;
                    Bitmap bitmapCreateScaledBitmap22 = Bitmap.createScaledBitmap(bitmapDecodeResource22, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap22;
                    canvas.drawBitmap(bitmapCreateScaledBitmap22, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "LadaNiva":
                    Bitmap bitmapDecodeResource23 = BitmapFactory.decodeResource(getResources(), R.drawable.lada_niva);
                    this.bitmap = bitmapDecodeResource23;
                    Bitmap bitmapCreateScaledBitmap23 = Bitmap.createScaledBitmap(bitmapDecodeResource23, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap23;
                    canvas.drawBitmap(bitmapCreateScaledBitmap23, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "CoupeRB":
                    Bitmap bitmapDecodeResource24 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource24;
                    Bitmap bitmapCreateScaledBitmap24 = Bitmap.createScaledBitmap(bitmapDecodeResource24, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap24;
                    canvas.drawBitmap(bitmapCreateScaledBitmap24, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Scooter":
                    Bitmap bitmapDecodeResource25 = BitmapFactory.decodeResource(getResources(), R.drawable.scooter);
                    this.bitmap = bitmapDecodeResource25;
                    Bitmap bitmapCreateScaledBitmap25 = Bitmap.createScaledBitmap(bitmapDecodeResource25, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap25;
                    canvas.drawBitmap(bitmapCreateScaledBitmap25, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bus":
                    Bitmap bitmapDecodeResource26 = BitmapFactory.decodeResource(getResources(), R.drawable.mini_bus);
                    this.bitmap = bitmapDecodeResource26;
                    Bitmap bitmapCreateScaledBitmap26 = Bitmap.createScaledBitmap(bitmapDecodeResource26, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap26;
                    canvas.drawBitmap(bitmapCreateScaledBitmap26, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Jet":
                    Bitmap bitmapDecodeResource27 = BitmapFactory.decodeResource(getResources(), R.drawable.aquarail);
                    this.bitmap = bitmapDecodeResource27;
                    Bitmap bitmapCreateScaledBitmap27 = Bitmap.createScaledBitmap(bitmapDecodeResource27, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap27;
                    canvas.drawBitmap(bitmapCreateScaledBitmap27, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "UAZ":
                    Bitmap bitmapDecodeResource28 = BitmapFactory.decodeResource(getResources(), R.drawable.uaz);
                    this.bitmap = bitmapDecodeResource28;
                    Bitmap bitmapCreateScaledBitmap28 = Bitmap.createScaledBitmap(bitmapDecodeResource28, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap28;
                    canvas.drawBitmap(bitmapCreateScaledBitmap28, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "UTV":
                    Bitmap bitmapDecodeResource29 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource29;
                    Bitmap bitmapCreateScaledBitmap29 = Bitmap.createScaledBitmap(bitmapDecodeResource29, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap29;
                    canvas.drawBitmap(bitmapCreateScaledBitmap29, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "BRDM":
                    Bitmap bitmapDecodeResource30 = BitmapFactory.decodeResource(getResources(), R.drawable.brdm);
                    this.bitmap = bitmapDecodeResource30;
                    Bitmap bitmapCreateScaledBitmap30 = Bitmap.createScaledBitmap(bitmapDecodeResource30, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap30;
                    canvas.drawBitmap(bitmapCreateScaledBitmap30, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bike":
                    Bitmap bitmapDecodeResource31 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle);
                    this.bitmap = bitmapDecodeResource31;
                    Bitmap bitmapCreateScaledBitmap31 = Bitmap.createScaledBitmap(bitmapDecodeResource31, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap31;
                    canvas.drawBitmap(bitmapCreateScaledBitmap31, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Boat":
                    Bitmap bitmapDecodeResource32 = BitmapFactory.decodeResource(getResources(), R.drawable.big_boat);
                    this.bitmap = bitmapDecodeResource32;
                    Bitmap bitmapCreateScaledBitmap32 = Bitmap.createScaledBitmap(bitmapDecodeResource32, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap32;
                    canvas.drawBitmap(bitmapCreateScaledBitmap32, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Rony":
                    Bitmap bitmapDecodeResource33 = BitmapFactory.decodeResource(getResources(), R.drawable.rony);
                    this.bitmap = bitmapDecodeResource33;
                    Bitmap bitmapCreateScaledBitmap33 = Bitmap.createScaledBitmap(bitmapDecodeResource33, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap33;
                    canvas.drawBitmap(bitmapCreateScaledBitmap33, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Buggy":
                    Bitmap bitmapDecodeResource34 = BitmapFactory.decodeResource(getResources(), R.drawable.buggy);
                    this.bitmap = bitmapDecodeResource34;
                    Bitmap bitmapCreateScaledBitmap34 = Bitmap.createScaledBitmap(bitmapDecodeResource34, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap34;
                    canvas.drawBitmap(bitmapCreateScaledBitmap34, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Dacia":
                    Bitmap bitmapDecodeResource35 = BitmapFactory.decodeResource(getResources(), R.drawable.dacia);
                    this.bitmap = bitmapDecodeResource35;
                    Bitmap bitmapCreateScaledBitmap35 = Bitmap.createScaledBitmap(bitmapDecodeResource35, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap35;
                    canvas.drawBitmap(bitmapCreateScaledBitmap35, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Tempo":
                    Bitmap bitmapDecodeResource36 = BitmapFactory.decodeResource(getResources(), R.drawable.tuktuk);
                    this.bitmap = bitmapDecodeResource36;
                    Bitmap bitmapCreateScaledBitmap36 = Bitmap.createScaledBitmap(bitmapDecodeResource36, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap36;
                    canvas.drawBitmap(bitmapCreateScaledBitmap36, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Trike":
                    Bitmap bitmapDecodeResource37 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle_cart);
                    this.bitmap = bitmapDecodeResource37;
                    Bitmap bitmapCreateScaledBitmap37 = Bitmap.createScaledBitmap(bitmapDecodeResource37, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap37;
                    canvas.drawBitmap(bitmapCreateScaledBitmap37, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowbike":
                    Bitmap bitmapDecodeResource38 = BitmapFactory.decodeResource(getResources(), R.drawable.snowbike);
                    this.bitmap = bitmapDecodeResource38;
                    Bitmap bitmapCreateScaledBitmap38 = Bitmap.createScaledBitmap(bitmapDecodeResource38, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap38;
                    canvas.drawBitmap(bitmapCreateScaledBitmap38, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowmobile":
                    Bitmap bitmapDecodeResource39 = BitmapFactory.decodeResource(getResources(), R.drawable.snow_mobile);
                    this.bitmap = bitmapDecodeResource39;
                    Bitmap bitmapCreateScaledBitmap39 = Bitmap.createScaledBitmap(bitmapDecodeResource39, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap39;
                    canvas.drawBitmap(bitmapCreateScaledBitmap39, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bigfoot":
                    Bitmap bitmapDecodeResource40 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource40;
                    Bitmap bitmapCreateScaledBitmap40 = Bitmap.createScaledBitmap(bitmapDecodeResource40, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap40;
                    canvas.drawBitmap(bitmapCreateScaledBitmap40, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
            }
            canvas.drawText(vehicleName + " (" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
            return;
        }
        if (Overlay.getConfig("Icon Distance")) {
            vehicleName.hashCode();
            switch (vehicleName) {
                case "Mirado":
                    Bitmap bitmapDecodeResource41 = BitmapFactory.decodeResource(getResources(), R.drawable.mirado);
                    this.bitmap = bitmapDecodeResource41;
                    Bitmap bitmapCreateScaledBitmap41 = Bitmap.createScaledBitmap(bitmapDecodeResource41, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap41;
                    canvas.drawBitmap(bitmapCreateScaledBitmap41, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Pickup":
                    Bitmap bitmapDecodeResource42 = BitmapFactory.decodeResource(getResources(), R.drawable.pickup);
                    this.bitmap = bitmapDecodeResource42;
                    Bitmap bitmapCreateScaledBitmap42 = Bitmap.createScaledBitmap(bitmapDecodeResource42, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap42;
                    canvas.drawBitmap(bitmapCreateScaledBitmap42, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "LadaNiva":
                    Bitmap bitmapDecodeResource43 = BitmapFactory.decodeResource(getResources(), R.drawable.lada_niva);
                    this.bitmap = bitmapDecodeResource43;
                    Bitmap bitmapCreateScaledBitmap43 = Bitmap.createScaledBitmap(bitmapDecodeResource43, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap43;
                    canvas.drawBitmap(bitmapCreateScaledBitmap43, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "CoupeRB":
                case "UTV":
                case "Bigfoot":
                    Bitmap bitmapDecodeResource44 = BitmapFactory.decodeResource(getResources(), R.drawable.ic_vehicle);
                    this.bitmap = bitmapDecodeResource44;
                    Bitmap bitmapCreateScaledBitmap44 = Bitmap.createScaledBitmap(bitmapDecodeResource44, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap44;
                    canvas.drawBitmap(bitmapCreateScaledBitmap44, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Scooter":
                    Bitmap bitmapDecodeResource45 = BitmapFactory.decodeResource(getResources(), R.drawable.scooter);
                    this.bitmap = bitmapDecodeResource45;
                    Bitmap bitmapCreateScaledBitmap45 = Bitmap.createScaledBitmap(bitmapDecodeResource45, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap45;
                    canvas.drawBitmap(bitmapCreateScaledBitmap45, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bus":
                    Bitmap bitmapDecodeResource46 = BitmapFactory.decodeResource(getResources(), R.drawable.mini_bus);
                    this.bitmap = bitmapDecodeResource46;
                    Bitmap bitmapCreateScaledBitmap46 = Bitmap.createScaledBitmap(bitmapDecodeResource46, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap46;
                    canvas.drawBitmap(bitmapCreateScaledBitmap46, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Jet":
                    Bitmap bitmapDecodeResource47 = BitmapFactory.decodeResource(getResources(), R.drawable.aquarail);
                    this.bitmap = bitmapDecodeResource47;
                    Bitmap bitmapCreateScaledBitmap47 = Bitmap.createScaledBitmap(bitmapDecodeResource47, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap47;
                    canvas.drawBitmap(bitmapCreateScaledBitmap47, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "UAZ":
                    Bitmap bitmapDecodeResource48 = BitmapFactory.decodeResource(getResources(), R.drawable.uaz);
                    this.bitmap = bitmapDecodeResource48;
                    Bitmap bitmapCreateScaledBitmap48 = Bitmap.createScaledBitmap(bitmapDecodeResource48, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap48;
                    canvas.drawBitmap(bitmapCreateScaledBitmap48, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "BRDM":
                    Bitmap bitmapDecodeResource49 = BitmapFactory.decodeResource(getResources(), R.drawable.brdm);
                    this.bitmap = bitmapDecodeResource49;
                    Bitmap bitmapCreateScaledBitmap49 = Bitmap.createScaledBitmap(bitmapDecodeResource49, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap49;
                    canvas.drawBitmap(bitmapCreateScaledBitmap49, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Bike":
                    Bitmap bitmapDecodeResource50 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle);
                    this.bitmap = bitmapDecodeResource50;
                    Bitmap bitmapCreateScaledBitmap50 = Bitmap.createScaledBitmap(bitmapDecodeResource50, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap50;
                    canvas.drawBitmap(bitmapCreateScaledBitmap50, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Boat":
                    Bitmap bitmapDecodeResource51 = BitmapFactory.decodeResource(getResources(), R.drawable.big_boat);
                    this.bitmap = bitmapDecodeResource51;
                    Bitmap bitmapCreateScaledBitmap51 = Bitmap.createScaledBitmap(bitmapDecodeResource51, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap51;
                    canvas.drawBitmap(bitmapCreateScaledBitmap51, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Rony":
                    Bitmap bitmapDecodeResource52 = BitmapFactory.decodeResource(getResources(), R.drawable.rony);
                    this.bitmap = bitmapDecodeResource52;
                    Bitmap bitmapCreateScaledBitmap52 = Bitmap.createScaledBitmap(bitmapDecodeResource52, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap52;
                    canvas.drawBitmap(bitmapCreateScaledBitmap52, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Buggy":
                    Bitmap bitmapDecodeResource53 = BitmapFactory.decodeResource(getResources(), R.drawable.buggy);
                    this.bitmap = bitmapDecodeResource53;
                    Bitmap bitmapCreateScaledBitmap53 = Bitmap.createScaledBitmap(bitmapDecodeResource53, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap53;
                    canvas.drawBitmap(bitmapCreateScaledBitmap53, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Dacia":
                    Bitmap bitmapDecodeResource54 = BitmapFactory.decodeResource(getResources(), R.drawable.dacia);
                    this.bitmap = bitmapDecodeResource54;
                    Bitmap bitmapCreateScaledBitmap54 = Bitmap.createScaledBitmap(bitmapDecodeResource54, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap54;
                    canvas.drawBitmap(bitmapCreateScaledBitmap54, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Tempo":
                    Bitmap bitmapDecodeResource55 = BitmapFactory.decodeResource(getResources(), R.drawable.tuktuk);
                    this.bitmap = bitmapDecodeResource55;
                    Bitmap bitmapCreateScaledBitmap55 = Bitmap.createScaledBitmap(bitmapDecodeResource55, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap55;
                    canvas.drawBitmap(bitmapCreateScaledBitmap55, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Trike":
                    Bitmap bitmapDecodeResource56 = BitmapFactory.decodeResource(getResources(), R.drawable.motocycle_cart);
                    this.bitmap = bitmapDecodeResource56;
                    Bitmap bitmapCreateScaledBitmap56 = Bitmap.createScaledBitmap(bitmapDecodeResource56, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap56;
                    canvas.drawBitmap(bitmapCreateScaledBitmap56, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowbike":
                    Bitmap bitmapDecodeResource57 = BitmapFactory.decodeResource(getResources(), R.drawable.snowbike);
                    this.bitmap = bitmapDecodeResource57;
                    Bitmap bitmapCreateScaledBitmap57 = Bitmap.createScaledBitmap(bitmapDecodeResource57, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap57;
                    canvas.drawBitmap(bitmapCreateScaledBitmap57, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
                case "Snowmobile":
                    Bitmap bitmapDecodeResource58 = BitmapFactory.decodeResource(getResources(), R.drawable.snow_mobile);
                    this.bitmap = bitmapDecodeResource58;
                    Bitmap bitmapCreateScaledBitmap58 = Bitmap.createScaledBitmap(bitmapDecodeResource58, 50, 50, false);
                    this.out = bitmapCreateScaledBitmap58;
                    canvas.drawBitmap(bitmapCreateScaledBitmap58, f2 - 20.0f, (f3 - 80.0f) - itemPosition, (Paint) null);
                    break;
            }
            canvas.drawText("(" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
            return;
        }
        canvas.drawText(vehicleName + " (" + Math.round(f) + "m)", f2, f3 - itemPosition, this.mTextPaint);
    }

    private String getItemName(String str) {
        if (str.contains("MZJ_8X") && Overlay.getConfig("8x")) {
            return "8x";
        }
        if (str.contains("MZJ_2X") && Overlay.getConfig("2x")) {
            return "2x";
        }
        if (str.contains("MZJ_HD") && Overlay.getConfig("Red Dot")) {
            return "Red Dot";
        }
        if (str.contains("MZJ_3X") && Overlay.getConfig("3x")) {
            return "3X";
        }
        if (str.contains("MZJ_QX") && Overlay.getConfig("Hollow")) {
            return "Hollow Sight";
        }
        if (str.contains("MZJ_6X") && Overlay.getConfig("6x")) {
            return "6x";
        }
        if (str.contains("MZJ_4X") && Overlay.getConfig("4x")) {
            return "4x";
        }
        if (str.contains("MZJ_SideRMR") && Overlay.getConfig("Canted")) {
            return "Canted Sight";
        }
        if (str.contains("AUG") && Overlay.getConfig("AUG")) {
            return "AUG";
        }
        if (str.contains("M762") && Overlay.getConfig("M762")) {
            return "M762";
        }
        if (str.contains("SCAR") && Overlay.getConfig("SCAR-L")) {
            return "SCAR-L";
        }
        if (str.contains("M416") && Overlay.getConfig("M416")) {
            return "M416";
        }
        if (str.contains("M16A4") && Overlay.getConfig("M16A4")) {
            return "M16A-4";
        }
        if (str.contains("Mk47") && Overlay.getConfig("Mk47 Mutant")) {
            return "Mk47 Mutant";
        }
        if (str.contains("G36") && Overlay.getConfig("G36C")) {
            return "G36C";
        }
        if (str.contains("QBZ") && Overlay.getConfig("QBZ")) {
            return "QBZ";
        }
        if (str.contains("AKM") && Overlay.getConfig("AKM")) {
            return "AKM";
        }
        if (str.contains("Groza") && Overlay.getConfig("Groza")) {
            return "Groza";
        }
        if (str.contains("PP19") && Overlay.getConfig("Bizon")) {
            return "Bizon";
        }
        if (str.contains("TommyGun") && Overlay.getConfig("TommyGun")) {
            return "TommyGun";
        }
        if (str.contains("MP5K") && Overlay.getConfig("MP5K")) {
            return "MP5K";
        }
        if (str.contains("UMP9") && Overlay.getConfig("UMP")) {
            return "UMP";
        }
        if (str.contains("Vector") && Overlay.getConfig("Vector")) {
            return "Vector";
        }
        if (str.contains("MachineGun_Uzi") && Overlay.getConfig("Uzi")) {
            return "Uzi";
        }
        if (str.contains("DP28") && Overlay.getConfig("DP28")) {
            return "DP28";
        }
        if (str.contains("M249") && Overlay.getConfig("M249")) {
            return "M249";
        }
        if (str.contains("MG3") && Overlay.getConfig("MG3")) {
            this.mTextPaint.setARGB(255, 115, 235, 223);
            return "MG3";
        }
        if (str.contains("Mosin") && Overlay.getConfig("Mosin")) {
            this.mTextPaint.setARGB(255, 115, 235, 223);
            return "Mosin";
        }
        if (str.contains("M1014") && Overlay.getConfig("M1014")) {
            this.mTextPaint.setARGB(255, 115, 235, 223);
            return "M1014";
        }
        if (str.contains("AWM") && Overlay.getConfig("AWM")) {
            this.mTextPaint.setColor(ViewCompat.MEASURED_STATE_MASK);
            return "AWM";
        }
        if (str.contains("QBU") && Overlay.getConfig("QBU")) {
            return "QBU";
        }
        if (str.contains("SLR") && Overlay.getConfig("SLR")) {
            return "SLR";
        }
        if (str.contains("SKS") && Overlay.getConfig("SKS")) {
            return "SKS";
        }
        if (str.contains("Mini14") && Overlay.getConfig("Mini14")) {
            return "Mini14";
        }
        if (str.contains("M24_") && Overlay.getConfig("M24")) {
            return "M24";
        }
        if (str.contains("Kar98k") && Overlay.getConfig("Kar98k")) {
            return "Kar98k";
        }
        if (str.contains("VSS") && Overlay.getConfig("VSS")) {
            return "VSS";
        }
        if (str.contains("Win94") && Overlay.getConfig("Win94")) {
            return "Win94";
        }
        if (str.contains("Mk14") && Overlay.getConfig("Mk14")) {
            this.mTextPaint.setColor(ViewCompat.MEASURED_STATE_MASK);
            return "Mk14";
        }
        if (str.contains("S12K") && Overlay.getConfig("S12K")) {
            return "S12K";
        }
        if (str.contains("DP12") && Overlay.getConfig("DBS")) {
            return "DBS";
        }
        if (str.contains("S686") && Overlay.getConfig("S686")) {
            return "S686";
        }
        if (str.contains("S1897") && Overlay.getConfig("S1897")) {
            return "S1897";
        }
        if (str.contains("Sickle") && Overlay.getConfig("Sickle")) {
            return "Sickle";
        }
        if (str.contains("Machete") && Overlay.getConfig("Machete")) {
            return "Machete";
        }
        if (str.contains("Cowbar") && Overlay.getConfig("Cowbar")) {
            return "Cowbar";
        }
        if (str.contains("CrossBow") && Overlay.getConfig("CrossBow")) {
            return "CrossBow";
        }
        if (str.contains("Pan") && Overlay.getConfig("Pan")) {
            return "Pan";
        }
        if (str.contains("SawedOff") && Overlay.getConfig("SawedOff")) {
            return "SawedOff";
        }
        if (str.contains("R1895") && Overlay.getConfig("R1895")) {
            return "R1895";
        }
        if (str.contains("Vz61") && Overlay.getConfig("Vz61")) {
            return "Vz61";
        }
        if (str.contains("P92") && Overlay.getConfig("P92")) {
            return "P92";
        }
        if (str.contains("P18C") && Overlay.getConfig("P18C")) {
            return "P18C";
        }
        if (str.contains("R45") && Overlay.getConfig("R45")) {
            return "R45";
        }
        if (str.contains("P1911") && Overlay.getConfig("P1911")) {
            return "P1911";
        }
        if (str.contains("DesertEagle") && Overlay.getConfig("Desert Eagle")) {
            return "DesertEagle";
        }
        if (str.contains("Ammo_762mm") && Overlay.getConfig("7.62")) {
            return "7.62";
        }
        if (str.contains("Ammo_45AC") && Overlay.getConfig("45ACP")) {
            this.mTextPaint.setColor(-3355444);
            return "45ACP";
        }
        if (str.contains("Ammo_556mm") && Overlay.getConfig("5.56")) {
            this.mTextPaint.setColor(-16711936);
            return "5.56";
        }
        if (str.contains("Ammo_9mm") && Overlay.getConfig("9mm")) {
            this.mTextPaint.setColor(InputDeviceCompat.SOURCE_ANY);
            return "9mm";
        }
        if (str.contains("Ammo_300Magnum") && Overlay.getConfig("300Magnum")) {
            this.mTextPaint.setColor(ViewCompat.MEASURED_STATE_MASK);
            return "300Magnum";
        }
        if (str.contains("Ammo_12Guage") && Overlay.getConfig("12 Guage")) {
            return "12 Guage";
        }
        if (str.contains("Ammo_Bolt") && Overlay.getConfig("Arrow")) {
            return "Arrow";
        }
        if (str.contains("Bag_Lv3") && Overlay.getConfig("Bag L 3")) {
            return "Bag lvl 3";
        }
        if (str.contains("Bag_Lv1") && Overlay.getConfig("Bag L 1")) {
            return "Bag lvl 1";
        }
        if (str.contains("Bag_Lv2") && Overlay.getConfig("Bag L 2")) {
            return "Bag lvl 2";
        }
        if (str.contains("Armor_Lv2") && Overlay.getConfig("Vest L 2")) {
            return "Vest lvl 2";
        }
        if (str.contains("Armor_Lv1") && Overlay.getConfig("Vest L 1")) {
            return "Vest lvl 1";
        }
        if (str.contains("Armor_Lv3") && Overlay.getConfig("Vest L 3")) {
            return "Vest lvl 3";
        }
        if (str.contains("Helmet_Lv2") && Overlay.getConfig("Helmet 2")) {
            return "Helmet lvl 2";
        }
        if (str.contains("Helmet_Lv1") && Overlay.getConfig("Helmet 1")) {
            return "Helmet lvl 1";
        }
        if (str.contains("Helmet_Lv3") && Overlay.getConfig("Helmet 3")) {
            return "Helmet lvl 3";
        }
        if (str.contains("Pills") && Overlay.getConfig("PainKiller")) {
            return "Painkiller";
        }
        if (str.contains("Injection") && Overlay.getConfig("Adrenaline")) {
            return "Adrenaline";
        }
        if (str.contains("Drink") && Overlay.getConfig("Energy Drink")) {
            return "Energy Drink";
        }
        if (str.contains("Firstaid") && Overlay.getConfig("FirstAidKit")) {
            return "FirstAidKit";
        }
        if (str.contains("Bandage") && Overlay.getConfig("Bandage")) {
            return "Bandage";
        }
        if (str.contains("FirstAidbox") && Overlay.getConfig("Medkit")) {
            return "Medkit";
        }
        if (str.contains("Grenade_Stun") && Overlay.getConfig("Stung")) {
            return "Stung";
        }
        if (str.contains("Grenade_Shoulei") && Overlay.getConfig("Grenade")) {
            return "Grenade";
        }
        if (str.contains("Grenade_Smoke") && Overlay.getConfig("Smoke")) {
            this.mTextPaint.setColor(-1);
            return "Smoke";
        }
        if (str.contains("Grenade_Burn") && Overlay.getConfig("Molotov")) {
            return "Molotov";
        }
        if (str.contains("Large_FlashHider") && Overlay.getConfig("Flash Hider Ar")) {
            return "Flash Hider Ar";
        }
        if (str.contains("QK_Large_C") && Overlay.getConfig("Ar Compensator")) {
            return "Ar Compensator";
        }
        if (str.contains("Mid_FlashHider") && Overlay.getConfig("Flash Hider SMG")) {
            return "Flash Hider SMG";
        }
        if (str.contains("QT_A_") && Overlay.getConfig("Tactical Stock")) {
            return "Tactical Stock";
        }
        if (str.contains("DuckBill") && Overlay.getConfig("Duckbill")) {
            return "DuckBill";
        }
        if (str.contains("Sniper_FlashHider") && Overlay.getConfig("Flash Hider Snp")) {
            return "Flash Hider Sniper";
        }
        if (str.contains("Mid_Suppressor") && Overlay.getConfig("Suppressor SMG")) {
            return "Suppressor SMG";
        }
        if (str.contains("HalfGrip") && Overlay.getConfig("Half Grip")) {
            return "Half Grip";
        }
        if (str.contains("Choke") && Overlay.getConfig("Choke")) {
            return "Choke";
        }
        if (str.contains("QT_UZI") && Overlay.getConfig("Stock Micro UZI")) {
            return "Stock Micro UZI";
        }
        if (str.contains("QK_Sniper") && Overlay.getConfig("SniperCompensator")) {
            return "Sniper Compensator";
        }
        if (str.contains("Sniper_Suppressor") && Overlay.getConfig("Sup Sniper")) {
            return "Suppressor Sniper";
        }
        if (str.contains("Large_Suppressor") && Overlay.getConfig("Suppressor Ar")) {
            return "Suppressor Ar";
        }
        if (str.contains("Sniper_EQ_") && Overlay.getConfig("Ex.Qd.Sniper")) {
            return "Ex.Qd.Sniper";
        }
        if (str.contains("Mid_Q_") && Overlay.getConfig("Qd.SMG")) {
            return "Qd.SMG";
        }
        if (str.contains("Mid_E_") && Overlay.getConfig("Ex.SMG")) {
            return "Ex.SMG";
        }
        if (str.contains("Sniper_Q_") && Overlay.getConfig("Qd.Sniper")) {
            return "Qd.Sniper";
        }
        if (str.contains("Sniper_E_") && Overlay.getConfig("Ex.Sniper")) {
            return "Ex.Sniper";
        }
        if (str.contains("Large_E_") && Overlay.getConfig("Ex.Ar")) {
            return "Ex.Ar";
        }
        if (str.contains("Large_EQ_") && Overlay.getConfig("Ex.Qd.Ar")) {
            return "Ex.Qd.Ar";
        }
        if (str.contains("Large_Q_") && Overlay.getConfig("Qd.Ar")) {
            return "Qd.Ar";
        }
        if (str.contains("Mid_EQ_") && Overlay.getConfig("Ex.Qd.SMG")) {
            return "Ex.Qd.SMG";
        }
        if (str.contains("Crossbow_Q") && Overlay.getConfig("Quiver CrossBow")) {
            return "Quiver CrossBow";
        }
        if (str.contains("ZDD_Sniper") && Overlay.getConfig("Bullet Loop")) {
            return "Bullet Loop";
        }
        if (str.contains("ThumbGrip") && Overlay.getConfig("Thumb Grip")) {
            return "Thumb Grip";
        }
        if (str.contains("Lasersight") && Overlay.getConfig("Laser Sight")) {
            return "Laser Sight";
        }
        if (str.contains("Angled") && Overlay.getConfig("Angled Grip")) {
            return "Angled Grip";
        }
        if (str.contains("LightGrip") && Overlay.getConfig("Light Grip")) {
            return "Light Grip";
        }
        if (str.contains("Vertical") && Overlay.getConfig("Vertical Grip")) {
            return "Vertical Grip";
        }
        if (str.contains("GasCan") && Overlay.getConfig("Gas Can")) {
            return "Gas Can";
        }
        if (str.contains("Mid_Compensator") && Overlay.getConfig("Compensator SMG")) {
            return "Compensator SMG";
        }
        if (str.contains("Flare") && Overlay.getConfig("Flare Gun")) {
            return "Flare Gun";
        }
        if (str.contains("Ghillie") && Overlay.getConfig("Ghillie Suit")) {
            return "Ghillie Suit";
        }
        if (str.contains("CheekPad") && Overlay.getConfig("CheekPad")) {
            return "CheekPad";
        }
        if (str.contains("PickUpListWrapperActor") && Overlay.getConfig("Crate")) {
            return "Crate";
        }
        if (str.contains("GoldenToken") && Overlay.getConfig("Shoptoken")) {
            return "Shoptoken";
        }
        if (str.contains("AirDropPlane") && Overlay.getConfig("DropPlane")) {
            return "DropPlane";
        }
        if (str.contains("AirDrop") && Overlay.getConfig("AirDrop")) {
            return "AirDrop";
        }
        return null;
    }

    private String getVehicleName(String str) {
        if (str.contains("Buggy") && Overlay.getConfig("Buggy")) {
            return "Buggy";
        }
        if (str.contains("UAZ") && Overlay.getConfig("UAZ")) {
            return "UAZ";
        }
        if (str.contains("MotorcycleC") && Overlay.getConfig("Trike")) {
            return "Trike";
        }
        if (str.contains("Motorcycle") && Overlay.getConfig("Bike")) {
            return "Bike";
        }
        if (str.contains("Dacia") && Overlay.getConfig("Dacia")) {
            return "Dacia";
        }
        if (str.contains("AquaRail") && Overlay.getConfig("Jet")) {
            return "Jet";
        }
        if (str.contains("PG117") && Overlay.getConfig("Boat")) {
            return "Boat";
        }
        if (str.contains("MiniBus") && Overlay.getConfig("Bus")) {
            return "Bus";
        }
        if (str.contains("Mirado") && Overlay.getConfig("Mirado")) {
            return "Mirado";
        }
        if (str.contains("Scooter") && Overlay.getConfig("Scooter")) {
            return "Scooter";
        }
        if (str.contains("Rony") && Overlay.getConfig("Rony")) {
            return "Rony";
        }
        if (str.contains("Snowbike") && Overlay.getConfig("Snowbike")) {
            return "Snowbike";
        }
        if (str.contains("Snowmobile") && Overlay.getConfig("Snowmobile")) {
            return "Snowmobile";
        }
        if (str.contains("Tuk") && Overlay.getConfig("Tempo")) {
            return "Tempo";
        }
        if (str.contains("PickUp") && Overlay.getConfig("Truck")) {
            return "Truck";
        }
        if (str.contains("BRDM") && Overlay.getConfig("BRDM")) {
            return "BRDM";
        }
        if (str.contains("LadaNiva") && Overlay.getConfig("LadaNiva")) {
            return "LadaNiva";
        }
        if (str.contains("Bigfoot") && Overlay.getConfig("Monster Truck")) {
            return "Monster Truck";
        }
        if (str.contains("CoupeRB") && Overlay.getConfig("CoupeRB")) {
            return "Coupe RB";
        }
        return (str.contains("UTV") && Overlay.getConfig("UTV")) ? "UTV" : "";
    }

    public static Bitmap scale(Bitmap bitmap, int i, int i2) {
        float f = i;
        float f2 = i2;
        if (bitmap.getWidth() / f >= bitmap.getHeight() / f2) {
            i2 = (int) ((f / bitmap.getWidth()) * bitmap.getHeight());
        } else {
            i = (int) ((f2 / bitmap.getHeight()) * bitmap.getWidth());
        }
        Bitmap bitmapCreateBitmap = Bitmap.createBitmap(i, i2, Bitmap.Config.ARGB_8888);
        float f3 = i;
        float width = f3 / bitmap.getWidth();
        float f4 = i2;
        float height = f4 / bitmap.getHeight();
        float f5 = f3 / 2.0f;
        float f6 = f4 / 2.0f;
        Matrix matrix = new Matrix();
        matrix.setScale(width, height, f5, f6);
        Canvas canvas = new Canvas(bitmapCreateBitmap);
        canvas.setMatrix(matrix);
        canvas.drawBitmap(bitmap, f5 - (bitmap.getWidth() / 2), f6 - (bitmap.getHeight() / 2), new Paint(2));
        return bitmapCreateBitmap;
    }
}
