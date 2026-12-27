package dev.noen.swvehicles.client;

import java.util.List;

/** Разметка HUD в стиле голопроектора. Не зависит от Minecraft: рисует через Canvas. */
public final class HudPaint {
    public interface Canvas {
        void fill(int x1, int y1, int x2, int y2, int argb);
        void text(String s, int x, int y, int argb);
        int width(String s);
        /** Крупный текст. */
        void big(String s, int x, int y, float scale, int argb);
    }

    /** cooldown - доля оставшейся перезарядки, active - способность включена. */
    public record Ability(String icon, String key, String label, float cooldown, boolean active) {}
    public record Vehicle(String name, String seat, float hull, float hullMax, float shield, float shieldMax,
                          float heat, boolean overheated, boolean pilot, String heatLabel, String overheatLabel,
                          List<Ability> abilities) {}
    public record Unit(String name, String sub, float hp, float hpMax, float armor, float armorMax,
                       String hpLabel, String armorLabel) {}

    private static final int BACK = 0xB0081420, EDGE = 0xFF3FB8FF, DIM = 0x603FB8FF,
            TEXT = 0xFFE6F6FF, SOFT = 0xFF8FBBD6, GREEN = 0xFF4FE08A, AMBER = 0xFFFFB63D, RED = 0xFFFF4B4B,
            SHIELD = 0xFF45C8FF, ARMOR = 0xFFD5DCE6;

    private HudPaint() {}

    private static void panel(Canvas c, int x, int y, int w, int h) {
        c.fill(x, y, x + w, y + h, BACK);
        c.fill(x, y, x + w, y + 1, DIM);
        c.fill(x, y + h - 1, x + w, y + h, DIM);
        // яркие уголки
        for (int i = 0; i < 2; i++) {
            int cx = i == 0 ? x : x + w - 1, step = i == 0 ? 1 : -1;
            c.fill(Math.min(cx, cx + step * 9), y, Math.max(cx, cx + step * 9) + 1, y + 1, EDGE);
            c.fill(cx, y, cx + 1, y + 7, EDGE);
            c.fill(Math.min(cx, cx + step * 9), y + h - 1, Math.max(cx, cx + step * 9) + 1, y + h, EDGE);
            c.fill(cx, y + h - 7, cx + 1, y + h, EDGE);
        }
    }

    /** Полоса из делений. */
    private static void bar(Canvas c, int x, int y, int w, int h, float part, int color) {
        int cells = w / 5;
        float filled = Math.max(0, Math.min(1, part)) * cells;
        for (int i = 0; i < cells; i++) {
            int left = x + i * 5;
            c.fill(left, y, left + 4, y + h, 0x50203040);
            int lit = Math.round(4 * Math.max(0, Math.min(1, filled - i)));
            if (lit > 0) c.fill(left, y, left + lit, y + h, color);
        }
    }

    private static int health(float part, float time) {
        if (part > 0.5f) return GREEN;
        if (part > 0.25f) return AMBER;
        return (int) (time * 4) % 2 == 0 ? RED : 0xFF8A2020;
    }

    private static void stat(Canvas c, int x, int y, int w, String label, float value, float max, int color) {
        String number = (int) Math.ceil(value) + " / " + (int) max;
        c.text(label, x, y, SOFT);
        c.text(number, x + w - c.width(number), y, TEXT);
        bar(c, x, y + 10, w, 4, value / max, color);
    }

    private static final int WHITE = 0xFFF4F7FA, FAINT = 0x90F4F7FA, TRACK = 0x60101418;

    private static void shadow(Canvas c, int x1, int y1, int x2, int y2, int color) {
        c.fill(x1 + 1, y1 + 1, x2 + 1, y2 + 1, 0x60000000);
        c.fill(x1, y1, x2, y2, color);
    }

    /** Скошенная полоса из сегментов. */
    private static void slant(Canvas c, int x, int y, int w, int h, float part, int segments, int color) {
        float filled = Math.max(0, Math.min(1, part)) * w;
        for (int row = 0; row < h; row++) {
            int skew = (h - 1 - row) / 2;
            for (int i = 0; i < segments; i++) {
                int from = i * w / segments, to = (i + 1) * w / segments - 2;
                c.fill(x + skew + from, y + row, x + skew + to, y + row + 1, TRACK);
                int lit = Math.min(to, Math.round(filled));
                if (lit > from) c.fill(x + skew + from, y + row, x + skew + lit, y + row + 1, color);
            }
        }
    }

