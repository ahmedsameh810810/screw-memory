package com.ahmed.screwmemory;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.media.projection.MediaProjectionManager;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView status;
    private Button allow, open, close, captureBtn;
    private static final int REQ_CAPTURE = 101;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#07190F"));
        int p = dp(22);
        root.setPadding(p, p * 2, p, p);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("ذاكرة السكرو");
        title.setTextColor(Color.parseColor("#F4F1E6"));
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("نافذة صغيرة تفضل فوق لعبة السكرو، تدوس على أي كارت شفته ويفضل فاكره لك طول الجولة.");
        sub.setTextColor(Color.parseColor("#9DB2A6"));
        sub.setTextSize(14);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(10), 0, dp(22));
        root.addView(sub);

        status = new TextView(this);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, 0, 0, dp(14));
        root.addView(status);

        allow = mkButton("اسمح بالظهور فوق التطبيقات", "#E2C060", "#1B1503");
        allow.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });
        root.addView(allow);

        captureBtn = mkButton("١. اسمح بتصوير الشاشة", "#123F5A", "#CFE9F7");
        captureBtn.setOnClickListener(v -> {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        });
        root.addView(captureBtn);

        open = mkButton("٢. افتح النافذة", "#15553C", "#F4F1E6");
        open.setOnClickListener(v -> {
            Intent i = new Intent(this, OverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
            }
            status.postDelayed(this::refresh, 400);
        });
        root.addView(open);

        close = mkButton("اقفل النافذة", "#3A1418", "#FF8D8D");
        close.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            status.postDelayed(this::refresh, 300);
        });
        root.addView(close);

        setContentView(root);
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE) {
            if (res == RESULT_OK && data != null) {
                OverlayService.projResultCode = res;
                OverlayService.projResultData = data;
                stopService(new Intent(this, OverlayService.class));
                Intent i = new Intent(this, OverlayService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                status.postDelayed(this::refresh, 500);
            } else {
                status.setText("لازم توافق على تصوير الشاشة عشان الكشف يشتغل.");
                status.setTextColor(Color.parseColor("#FFB3B3"));
            }
        }
    }

    private Button mkButton(String text, String bg, String fg) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(16);
        btn.setTextColor(Color.parseColor(fg));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(Color.parseColor(bg));
        g.setCornerRadius(dp(14));
        btn.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        lp.bottomMargin = dp(10);
        btn.setLayoutParams(lp);
        return btn;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        boolean can = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        allow.setVisibility(can ? View.GONE : View.VISIBLE);
        boolean cap = OverlayService.projResultData != null;
        status.setText(can
                ? (cap ? "الإذنين تمام — التصوير شغال." : "الظهور تمام. لسه محتاج إذن تصوير الشاشة.")
                : "لسه محتاج إذن «الظهور فوق التطبيقات».");
        status.setTextColor(Color.parseColor(can ? "#7FD1A0" : "#FFB3B3"));
        open.setEnabled(can);
        open.setAlpha(can ? 1f : 0.4f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }
}
