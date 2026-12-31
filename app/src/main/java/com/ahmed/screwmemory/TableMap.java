package com.ahmed.screwmemory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Turns detected card boxes into board positions.
 * THIS IS THE ONE PLACE that decides which screen region belongs to which player/slot,
 * so a different table layout (4 or 6 players) is changed here and nowhere else.
 */
public class TableMap {

    public static class Slot {
        public final int player;   // -1 = the card played in the middle of the table
        public final int index;    // 0..3, left to right
        public final CardDetector.Card card;
        Slot(int player, int index, CardDetector.Card card) {
            this.player = player; this.index = index; this.card = card;
        }
    }

    private static final float ROW_TOLERANCE = 0.12f; // of frame height

    public static List<Slot> map(CardDetector.Result r) {
        List<Slot> out = new ArrayList<>();
        if (r.cards.isEmpty()) return out;

        // group by horizontal rows
        List<List<CardDetector.Card>> rows = new ArrayList<>();
        List<CardDetector.Card> sorted = new ArrayList<>(r.cards);
        Collections.sort(sorted, Comparator.comparingInt(c -> c.y + c.h / 2));

        for (CardDetector.Card c : sorted) {
            float cy = c.y + c.h / 2f;
            List<CardDetector.Card> hit = null;
            for (List<CardDetector.Card> row : rows) {
                float ry = row.get(0).y + row.get(0).h / 2f;
                if (Math.abs(cy - ry) < r.height * ROW_TOLERANCE) { hit = row; break; }
            }
            if (hit == null) { hit = new ArrayList<>(); rows.add(hit); }
            hit.add(c);
        }

        // player rows are the ones with at least 3 cards; the lowest row on screen is me
        List<List<CardDetector.Card>> playerRows = new ArrayList<>();
        List<CardDetector.Card> loose = new ArrayList<>();
        for (List<CardDetector.Card> row : rows) {
            if (row.size() >= 3) playerRows.add(row); else loose.addAll(row);
        }
        playerRows.sort((a, b) -> Integer.compare(
                b.get(0).y + b.get(0).h / 2, a.get(0).y + a.get(0).h / 2));

        for (int ri = 0; ri < playerRows.size(); ri++) {
            List<CardDetector.Card> row = playerRows.get(ri);
            Collections.sort(row, Comparator.comparingInt(c -> c.x));
            int player = ri; // ri 0 = bottom row = me
            for (int i = 0; i < row.size() && i < 4; i++) {
                out.add(new Slot(player, i, row.get(i)));
            }
        }
        for (CardDetector.Card c : loose) out.add(new Slot(-1, -1, c));
        return out;
    }
}