    /** Нижняя часть экрана: корпус, щит, способности и перегрев, как в Battlefront II. */
    public static void vehicle(Canvas c, int screenW, int screenH, Vehicle v, float time) {
        int cx = screenW / 2, w = 180, left = cx - w / 2;
        // пассажиру оставляем место под хотбар
        int bottom = screenH - (v.pilot() ? 6 : 52);
        float part = v.hull() / v.hullMax();
        int hullColor = part > 0.3f ? WHITE : health(part, time);

        c.big(Integer.toString((int) Math.ceil(v.hull())), left, bottom - 42, 1.6f, hullColor);
        String name = v.name().toUpperCase(java.util.Locale.ROOT);
        c.text(name, left + w - c.width(name), bottom - 39, WHITE);
        c.text(v.seat(), left + w - c.width(v.seat()), bottom - 49, FAINT);
        if (v.shieldMax() > 0) slant(c, left + 3, bottom - 28, w, 2, v.shield() / v.shieldMax(), 1, SHIELD);
        slant(c, left, bottom - 24, w, 7, part, 10, hullColor);

        if (v.pilot()) { // перегрев - внизу, под корпусом
            int heatW = 140, heatX = cx - heatW / 2;
            int color = v.overheated() ? RED : v.heat() > 0.7f ? AMBER : WHITE;
            slant(c, heatX, bottom - 11, heatW, 3, v.heat(), 1, color);
            String label = v.overheated() ? v.overheatLabel() : v.heatLabel();
            if (!v.overheated() || (int) (time * 5) % 2 == 0) {
                c.text(label, cx - c.width(label) / 2, bottom - 7, v.overheated() ? RED : FAINT);
            }
        }

        cards(c, screenW, left + w, bottom, v.abilities());
    }

    private static final int CARD_W = 24, CARD_H = 34, GAP = 4;

    /** Значки 12x12, нарисованы точками. */
    private static String[] icon(String name) {
        return switch (name) {
            case "torpedo" -> new String[]{
                    ".....##.....", "....####....", "...######...", "...##..##...", "...##..##...", "...######...",
                    "...######...", "..########..", ".##.####.##.", ".#..####..#.", ".....##.....", "....#..#...."};
            case "bomb" -> new String[]{
                    ".........##.", "........#...", ".......#....", ".....###....", "...#######..", "..#########.",
                    "..##.######.", "..#.#######.", "..#########.", "..#########.", "...#######..", ".....###...."};
            case "roll" -> new String[]{
                    "....####....", "..##....##..", ".#........#.", ".#.......###", "#.........#.", "#...##......",
                    "......##...#", ".#.........#", "###.......#.", ".#........#.", "..##....##..", "....####...."};
            case "boost" -> new String[]{
                    ".....##.....", "....####....", "...##..##...", "..##....##..", ".##..##..##.", "....####....",
                    "...##..##...", "..##....##..", ".##..##..##.", "....####....", "...##..##...", "..##....##.."};
            case "doors" -> new String[]{
                    "############", "#....##....#", "#....##....#", "#....##....#", "#.##.##.##.#", "###..##..###",
                    "#.##.##.##.#", "#....##....#", "#....##....#", "#....##....#", "#....##....#", "############"};
            default -> new String[]{ // место
                    "..###.......", "..###.......", "..###.......", "..###.....#.", "..###.....##", "..###..#####",
                    "..########..", "..########..", "......##....", "......##....", "....######..", "...########."};
        };
    }

    /** Наклонный прямоугольник: верх сдвинут вправо. */
    private static void card(Canvas c, int x, int y, int fromRow, int toRow, int color) {
        for (int row = fromRow; row < toRow; row++) {
            int skew = (CARD_H - 1 - row) / 7;
            c.fill(x + skew, y + row, x + skew + CARD_W, y + row + 1, color);
        }
    }

    private static void small(Canvas c, String s, int centre, int y, int color) {
        c.big(s, centre - Math.round(c.width(s) * 0.7f / 2), y, 0.7f, color);
    }

