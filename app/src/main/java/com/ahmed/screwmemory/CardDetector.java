package com.ahmed.screwmemory;

import java.util.ArrayList;
import java.util.List;

/** Finds card-shaped regions in a screenshot frame and says whether each one is face-up. */
public class CardDetector {

    public static class Card {
        public final int x, y, w, h;
        public final boolean faceUp;
        public final float faceScore;
        Card(int x, int y, int w, int h, boolean faceUp, float score) {
            this.x = x; this.y = y; this.w = w; this.h = h;
            this.faceUp = faceUp; this.faceScore = score;
        }
    }

    public static class Result {
        public final List<Card> cards = new ArrayList<>();
        public double meanLuma;
        public boolean black;      // screen capture blocked or nothing on screen
        public int width, height;
    }

    /** Detect cards in an ARGB frame. */
    public static Result detect(int[] argb, int w, int h) {
        Result r = new Result();
        r.width = w; r.height = h;

        long sum = 0;
        for (int i = 0; i < argb.length; i += 7) {
            int p = argb[i];
            int R = (p >> 16) & 0xff, G = (p >> 8) & 0xff, B = p & 0xff;
            sum += (R * 299 + G * 587 + B * 114) / 1000;
        }
        r.meanLuma = (sum / (double) ((argb.length + 6) / 7));
        r.black = r.meanLuma < 12;
        if (r.black) return r;

        // 1 = white card face, 2 = purple card back, 0 = table
        byte[] cls = new byte[w * h];
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            int R = (p >> 16) & 0xff, G = (p >> 8) & 0xff, B = p & 0xff;
            int mx = Math.max(R, Math.max(G, B));
            int mn = Math.min(R, Math.min(G, B));
            int v = mx;
            int s = mx == 0 ? 0 : (mx - mn) * 255 / mx;
            if (v > 175 && s < 70) { cls[i] = 1; continue; }
            // hue in 0..180 like OpenCV
            int hue;
            if (mx == mn) hue = 0;
            else if (mx == R) hue = (int) (30.0 * (((G - B) / (double) (mx - mn)) % 6 + 6) % 6);
            else if (mx == G) hue = (int) (30.0 * ((B - R) / (double) (mx - mn)) + 60);
            else hue = (int) (30.0 * ((R - G) / (double) (mx - mn)) + 120);
            if (hue > 115 && hue < 165 && s > 50 && v > 25 && v < 215) cls[i] = 2;
        }

        // connected components over every card-ish pixel (faces and backs), 4-neighbour
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int minArea = (int) ((h * 0.05) * (h * 0.05) * 1.1);
        int minW = (int) (w * 0.035);

        for (int start = 0; start < cls.length; start++) {
            if (cls[start] == 0 || seen[start]) continue;
            int sp = 0;
            stack[sp++] = start;
            seen[start] = true;
            int minX = w, maxX = -1, minY = h, maxY = -1, area = 0;
            while (sp > 0) {
                int idx = stack[--sp];
                int px = idx % w, py = idx / w;
                area++;
                if (px < minX) minX = px; if (px > maxX) maxX = px;
                if (py < minY) minY = py; if (py > maxY) maxY = py;
                if (px > 0 && !seen[idx - 1] && cls[idx - 1] != 0) { seen[idx - 1] = true; stack[sp++] = idx - 1; }
                if (px < w - 1 && !seen[idx + 1] && cls[idx + 1] != 0) { seen[idx + 1] = true; stack[sp++] = idx + 1; }
                if (py > 0 && !seen[idx - w] && cls[idx - w] != 0) { seen[idx - w] = true; stack[sp++] = idx - w; }
                if (py < h - 1 && !seen[idx + w] && cls[idx + w] != 0) { seen[idx + w] = true; stack[sp++] = idx + w; }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (area < minArea || bw < minW) continue;
            float ar = bh / (float) bw;
            if (ar < 1.15f || ar > 1.95f) continue;
            float fill = area / (float) (bw * bh);
            if (fill < 0.5f) continue;

            // face or back: white share in the middle of the box
            int cx0 = minX + (int) (bw * 0.22), cx1 = minX + (int) (bw * 0.78);
            int cy0 = minY + (int) (bh * 0.22), cy1 = minY + (int) (bh * 0.78);
            int white = 0, total = 0;
            for (int y = cy0; y < cy1; y += 2) {
                for (int x = cx0; x < cx1; x += 2) {
                    if (cls[y * w + x] == 1) white++;
                    total++;
                }
            }
            float score = total == 0 ? 0 : white / (float) total;

            // drop a box that is mostly inside a bigger one already kept
            boolean dup = false;
            for (Card c : r.cards) {
                if (minX >= c.x && minY >= c.y && maxX <= c.x + c.w && maxY <= c.y + c.h) { dup = true; break; }
            }
            if (dup) continue;

            r.cards.add(new Card(minX, minY, bw, bh, score > 0.45f, score));
        }
        return r;
    }
}
