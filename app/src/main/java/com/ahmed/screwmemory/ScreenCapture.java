package com.ahmed.screwmemory;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/** Grabs scaled screenshots a few times a second and hands the pixels to a listener. */
public class ScreenCapture {

    public interface FrameListener {
        void onFrame(int[] argb, int width, int height);
    }

    private final Context ctx;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler handler;
    private FrameListener listener;
    private long lastFrameAt = 0;
    private static final long MIN_GAP_MS = 250;

    public ScreenCapture(Context ctx) { this.ctx = ctx; }

    public void start(MediaProjection p, int targetWidth, FrameListener l) {
        stop();
        this.projection = p;
        this.listener = l;

        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);

        int w = targetWidth;
        int h = (int) Math.round(dm.heightPixels * (targetWidth / (double) dm.widthPixels));
        h = Math.min(h, 1600);

        thread = new HandlerThread("capture");
        thread.start();
        handler = new Handler(thread.getLooper());

        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("screw-memory", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);

        reader.setOnImageAvailableListener(r -> {
            long now = System.currentTimeMillis();
            Image img = null;
            try {
                img = r.acquireLatestImage();
                if (img == null || now - lastFrameAt < MIN_GAP_MS) return;
                lastFrameAt = now;
                Image.Plane plane = img.getPlanes()[0];
                ByteBuffer buf = plane.getBuffer();
                int pixelStride = plane.getPixelStride();
                int rowStride = plane.getRowStride();
                int ww = img.getWidth(), hh = img.getHeight();
                int[] argb = new int[ww * hh];
                byte[] row = new byte[rowStride];
                for (int y = 0; y < hh; y++) {
                    buf.position(y * rowStride);
                    buf.get(row, 0, Math.min(rowStride, buf.remaining()));
                    int base = y * ww;
                    for (int x = 0; x < ww; x++) {
                        int o = x * pixelStride;
                        int R = row[o] & 0xff, G = row[o + 1] & 0xff, B = row[o + 2] & 0xff;
                        argb[base + x] = 0xff000000 | (R << 16) | (G << 8) | B;
                    }
                }
                if (listener != null) listener.onFrame(argb, ww, hh);
            } catch (Exception e) {
                // a broken frame is not a reason to stop the loop
            } finally {
                if (img != null) try { img.close(); } catch (Exception ignored) {}
            }
        }, handler);
    }

    public void stop() {
        try { if (display != null) display.release(); } catch (Exception ignored) {}
        display = null;
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        reader = null;
        try { if (thread != null) thread.quitSafely(); } catch (Exception ignored) {}
        thread = null;
        if (projection != null) { try { projection.stop(); } catch (Exception ignored) {} }
        projection = null;
    }
}