    /** Карточки способностей в правом нижнем углу. */
    private static void cards(Canvas c, int screenW, int barRight, int bottom, List<Ability> abilities) {
        int total = abilities.size() * (CARD_W + GAP) - GAP;
        int x = screenW - 8 - total;
        // на узком экране поднимаем карточки над панелью, чтобы не налезали
        int y = bottom - CARD_H - 13 - (x < barRight + 8 ? 48 : 0);
        for (Ability a : abilities) {
            boolean waiting = a.cooldown() > 0;
            card(c, x, y, 0, CARD_H, a.active() ? 0xE0F4F7FA : 0xA0101820);
            if (waiting) { // перезарядка заполняет карточку снизу вверх
                card(c, x, y, Math.round(CARD_H * Math.min(1, a.cooldown())), CARD_H, 0x602E8BFF);
            }
            card(c, x, y, 0, 2, waiting ? FAINT : SHIELD);
            int ink = a.active() ? 0xFF101820 : waiting ? 0x70F4F7FA : WHITE;
            String[] rows = icon(a.icon());
            for (int r = 0; r < rows.length; r++) {
                for (int i = 0; i < rows[r].length(); i++) {
                    if (rows[r].charAt(i) == '#') c.fill(x + 8 + i, y + 6 + r, x + 9 + i, y + 7 + r, ink);
                }
            }
            c.text(a.key(), x + CARD_W / 2 + 1 - c.width(a.key()) / 2, y + 23, ink);
            small(c, a.label(), x + CARD_W / 2, y + CARD_H + 2, FAINT);
            x += CARD_W + GAP;
        }
    }

    /** Прицел пилота: тонкое кольцо с разрывами, скорость слева и высота справа. */
    public static void reticle(Canvas c, int cx, int cy, boolean overheated, String speed, String altitude) {
        int color = overheated ? RED : WHITE;
        c.fill(cx - 1, cy - 1, cx + 1, cy + 1, color);
        for (int deg = 0; deg < 360; deg += 4) {
            if (deg % 90 < 16 || deg % 90 > 74) continue;
            double a = Math.toRadians(deg);
            int x = cx + (int) Math.round(Math.cos(a) * 14), y = cy + (int) Math.round(Math.sin(a) * 14);
            shadow(c, x, y, x + 1, y + 1, color);
        }
        shadow(c, cx - 24, cy, cx - 18, cy + 1, color);
        shadow(c, cx + 18, cy, cx + 24, cy + 1, color);
        c.text(speed, cx - 30 - c.width(speed), cy - 4, FAINT);
        c.text(altitude, cx + 30, cy - 4, FAINT);
    }

    /** Карточка цели под прицелом. */
    public static void target(Canvas c, int cx, int cy, Unit u, float time) {
        int w = 130, x = cx - w / 2, y = cy + 28;
        panel(c, x, y, w, 61);
        c.text(u.name(), x + 7, y + 6, EDGE);
        c.text(u.sub(), x + w - 7 - c.width(u.sub()), y + 6, SOFT);
        stat(c, x + 7, y + 19, w - 14, u.hpLabel(), u.hp(), u.hpMax(), health(u.hp() / u.hpMax(), time));
        if (u.armorMax() > 0) stat(c, x + 7, y + 37, w - 14, u.armorLabel(), u.armor(), u.armorMax(), ARMOR);
    }

    /** Список отряда слева вверху. */
    public static void squad(Canvas c, String title, List<Unit> units, float time) {
        if (units.isEmpty()) return;
        int w = 128, x = 6, y = 6;
        panel(c, x, y, w, 17 + units.size() * 23);
        c.text(title, x + 6, y + 5, EDGE);
        int row = y + 16;
        for (Unit u : units) {
            c.text(u.name(), x + 6, row, TEXT);
            c.text(u.sub(), x + w - 6 - c.width(u.sub()), row, SOFT);
            bar(c, x + 6, row + 10, w - 12, 3, u.hp() / u.hpMax(), health(u.hp() / u.hpMax(), time));
            bar(c, x + 6, row + 15, w - 12, 2, u.armor() / u.armorMax(), ARMOR);
            row += 23;
        }
    }
}
