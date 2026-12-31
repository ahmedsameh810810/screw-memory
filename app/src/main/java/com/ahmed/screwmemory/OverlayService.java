package com.ahmed.screwmemory;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.SystemClock;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public class OverlayService extends Service {

    private static final String CHAN = "screw_memory";
    private static final int NOTIF_ID = 41;

    private WindowManager wm;
    private LinearLayout panel;
    private LinearLayout header;
    private WebView web;
    private WindowManager.LayoutParams params;
    private boolean collapsed = false;
    private ScreenCapture capture;
    private HashMap<String, Long> lastSent = new HashMap<>();
    public static int projResultCode = 0;
    public static android.content.Intent projResultData = null;
    private int panelW, panelH, bubble;

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        startInForeground();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        panelW = dp(300);
        panelH = dp(430);
        bubble = dp(56);
        buildPanel();
        startCapture();
    }

    private void startCapture() {
        if (projResultData == null) {
            pushState("التصوير مش مفعّل — دوس «اسمح بتصوير الشاشة» من التطبيق", false);
            return;
        }
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            MediaProjection mp = mpm.getMediaProjection(projResultCode, projResultData);
            if (mp == null) { pushState("مش قادر أبدأ التصوير — جرّب تقفل النافذة وتفتحها تاني", false); return; }
            capture = new ScreenCapture(this);
            capture.start(mp, 1280, this::onFrame);
            pushState("التصوير شغال — بستنى كارت يتكشف", true);
        } catch (Exception e) {
            pushState("التصوير وقع: " + e.getClass().getSimpleName(), false);
        }
    }

    private void pushState(String text, boolean ok) {
        if (web == null) return;
        final String js = "window.onCaptureState && onCaptureState(" + jsStr(text) + "," + ok + ");";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private static String jsStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private void onFrame(int[] argb, int w, int h) {
        CardDetector.Result r = CardDetector.detect(argb, w, h);
        if (r.black) { pushState("الفريم أسود — التصوير متوقف أو اللعبة بتحجب الشاشة", false); return; }

        java.util.List<TableMap.Slot> slots = TableMap.map(r);
        int found = 0;
        for (TableMap.Slot s : slots) {
            if (!s.card.faceUp) continue;
            // ignore anything that lands on top of our own floating window
            if (overlapsPanel(s.card, w, h)) continue;
            found++;
            String key = s.player + ":" + s.index;
            long now = SystemClock.elapsedRealtime();
            Long last = lastSent.get(key);
            if (last != null && now - last < 1200) continue;
            lastSent.put(key, now);

            String dataUrl = cropToDataUrl(argb, w, h, s.card);
            if (dataUrl == null) continue;
            final String js = s.player < 0
                    ? "window.onAutoGround && onAutoGround(" + jsStr(dataUrl) + ");"
                    : "window.onAutoCard && onAutoCard(" + s.player + "," + s.index + "," + jsStr(dataUrl) + ");";
            if (web != null) web.post(() -> web.evaluateJavascript(js, null));
        }
        if (found == 0) pushState("التصوير شغال — مفيش كارت مكشوف دلوقتي", true);
        else pushState("الكشف شغال — لقيت " + found + " كارت مكشوف", true);
    }

    /** true when the detected card sits inside our own overlay window */
    private boolean overlapsPanel(CardDetector.Card c, int fw, int fh) {
        if (params == null) return false;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float k = fw / (float) dm.widthPixels;
        int px = (int) (params.x * k), py = (int) (params.y * k);
        int pw = (int) (params.width * k), ph = (int) (params.height * k);
        int cx = c.x + c.w / 2, cy = c.y + c.h / 2;
        return cx >= px && cx <= px + pw && cy >= py && cy <= py + ph;
    }

    private String cropToDataUrl(int[] argb, int w, int h, CardDetector.Card c) {
        try {
            int x = Math.max(0, c.x), y = Math.max(0, c.y);
            int cw = Math.min(c.w, w - x), ch = Math.min(c.h, h - y);
            if (cw < 20 || ch < 20) return null;
            int[] px = new int[cw * ch];
            for (int yy = 0; yy < ch; yy++) {
                System.arraycopy(argb, (y + yy) * w + x, px, yy * cw, cw);
            }
            Bitmap bmp = Bitmap.createBitmap(px, cw, ch, Bitmap.Config.ARGB_8888);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, out);
            bmp.recycle();
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private void startInForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHAN, "نافذة ذاكرة السكرو",
                    NotificationManager.IMPORTANCE_LOW);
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
                .setContentText("النافذة فوق اللعبة. دوس هنا تقفلها.")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, b.build());
        }
    }

    private void buildPanel() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0A2A1E"));
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), Color.parseColor("#2C6B4F"));
        panel.setBackground(bg);
        panel.setClipToOutline(true);

        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#124733"), Color.parseColor("#0C3325")});
        hb.setCornerRadius(dp(16));
        header.setBackground(hb);
        header.setPadding(dp(10), 0, dp(6), 0);

        TextView title = new TextView(this);
        title.setText("ذاكرة السكرو");
        title.setTextColor(Color.parseColor("#E2C060"));
        title.setTextSize(13);
        title.setSingleLine(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, tlp);

        header.addView(chip("—", v -> toggle()));
        header.addView(chip("✕", v -> stopSelf()));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        if (Build.VERSION.SDK_INT >= 16) {
            s.setAllowFileAccessFromFileURLs(true);
            s.setAllowUniversalAccessFromFileURLs(true);
        }
        web.setBackgroundColor(Color.parseColor("#07190F"));
        web.addJavascriptInterface(new Store(), "AndroidStore");
        web.loadUrl("file:///android_asset/index.html");

        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        panel.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));
        panel.addView(web, wlp);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                panelW, panelH, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(16);
        params.y = dp(90);

        header.setOnTouchListener(new DragListener());
        wm.addView(panel, params);
    }

    private TextView chip(String label, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.parseColor("#F4F1E6"));
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        t.setWidth(dp(34));
        t.setHeight(dp(34));
        t.setOnClickListener(click);
        return t;
    }

    private void toggle() {
        collapsed = !collapsed;
        if (collapsed) {
            web.setVisibility(View.GONE);
            params.width = bubble;
            params.height = bubble;
        } else {
            web.setVisibility(View.VISIBLE);
            params.width = panelW;
            params.height = panelH;
        }
        wm.updateViewLayout(panel, params);
    }

    private class DragListener implements View.OnTouchListener {
        private int startX, startY;
        private float downX, downY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x;
                    startY = params.y;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) (e.getRawX() - downX);
                    int dy = (int) (e.getRawY() - downY);
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                    if (moved) {
                        params.x = startX + dx;
                        params.y = startY + dy;
                        wm.updateViewLayout(panel, params);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) v.performClick();
                    return true;
            }
            return false;
        }
    }

    public class Store {
        @JavascriptInterface
        public String get() {
            return getSharedPreferences("screw", MODE_PRIVATE).getString("state", "");
        }

        @JavascriptInterface
        public void set(String value) {
            getSharedPreferences("screw", MODE_PRIVATE).edit().putString("state", value).apply();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        try { if (capture != null) capture.stop(); } catch (Exception ignored) {}
        try {
            if (web != null) { panel.removeView(web); web.destroy(); web = null; }
            if (panel != null && panel.isAttachedToWindow()) wm.removeView(panel);
        } catch (Exception ignored) {}
        super.onDestroy();
    }
}
