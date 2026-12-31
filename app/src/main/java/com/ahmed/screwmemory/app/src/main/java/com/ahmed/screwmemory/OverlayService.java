package com.ahmed.screwmemory;

import android.app.Notification;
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
        startForeground(NOTIF_ID, b.build());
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
        try {
            if (web != null) { panel.removeView(web); web.destroy(); web = null; }
            if (panel != null && panel.isAttachedToWindow()) wm.removeView(panel);
        } catch (Exception ignored) {}
        super.onDestroy();
    }
}
