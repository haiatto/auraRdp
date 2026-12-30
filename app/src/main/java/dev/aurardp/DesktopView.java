package dev.aurardp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

// Constructed with a live session, never inflated from XML.
@android.annotation.SuppressLint("ViewConstructor")
final class DesktopView extends SurfaceView implements SurfaceHolder.Callback {
    final RemoteInput input;
    private final java.util.function.Consumer<android.view.Surface> display;
    private int remoteWidth, remoteHeight;
    private float px, py;
    private int finger = -1;
    private BitmapDrawable localCursor;
    private int hotX, hotY;
    private boolean invisibleCursor, captured;
    private final Bitmap arrow;
    Runnable captureChanged, toggleTools;
    android.view.View menuHandle;
    boolean rightCtrlAsWin;
    int winDown,winUp;

    static boolean windowsKey(int code) {
        return code==KeyEvent.KEYCODE_META_LEFT || code==KeyEvent.KEYCODE_META_RIGHT;
    }

    @Override public boolean onKeyPreIme(int code, KeyEvent event) {
        if (windowsKey(code)) return dispatchKeyEvent(event);
        return super.onKeyPreIme(code,event);
    }
    private boolean syncNeeded = true;

    DesktopView(Context context, Session.Options options, RemoteInput.Sink sink,
                java.util.function.Consumer<android.view.Surface> display) {
        super(context);
        this.display = display;
        input = new RemoteInput(sink);
        setFocusableInTouchMode(true);
        setFocusable(true);
        setKeepScreenOn(true);
        setContentDescription("Windows デスクトップ");
        getHolder().addCallback(this);
        arrow = Bitmap.createBitmap(30, 36, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path p = new Path();
        p.moveTo(2,2); p.lineTo(3,29); p.lineTo(10,22); p.lineTo(16,34);
        p.lineTo(21,31); p.lineTo(15,20); p.lineTo(25,20); p.close();
        paint.setColor(Color.BLACK);
        paint.setStrokeWidth(3);
        paint.setStyle(Paint.Style.STROKE);
        Canvas canvas = new Canvas(arrow);
        canvas.drawPath(p, paint);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(p, paint);
        size(options.w(), options.h());
        cursor(null, 0, 0, 0);
    }

    void size(int w, int h) {
        if (w <= 0 || h <= 0 || (w == remoteWidth && h == remoteHeight)) return;
        remoteWidth = w;
        remoteHeight = h;
        px = w/2f; py = h/2f;
        getHolder().setFixedSize(w, h);
        updateOverlay();
        requestLayout();
    }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);
        updateOverlay();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        float scale = Math.min(w/(float)remoteWidth, h/(float)remoteHeight);
        setMeasuredDimension(Math.round(remoteWidth*scale), Math.round(remoteHeight*scale));
    }
    @Override public void surfaceCreated(SurfaceHolder h) { display.accept(h.getSurface()); }
    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int y) {
        display.accept(h.getSurface());
    }
    @Override public void surfaceDestroyed(SurfaceHolder h) { releaseAll(); display.accept(null); }

    void cursor(int[] pixels, int w, int hx, int hy) {
        if (localCursor != null) getOverlay().remove(localCursor);
        Bitmap bitmap = arrow;
        invisibleCursor = w == -1;
        if (pixels != null && w > 0 && pixels.length >= w) {
            bitmap = Bitmap.createBitmap(pixels,w,pixels.length/w,Bitmap.Config.ARGB_8888);
        }
        hotX = Math.max(0, Math.min(hx, bitmap.getWidth()-1));
        hotY = Math.max(0, Math.min(hy, bitmap.getHeight()-1));
        localCursor = new BitmapDrawable(getResources(), bitmap);
        setPointerIcon(invisibleCursor ? PointerIcon.getSystemIcon(getContext(),PointerIcon.TYPE_NULL) :
            pixels == null ? PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_ARROW) :
                PointerIcon.create(bitmap,hotX,hotY));
        updateOverlay();
    }
    void cursorPosition(int x, int y) {
        // The system pointer belongs to Android outside capture. Never echo a warp.
        if (!captured) return;
        px = Math.max(0,Math.min(remoteWidth-1,x));
        py = Math.max(0,Math.min(remoteHeight-1,y));
        input.serverPosition((int)px,(int)py);
        updateOverlay();
    }
    private void updateOverlay() {
        if (localCursor == null) return;
        if (!captured || invisibleCursor) {
            getOverlay().remove(localCursor);
            return;
        }
        int x = Math.round(px * getWidth()/remoteWidth) - hotX;
        int y = Math.round(py * getHeight()/remoteHeight) - hotY;
        localCursor.setBounds(x,y,x+localCursor.getBitmap().getWidth(),y+localCursor.getBitmap().getHeight());
        getOverlay().add(localCursor);
    }
    @Override public void onPointerCaptureChange(boolean hasCapture) {
        super.onPointerCaptureChange(hasCapture);
        captured = hasCapture;
        finger = -1;
        input.releasePointer();
        updateOverlay();
        if (captureChanged != null) captureChanged.run();
    }
    void releaseAll() {
        finger = -1;
        syncNeeded = true;
        input.release();
        if (hasPointerCapture()) releasePointerCapture();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) releaseAll();
    }
    @Override protected void onFocusChanged(boolean gain, int direction, android.graphics.Rect rect) {
        super.onFocusChanged(gain, direction, rect);
        if (!gain && input != null) releaseAll();
    }

    @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) {
        if (event.isMetaPressed() && event.getAction()==KeyEvent.ACTION_DOWN &&
                !KeyEvent.isModifierKey(event.getKeyCode())) {
            int scan=AndroidKeys.scan(event);
            if (scan!=0) {
                input.chord((event.getMetaState() & KeyEvent.META_META_RIGHT_ON)!=0 ? 0x15c : 0x15b,
                        event.isCtrlPressed() ? 0x1d : 0, event.isShiftPressed() ? 0x2a : 0,
                        event.isAltPressed() ? 0x38 : 0, scan);
                return true;
            }
        }
        return super.dispatchKeyShortcutEvent(event);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (windowsKey(code)) {
            if (event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) winDown++;
            else if (event.getAction()==KeyEvent.ACTION_UP) winUp++;
        }
        if (code==KeyEvent.KEYCODE_BACK && event.isMetaPressed()) {
            AndroidKeys.send(input,event,0x14b);
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME ||
            code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN ||
            code == KeyEvent.KEYCODE_VOLUME_MUTE || code == KeyEvent.KEYCODE_POWER)
            return super.dispatchKeyEvent(event);
        if (code == KeyEvent.KEYCODE_F && event.isCtrlPressed() && event.isAltPressed() && toggleTools != null) {
            if (event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) {
                releaseAll();
                toggleTools.run();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_ESCAPE && hasPointerCapture()) {
            releaseAll();
            return true;
        }
        int scan = AndroidKeys.scan(event);
        if (rightCtrlAsWin && scan==0x11d) scan=0x15c;
        if (event.getAction() == KeyEvent.ACTION_MULTIPLE && event.getCharacters() != null) {
            input.text(event.getCharacters());
            return true;
        }
        if (scan != 0) {
            if (syncNeeded && event.getAction()==KeyEvent.ACTION_DOWN
                    && code!=KeyEvent.KEYCODE_CAPS_LOCK && code!=KeyEvent.KEYCODE_NUM_LOCK
                    && code!=KeyEvent.KEYCODE_SCROLL_LOCK) {
                input.focus(event.isScrollLockOn(),event.isNumLockOn(),event.isCapsLockOn());
                syncNeeded=false;
            }
            AndroidKeys.send(input,event,scan,rightCtrlAsWin);
            return true;
        }
        int unicode = event.getUnicodeChar();
        if (unicode >= 32 && Character.isValidCodePoint(unicode)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) input.text(Character.toString(unicode));
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onCapturedPointerEvent(MotionEvent event) { return mouse(event, true); }
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return mouse(event, false);
        return super.onGenericMotionEvent(event);
    }
    @Override public boolean onHoverEvent(MotionEvent event) { return mouse(event, false); }
    private void moveBy(float dx, float dy) {
        px = Math.max(0, Math.min(remoteWidth-1, px+dx));
        py = Math.max(0, Math.min(remoteHeight-1, py+dy));
    }
    private boolean mouse(MotionEvent e, boolean relative) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) { input.releasePointer(); return true; }
        if (action == MotionEvent.ACTION_HOVER_EXIT) return true;
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS) requestFocus();
        if (relative) {
            if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE) {
                boolean pad = e.isFromSource(InputDevice.SOURCE_TOUCHPAD);
                int xAxis = pad ? MotionEvent.AXIS_RELATIVE_X : MotionEvent.AXIS_X;
                int yAxis = pad ? MotionEvent.AXIS_RELATIVE_Y : MotionEvent.AXIS_Y;
                // Clamp each sample separately so reversals at a screen edge aren't lost.
                for (int i = 0; i < e.getHistorySize(); ++i)
                    moveBy(e.getHistoricalAxisValue(xAxis,i), e.getHistoricalAxisValue(yAxis,i));
                moveBy(e.getAxisValue(xAxis), e.getAxisValue(yAxis));
                updateOverlay();
            }
        } else {
            px = RemoteInput.coordinate(e.getX(), getWidth(), remoteWidth);
            py = RemoteInput.coordinate(e.getY(), getHeight(), remoteHeight);
        }
        if (relative && menuHandle!=null && menuHandle.getVisibility()==VISIBLE &&
                (action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_BUTTON_PRESS) &&
                (e.getButtonState() & MotionEvent.BUTTON_PRIMARY)!=0) {
            float x=getLeft()+px*getWidth()/remoteWidth, y=getTop()+py*getHeight()/remoteHeight;
            if (x>=menuHandle.getLeft() && x<menuHandle.getRight() &&
                    y>=menuHandle.getTop() && y<menuHandle.getBottom()) {
                menuHandle.performClick();
                return true;
            }
        }
        input.pointer(Math.round(px), Math.round(py), e.getButtonState());
        if (action == MotionEvent.ACTION_SCROLL)
            input.scroll(e.getAxisValue(MotionEvent.AXIS_HSCROLL), e.getAxisValue(MotionEvent.AXIS_VSCROLL));
        return true;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE) || e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
            return mouse(e, false);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            finger = -1;
            input.releasePointer();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            requestFocus();
            finger = e.getPointerId(0);
        }
        int i = e.findPointerIndex(finger);
        if (i < 0) return true;
        px = RemoteInput.coordinate(e.getX(i), getWidth(), remoteWidth);
        py = RemoteInput.coordinate(e.getY(i), getHeight(), remoteHeight);
        boolean up = action == MotionEvent.ACTION_UP ||
                (action == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == i);
        input.pointer((int)px, (int)py, up ? 0 : 1);
        if (up) { finger = -1; performClick(); }
        return true;
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
