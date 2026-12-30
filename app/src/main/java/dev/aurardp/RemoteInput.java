package dev.aurardp;

import java.util.LinkedHashSet;
import java.util.Set;

/** Translates Android evdev events into RDP scancodes and pointer PDUs. UI thread only. */
final class RemoteInput {
    interface Sink { void send(int kind, int a, int b, int c); }
    private final Sink sink;
    private final Set<Integer> held = new LinkedHashSet<>();
    private int buttons;
    private double vertical, horizontal;
    private static final int[] BUTTONS = {0x1000, 0x2000, 0x4000, 1, 2};
    private int x, y;

    RemoteInput(Sink sink) { this.sink = sink; }

    void focus(boolean scroll, boolean num, boolean caps) {
        sink.send(4, (scroll ? 1 : 0) | (num ? 2 : 0) | (caps ? 4 : 0), 0, 0);
    }

    static int scan(int evdev) {
        if ((evdev >= 1 && evdev <= 83) || (evdev >= 86 && evdev <= 88)) return evdev;
        return switch (evdev) {
            case 85 -> 0x29;                   // 半角 / 全角
            case 89 -> 0x73;                   // ろ
            case 90, 91, 93 -> 0x70;           // カタカナ / ひらがな
            case 92 -> 0x79;                   // 変換
            case 94 -> 0x7b;                   // 無変換
            case 95 -> 0x7e;
            case 96 -> 0x11c;                  // keypad Enter
            case 97 -> 0x11d;                  // right Ctrl
            case 98 -> 0x135;
            case 99 -> 0x137;
            case 100 -> 0x138;
            case 102 -> 0x147;
            case 103 -> 0x148;
            case 104 -> 0x149;
            case 105 -> 0x14b;
            case 106 -> 0x14d;
            case 107 -> 0x14f;
            case 108 -> 0x150;
            case 109 -> 0x151;
            case 110 -> 0x152;
            case 111 -> 0x153;
            case 124 -> 0x7d;                  // 円
            case 125 -> 0x15b;
            case 126 -> 0x15c;
            case 127, 139 -> 0x15d;
            default -> 0;
        };
    }

    void key(int scan, boolean down) {
        if (scan == 0) return;
        if (down) sink.send(1, scan, 1, held.add(scan) ? 0 : 1);
        else if (held.remove(scan)) sink.send(1, scan, 0, 0);
    }

    boolean heldEither(int left, int right) {
        return held.contains(left) || held.contains(right);
    }

    void chord(int... scans) {
        boolean[] added = new boolean[scans.length];
        for (int i = 0; i < scans.length; i++) {
            added[i] = scans[i] != 0 && !held.contains(scans[i]);
            if (added[i]) key(scans[i], true);
        }
        for (int i = scans.length - 1; i >= 0; i--) if (added[i]) key(scans[i], false);
    }

    void text(CharSequence value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i+1 < value.length() && value.charAt(i+1) == '\n') i++;
                chord(0x1c);
            } else if (ch == '\t') chord(0x0f);
            else if (ch >= ' ') sink.send(2, ch, 0, 0);
        }
    }

    static int coordinate(float p, int local, int remote) {
        if (local <= 1 || remote <= 1) return 0;
        return Math.max(0, Math.min(remote - 1, Math.round(p * (remote - 1) / (local - 1))));
    }

    void serverPosition(int px, int py) {
        x = px;
        y = py;
    }

    void pointer(int px, int py, int state) {
        if (px != x || py != y) {
            x = px;
            y = py;
            sink.send(0, 0x800, x, y);
        }
        for (int i = 0; i < BUTTONS.length; i++) {
            int bit = 1 << i;
            if (((buttons ^ state) & bit) != 0)
                sink.send(i < 3 ? 0 : 3, BUTTONS[i] | ((state & bit) != 0 ? 0x8000 : 0), x, y);
        }
        buttons = state;
    }

    void scroll(double dx, double dy) {
        horizontal = wheel(horizontal + dx * 120, 0x400);
        vertical = wheel(vertical + dy * 120, 0x200);
    }

    private double wheel(double amount, int axis) {
        if (!Double.isFinite(amount)) return 0;
        amount = Math.max(-2400, Math.min(2400, amount));
        while (Math.abs(amount) >= 1) {
            int ticks = (int)Math.max(-120, Math.min(120, amount));
            sink.send(0, axis | (ticks & 0x1ff), x, y);
            amount -= ticks;
        }
        return amount;
    }

    void release() {
        for (int scan : held) sink.send(1, scan, 0, 0);
        held.clear();
        releasePointer();
    }

    void releasePointer() {
        pointer(x, y, 0);
        vertical = horizontal = 0;
    }
}
