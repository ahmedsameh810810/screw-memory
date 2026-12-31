package com.ahmed.screwmemory;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Floating layer that paints the card you already saw back onto the card that is face down.
 * No panel, no table: a full screen, non touchable layer plus one small bubble.
 */
public class OverlayService extends Service {

    private static final String CHAN = "screw_memory";
    private static final int NOTIF_ID = 41;

    public static int projResultCode = 0;
    public static Intent projResultData = null;

    private WindowManager wm;
    private CardLayer layer;
    private WindowManager.LayoutParams layerParams;
    private LinearLayout bubble;
    private WindowManager.LayoutParams bubbleParams;
    private LinearLayout menu;
    private WindowManager.LayoutParams menuParams;

    private Notification notif;
    private ScreenCapture capture;
    private boolean running = true;
    private int mode = 0;              // 0 normal, 1 swap, 2 shuffle

    private final Map<String, Bitmap> known = new HashMap<>();
    private List<TableMap.Slot> slots = new ArrayList<>();
    private int frameW = 1280, frameH = 720;
    private volatile long lastFrameAt = 0;
    private volatile java.util.Set<String> prevKeys = new java.util.HashSet<>();
    private volatile boolean reportedSizes = false;
    private android.os.Handler toastHandler;
    private int screenW = 1080, screenH = 1920;

