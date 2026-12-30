package dev.aurardp;

import android.view.KeyEvent;

import static android.view.KeyEvent.*;

/** Some keyboards deliver Android key codes without any Linux scan code. */
final class AndroidKeys {
    private AndroidKeys() {}
    private static final int[] LETTERS = {
        0x1e,0x30,0x2e,0x20,0x12,0x21,0x22,0x23,0x17,0x24,0x25,0x26,0x32,
        0x31,0x18,0x19,0x10,0x13,0x1f,0x14,0x16,0x2f,0x11,0x2d,0x15,0x2c
    };
    private static final int[] NUMPAD = {0x52,0x4f,0x50,0x51,0x4b,0x4c,0x4d,0x47,0x48,0x49};

    static int scan(KeyEvent event) {
        if (event.getKeyCode()==KEYCODE_META_LEFT) return 0x15b;
        if (event.getKeyCode()==KEYCODE_META_RIGHT) return 0x15c;
        int physical = RemoteInput.scan(event.getScanCode());
        if (physical != 0) return physical;
        int k = event.getKeyCode();
        if ((event.getFlags() & FLAG_SOFT_KEYBOARD) != 0 &&
                !event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()
                && event.isPrintingKey()) return 0; // use the IME's character
        if (k >= KEYCODE_A && k <= KEYCODE_Z) return LETTERS[k-KEYCODE_A];
        if (k >= KEYCODE_1 && k <= KEYCODE_9) return 2+k-KEYCODE_1;
        if (k >= KEYCODE_F1 && k <= KEYCODE_F10) return 0x3b+k-KEYCODE_F1;
        if (k >= KEYCODE_NUMPAD_0 && k <= KEYCODE_NUMPAD_9) return NUMPAD[k-KEYCODE_NUMPAD_0];
        return switch (k) {
            case KEYCODE_0 -> 0x0b;
            case KEYCODE_F11 -> 0x57;
            case KEYCODE_F12 -> 0x58;
            case KEYCODE_ENTER, KEYCODE_DPAD_CENTER -> 0x1c;
            case KEYCODE_ESCAPE -> 1;
            case KEYCODE_TAB -> 15;
            case KEYCODE_DEL -> 14;
            case KEYCODE_SPACE -> 0x39;
            case KEYCODE_CTRL_LEFT -> 0x1d;
            case KEYCODE_CTRL_RIGHT -> 0x11d;
            case KEYCODE_ALT_LEFT -> 0x38;
            case KEYCODE_ALT_RIGHT -> 0x138;
            case KEYCODE_SHIFT_LEFT -> 0x2a;
            case KEYCODE_SHIFT_RIGHT -> 0x36;
            case KEYCODE_CAPS_LOCK -> 0x3a;
            case KEYCODE_NUM_LOCK -> 0x45;
            case KEYCODE_SCROLL_LOCK -> 0x46;
            case KEYCODE_FORWARD_DEL -> 0x153;
            case KEYCODE_INSERT -> 0x152;
            case KEYCODE_MOVE_HOME -> 0x147;
            case KEYCODE_MOVE_END -> 0x14f;
            case KEYCODE_PAGE_UP -> 0x149;
            case KEYCODE_PAGE_DOWN -> 0x151;
            case KEYCODE_DPAD_UP -> 0x148;
            case KEYCODE_DPAD_DOWN -> 0x150;
            case KEYCODE_DPAD_LEFT -> 0x14b;
            case KEYCODE_DPAD_RIGHT -> 0x14d;
            case KEYCODE_MINUS -> 0x0c;
            case KEYCODE_EQUALS -> 0x0d;
            case KEYCODE_LEFT_BRACKET -> 0x1a;
            case KEYCODE_RIGHT_BRACKET -> 0x1b;
            case KEYCODE_SEMICOLON -> 0x27;
            case KEYCODE_APOSTROPHE -> 0x28;
            case KEYCODE_GRAVE, KEYCODE_ZENKAKU_HANKAKU -> 0x29;
            case KEYCODE_BACKSLASH -> 0x2b;
            case KEYCODE_COMMA -> 0x33;
            case KEYCODE_PERIOD -> 0x34;
            case KEYCODE_SLASH -> 0x35;
            case KEYCODE_HENKAN -> 0x79;
            case KEYCODE_MUHENKAN -> 0x7b;
            case KEYCODE_KATAKANA_HIRAGANA -> 0x70;
            case KEYCODE_YEN -> 0x7d;
            case KEYCODE_RO -> 0x73;
            case KEYCODE_NUMPAD_ENTER -> 0x11c;
            case KEYCODE_NUMPAD_DOT -> 0x53;
            case KEYCODE_NUMPAD_DIVIDE -> 0x135;
            case KEYCODE_NUMPAD_MULTIPLY -> 0x37;
            case KEYCODE_NUMPAD_SUBTRACT -> 0x4a;
            case KEYCODE_NUMPAD_ADD -> 0x4e;
            default -> 0;
        };
    }

    // Android may package a shortcut in a single event with modifier bits only.
    static void send(RemoteInput input, KeyEvent event, int scan) {
        send(input,event,scan,false);
    }
    static void send(RemoteInput input, KeyEvent event, int scan,boolean remapRightCtrl) {
        boolean down = event.getAction() == ACTION_DOWN;
        if (down && (event.getScanCode() == 0 || event.isMetaPressed())
                && !KeyEvent.isModifierKey(event.getKeyCode())) {
            boolean ctrl = event.isCtrlPressed() && !input.heldEither(0x1d,0x11d)
                    && !(remapRightCtrl && (event.getMetaState() & META_CTRL_RIGHT_ON)!=0);
            boolean shift = event.isShiftPressed() && !input.heldEither(0x2a,0x36);
            boolean alt = event.isAltPressed() && !input.heldEither(0x38,0x138);
            boolean meta = event.isMetaPressed() && !input.heldEither(0x15b,0x15c);
            if (ctrl || shift || alt || meta) {
                int win = (event.getMetaState() & META_META_RIGHT_ON)!=0 ? 0x15c : 0x15b;
                input.chord(ctrl ? 0x1d : 0, shift ? 0x2a : 0, alt ? 0x38 : 0, meta ? win : 0, scan);
                return;
            }
        }
        input.key(scan,down);
    }
}