    private String swapFirst = null;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        startInForeground();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        buildLayer();
        buildBubble();
        startCapture();
    }

    // ---------- capture ----------

    private void startCapture() {
        if (projResultData == null) { return; }
        try {
            // Android 14+: getMediaProjection throws unless the service is already foreground
            // WITH the mediaProjection type. Upgrade the type first.
            startForegroundTyped();
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            MediaProjection mp = mpm.getMediaProjection(projResultCode, projResultData);
            if (mp == null) return;
            // Android 14+ requires a registered callback before the virtual display exists
            try {
                mp.registerCallback(new MediaProjection.Callback() {
                    @Override public void onStop() { }
                }, null);
            } catch (Exception ignored) { }
            capture = new ScreenCapture(this);
            capture.start(mp, 1280, this::onFrame);
        } catch (Exception e) {
            flash("التصوير وقع: " + e.getClass().getSimpleName());
        }
    }

    private void startForegroundTyped() {
        if (notif == null) return;
        if (Build.VERSION.SDK_INT >= 29) {
            int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (Build.VERSION.SDK_INT >= 34) types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            startForeground(NOTIF_ID, notif, types);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void onFrame(int[] argb, int w, int h) {
        frameW = w;
        frameH = h;
        CardDetector.Result r = CardDetector.detect(argb, w, h);
        if (r.black) { slots = new ArrayList<>(); lastFrameAt = 0; if (layer != null) layer.postInvalidate(); return; }
        List<TableMap.Slot> now = TableMap.map(r);
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (TableMap.Slot s : now) if (s.player >= 0) keys.add(key(s.player, s.index));

        // hand cards all have the same size; the little cards in the trick pile do not.
        // Anything clearly smaller than the typical card is a played card, not a hand card.
        int medianW = medianWidth(now);

        slots = now;
        lastFrameAt = System.currentTimeMillis();
        if (running) {
            for (TableMap.Slot s : now) {
                if (s.player < 0) continue;          // the card played in the middle is already visible
                if (!s.card.faceUp) continue;
                if (medianW > 0 && s.card.w < medianW * 0.75f) continue;   // trick-pile card
                String key = key(s.player, s.index);
                if (known.containsKey(key)) continue;
                try {
                    Bitmap b = Bitmap.createBitmap(argb, s.card.y * w + s.card.x, w,
                            s.card.w, s.card.h, Bitmap.Config.ARGB_8888);
                    if (b != null) known.put(key, b);
                } catch (Exception ignored) { }
            }
        }
        prevKeys = keys;
        if (layer != null) layer.postInvalidate();
    }

    private static String key(int p, int i) { return p + ":" + i; }

    private static int medianWidth(List<TableMap.Slot> list) {
        List<Integer> ws = new ArrayList<>();
        for (TableMap.Slot s : list) if (s.player >= 0) ws.add(s.card.w);
        if (ws.isEmpty()) return 0;
        java.util.Collections.sort(ws);
        return ws.get(ws.size() / 2);
    }

    // ---------- the drawing layer ----------

    private class CardLayer extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        CardLayer(Context c) { super(c); }

        @Override protected void onDraw(Canvas canvas) {
            if (!running) return;
            // nothing is drawn from a stale frame: if the capture stalled, the last known
            // positions are not trustworthy any more
            if (lastFrameAt == 0 || System.currentTimeMillis() - lastFrameAt > 1200) return;
            if (slots == null || slots.isEmpty()) return;
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) return;
            if (!reportedSizes) {
                reportedSizes = true;
                android.util.Log.i("ScrewMemory", "frame=" + frameW + "x" + frameH
                        + " view=" + vw + "x" + vh + " kx=" + (vw / (float) frameW) + " ky=" + (vh / (float) frameH));
                toast("فريم " + frameW + "×" + frameH + " · شاشة " + vw + "×" + vh);
            }
            float kx = vw / (float) frameW;
            float ky = vh / (float) frameH;
            RectF dst = new RectF();
            for (TableMap.Slot s : slots) {
                if (s.player < 0) continue;
                // draw only when THIS frame still shows a face-down card in exactly this slot.
                // A lifted / moved / revealed / emptied slot is simply not drawn on.
                if (s.card.faceUp) continue;
                if (s.card.w <= 0 || s.card.h <= 0) continue;
                String kk = key(s.player, s.index);
                if (!prevKeys.contains(kk)) continue;      // seen face down on two frames in a row
                Bitmap b = known.get(kk);
                if (b == null) continue;
                dst.set(s.card.x * kx, s.card.y * ky, (s.card.x + s.card.w) * kx, (s.card.y + s.card.h) * ky);
                canvas.drawBitmap(b, null, dst, paint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (mode == 0) return false;
            if (e.getAction() != MotionEvent.ACTION_UP) return true;
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) return true;
            float fx = e.getX() * frameW / (float) vw;
            float fy = e.getY() * frameH / (float) vh;
            TableMap.Slot hit = null;
            for (TableMap.Slot s : slots) {
                if (s.player < 0) continue;
                if (fx >= s.card.x && fx <= s.card.x + s.card.w && fy >= s.card.y && fy <= s.card.y + s.card.h) { hit = s; break; }
            }
            if (hit == null) return true;
            String kk = key(hit.player, hit.index);
            if (mode == 2) {                       // shuffle: positions unknown from now on
                for (int i = 0; i < 4; i++) known.remove(key(hit.player, i));
                setMode(0);
                flash("الترتيب بقى مش معروف");
                return true;
            }
            if (swapFirst == null) { swapFirst = kk; flash("دوس على الكارت التاني"); return true; }
            Bitmap a = known.get(swapFirst), b = known.get(kk);
            if (b != null) known.put(swapFirst, b); else known.remove(swapFirst);
            if (a != null) known.put(kk, a); else known.remove(kk);
            swapFirst = null;
            setMode(0);
            flash("اتبدلوا");
            return true;
        }
    }

    private void buildLayer() {
        layer = new CardLayer(this);
        layerParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        layerParams.gravity = Gravity.TOP | Gravity.START;
        wm.addView(layer, layerParams);
    }

    private void setMode(int m) {
        mode = m;
        swapFirst = null;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (m == 0) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        layerParams.flags = flags;
        try { wm.updateViewLayout(layer, layerParams); } catch (Exception ignored) { }
        layer.postInvalidate();
        if (m != 0) flash(m == 1 ? "دوس على كارتين تبدلهم" : "دوس على صف عايز تلغي ترتيبه");
    }

    // ---------- the bubble ----------

    private void buildBubble() {
        bubble = new LinearLayout(this);
        bubble.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#CC0A2A1E"));
        bg.setStroke(dp(2), Color.parseColor("#7FD1A6"));
        bubble.setBackground(bg);
        TextView t = new TextView(this);
        t.setText("س");
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        bubble.addView(t);

        int size = dp(46);
        bubbleParams = new WindowManager.LayoutParams(size, size,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = Math.max(dp(8), screenW - size - dp(20));
        bubbleParams.y = dp(140);
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int startX, startY; long downAt; boolean moved; final android.os.Handler h = new android.os.Handler();
            Runnable longPress;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = bubbleParams.x; startY = bubbleParams.y;
                        moved = false; downAt = System.currentTimeMillis();
                        longPress = () -> { if (!moved) showMenu(); };
                        h.postDelayed(longPress, 450);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - downX), dy = (int) (e.getRawY() - downY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                        if (moved) {
                            int maxX = Math.max(0, screenW - bubbleParams.width - dp(8));
                            int maxY = Math.max(0, screenH - bubbleParams.height - dp(8));
                            bubbleParams.x = Math.min(maxX, Math.max(dp(4), startX + dx));
                            bubbleParams.y = Math.min(maxY, Math.max(dp(4), startY + dy));
                            try { wm.updateViewLayout(bubble, bubbleParams); } catch (Exception ignored) { }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        h.removeCallbacks(longPress);
                        if (!moved && System.currentTimeMillis() - downAt < 450) toggle();
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bubbleParams);
    }

    private void toggle() {
        running = !running;
        if (layer != null) layer.postInvalidate();
        flash(running ? "شغال" : "واقف");
    }

    private void showMenu() {
        if (menu != null) { hideMenu(); return; }
        menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#EE0A2A1E"));
        bg.setCornerRadius(dp(20));
        menu.setBackground(bg);
        menu.setPadding(dp(6), dp(4), dp(6), dp(4));
        addMenuButton("⇄ تبديل", () -> { hideMenu(); setMode(1); });
        addMenuButton("⤨ خلط", () -> { hideMenu(); setMode(2); });
        addMenuButton("جولة", () -> { hideMenu(); known.clear(); if (layer != null) layer.postInvalidate(); flash("جولة جديدة"); });
        menuParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        menuParams.gravity = Gravity.TOP | Gravity.START;
        menuParams.x = Math.max(dp(4), Math.min(bubbleParams.x, screenW - dp(210)));
        menuParams.y = bubbleParams.y + dp(56);
        wm.addView(menu, menuParams);
    }

    private void addMenuButton(String label, Runnable action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        b.setOnClickListener(v -> action.run());
        menu.addView(b);
    }

    private void hideMenu() {
        if (menu == null) return;
        try { wm.removeView(menu); } catch (Exception ignored) { }
        menu = null;
    }

    private void toast(final String msg) {
        if (toastHandler == null) toastHandler = new android.os.Handler(getMainLooper());
        toastHandler.post(() -> {
            try { android.widget.Toast.makeText(getApplicationContext(), msg, android.widget.Toast.LENGTH_SHORT).show(); }
            catch (Exception ignored) { }
        });
    }

    private void flash(String msg) { toast(msg); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // ---------- lifecycle ----------

    private void startInForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHAN, "ذاكرة السكرو", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHAN)
                : new Notification.Builder(this);
        b.setContentTitle("ذاكرة السكرو شغالة")
                .setContentText("الكورة الصغيرة دي هي التحكم.")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true);
        notif = b.build();
        // specialUse only here; the mediaProjection type is added in startForegroundTyped()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    @Override public void onDestroy() {
        try { if (capture != null) capture.stop(); } catch (Exception ignored) { }
        try { if (menu != null) wm.removeView(menu); } catch (Exception ignored) { }
        try { if (bubble != null) wm.removeView(bubble); } catch (Exception ignored) { }
        try { if (layer != null) wm.removeView(layer); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
