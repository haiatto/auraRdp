package dev.aurardp;

import static org.junit.Assert.*;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class DesktopTest {
    private final List<String> events = new ArrayList<>();
    private DesktopView desktop() {
        var options = new Session.Options("localhost",3389,"user","",1920,1080,1,true,true);
        var v = new DesktopView(RuntimeEnvironment.getApplication(),options,
                (kind,a,b,c)->events.add(kind+" "+a+" "+b+" "+c),s->{});
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                  View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
        return v;
    }

    @Test public void launchAndValidate() {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            assertEquals(0,a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            View root=a.findViewById(android.R.id.content);
            assertNotNull(find(root,"Windows に接続"));
            assertNotNull(find(root,"文字優先  ·  AVC444"));
            assertFalse(((CheckBox)find(root,"この端末にパスワードを保存")).isChecked());
            find(root,"接続する").performClick();
            EditText host=(EditText)find(root,"192.168.1.10");
            assertNotNull(host.getError());
            EditText secret=(EditText)find(root,"Windows のパスワード（PIN は使用不可）");
            assertFalse(secret.isSaveEnabled());
            host.setText("localhost");
            EditText port=(EditText)find(root,"3389");
            port.setText("65536");
            find(root,"接続する").performClick();
            assertNotNull(port.getError());
            port.setText("3389");
            EditText account=(EditText)find(root,"ユーザー名 または ドメイン\\ユーザー名");
            account.setText("user");
            find(root,"Microsoft アカウントで接続").performClick();
            assertEquals("Microsoft アカウントのメールアドレス",account.getHint());
            find(root,"接続する").performClick();
            assertNotNull(account.getError());
            find(root,"Microsoft アカウントで接続").performClick();
            assertNull(account.getError());
        }
    }
    @Test public void gpuStreamOptInIsScopedToTheConnectionAnd32Bit() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            var gpu=(CheckBox)find(root,"GPU 映像転送（実験機能）");
            assertFalse(gpu.isChecked());
            gpu.performClick();
            assertTrue(gpu.isChecked());
            find(root,"192.168.1.10").setText("example.test");
            assertFalse(gpu.isChecked());
            gpu.performClick();
            find(root,"3389").setText("3390");
            assertFalse(gpu.isChecked());
            gpu.performClick();
            find(root,"ユーザー名 または ドメイン\\ユーザー名").setText("user");
            assertFalse(gpu.isChecked());
            gpu.performClick();
            find(root,"Microsoft アカウントで接続").performClick();
            assertFalse(gpu.isChecked());
            gpu.performClick();
            find(root,"回線に合わせる · 32 bit").performClick();
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            find(dialog.getWindow().getDecorView(),"16 bit　65,536 色").performClick();
            dialog.getButton(-1).performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(gpu.isChecked());
            assertFalse(gpu.isEnabled());
        }
    }
    private static TextView find(View v,String match) {
        if (v instanceof TextView t && (match.contentEquals(t.getText()) || match.equals(t.getHint()))) return t;
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
            var found=find(g.getChildAt(i),match);
            if (found!=null) return found;
        }
        return null;
    }

    @Test public void licensesShowProjectAndFreeRdpChanges() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            for(int i=0;i<2;i++) {
                find(root,"オープンソース ライセンス").performClick();
                var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                dialog.getListView().performItemClick(null,i,i);
                var text=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
                String message=((TextView)text.findViewById(android.R.id.message)).getText().toString();
                assertTrue(message.contains(i==0 ? "MIT License" : "Apache License"));
                assertTrue(message.contains(i==0 ? "Aura RDP contributors" : "RDPGFX"));
                text.dismiss();
            }
        }
    }

    @Test public void chooseWindowOrFixedDesktop() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            find(root,"ウィンドウに合わせる").performClick();
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            dialog.getListView().performItemClick(null,2,2);
            assertNotNull(find(root,"1920 × 1080"));
            find(root,"1920 × 1080").performClick();
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            dialog.getListView().performItemClick(null,0,0);
            assertNotNull(find(root,"ウィンドウに合わせる"));
        }
    }

    @Test public void lowBandwidthPreservesScaleAndPixelsAndCanOverrideEffects() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            find(root,"表示倍率　100%").performClick();
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            dialog.getListView().performItemClick(null,2,2);
            find(root,"回線に合わせる · 32 bit").performClick();
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            View view=dialog.getWindow().getDecorView();
            find(view,"16 bit　65,536 色").performClick();
            find(view,"通信量を節約").performClick();
            assertFalse(((CheckBox)find(view,"壁紙")).isChecked());
            find(view,"文字を滑らかに表示").performClick();
            dialog.getButton(-1).performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertNotNull(find(root,"ウィンドウに合わせる"));
            assertNotNull(find(root,"表示倍率　150%"));
            assertFalse(find(root,"従来の RDP · AVC なし").isEnabled());
            assertNotNull(find(root,"通信量を節約 · 16 bit（調整済）"));
            var prefs=controller.get().getSharedPreferences("last",0);
            assertEquals(16,prefs.getInt("effects",-1));
            assertEquals(16,prefs.getInt("depth",-1));
            assertEquals(150,prefs.getInt("dpi",-1));
        }
    }

    @Test public void saveAndSwitchWithoutCopyingThePassword() {
        var store=RuntimeEnvironment.getApplication().getSharedPreferences("connections_v1",0);
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            EditText host=(EditText)find(root,"192.168.1.10");
            EditText password=(EditText)find(root,"Windows のパスワード（PIN は使用不可）");
            find(root,"ユーザー名 または ドメイン\\ユーザー名").setText("fixture");
            host.setText("desk-one");
            password.setText("never-in-profile");
            find(root,"設定を保存").performClick();
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            dialog.getButton(-1).performClick();
            assertFalse(store.getAll().toString().contains("never-in-profile"));
            assertEquals(1,new ConnectionBook(store).profiles().size());
            host.setText("desk-two");
            find(root,"設定を保存").performClick();
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            find(dialog.getWindow().getDecorView(),"自宅の PC").setText("other");
            dialog.getButton(-1).performClick();
            find(root,"接続設定（2）").performClick();
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            find(dialog.getWindow().getDecorView(),"desk-one\ndesk-one  ·  fixture").performClick();
            assertEquals("desk-one",host.getText().toString());
            assertEquals(0,password.length());
            find(root,"PC 候補").performClick();
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertEquals(2,dialog.getListView().getCount());
            dialog.getListView().performItemClick(null,1,1);
            assertEquals("desk-two",host.getText().toString());
        }
    }

    @Test public void savedLoginIsScopedAndNeverFillsTheField() {
        var context=RuntimeEnvironment.getApplication();
        context.getSharedPreferences("last",0).edit().putString("host","desktop")
                .putString("user","fixture").commit();
        String id=PasswordStore.id("desktop",3389,"","fixture");
        context.getSharedPreferences("passwords_v1",0).edit().putString(id,"placeholder").commit();
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            var remember=(CheckBox)find(root,"保存済みのパスワードを使用");
            assertTrue(remember.isChecked());
            var secret=(EditText)find(root,"保存済み · 空欄で接続、入力で更新");
            assertEquals(0,secret.length());
            EditText host=(EditText)find(root,"192.168.1.10");
            host.setText("different");
            assertFalse(remember.isChecked());
            host.setText("desktop");
            assertTrue(remember.isChecked());
            find(root,"保存分を削除").performClick();
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(new PasswordStore(context).has(id));
            assertFalse(remember.isChecked());
        }
    }

    @Test public void fitAndTouchDrag() {
        var d=desktop();
        assertEquals(1280,d.getWidth());
        assertEquals(720,d.getHeight());
        for (int action : new int[]{0,2,1}) {
            MotionEvent e=MotionEvent.obtain(1,1+action,action,action==0 ? 0 : 1279,action==0 ? 0 : 719,0);
            d.onTouchEvent(e);
            e.recycle();
        }
        assertEquals(List.of("0 36864 0 0","0 2048 1919 1079","0 4096 1919 1079"),events);
    }

    @Test public void releaseKeysOnFocusLoss() {
        var d=desktop();
        d.dispatchKeyEvent(new KeyEvent(0,0,0,KeyEvent.KEYCODE_CTRL_RIGHT,0,0,1,97));
        d.dispatchKeyEvent(new KeyEvent(0,1,0,KeyEvent.KEYCODE_A,0,0,1,30));
        d.onWindowFocusChanged(false);
        d.onWindowFocusChanged(false);
        assertEquals(List.of("4 0 0 0","1 285 1 0","1 30 1 0","1 285 0 0","1 30 0 0"),events);
        d.dispatchKeyEvent(new KeyEvent(0,2,0,KeyEvent.KEYCODE_A,0,
                KeyEvent.META_CAPS_LOCK_ON | KeyEvent.META_NUM_LOCK_ON,1,30));
        assertEquals("4 6 0 0",events.get(5));
    }

    @Test public void batchedCapturedMousePreservesReversalAndFraction() {
        var d=desktop();
        MotionEvent e=MotionEvent.obtain(0,1,MotionEvent.ACTION_MOVE,-1200,0.4f,0);
        e.setSource(InputDevice.SOURCE_MOUSE_RELATIVE);
        e.addBatch(2,5.25f,0.4f,1,1,0);
        e.addBatch(3,0.5f,0.2f,1,1,0);
        assertEquals(2,e.getHistorySize());
        d.onCapturedPointerEvent(e);
        e.recycle();
        assertEquals(List.of("0 2048 6 541"),events);
    }

    @Test public void serverWarpDuringCaptureIsNotEchoed() {
        var d=desktop();
        d.onPointerCaptureChange(true);
        d.cursorPosition(700,375);
        var coords=new MotionEvent.PointerCoords();
        var props=new MotionEvent.PointerProperties();
        props.toolType=MotionEvent.TOOL_TYPE_MOUSE;
        var e=MotionEvent.obtain(0,1,MotionEvent.ACTION_BUTTON_PRESS,1,new MotionEvent.PointerProperties[]{props},
                new MotionEvent.PointerCoords[]{coords},0,1,1,1,1,0,InputDevice.SOURCE_MOUSE_RELATIVE,0);
        d.onCapturedPointerEvent(e);
        e.recycle();
        d.cursorPosition(4000,-1);
        d.onPointerCaptureChange(false);
        assertEquals(List.of("0 36864 700 375","0 4096 1919 0"),events);
    }

    @Test public void capturedTouchpadUsesRelativeAxes() {
        var d=desktop();
        var props=new MotionEvent.PointerProperties();
        props.toolType=MotionEvent.TOOL_TYPE_FINGER;
        var coords=new MotionEvent.PointerCoords();
        coords.x=120; coords.y=320;
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_X,-17);
        coords.setAxisValue(MotionEvent.AXIS_RELATIVE_Y,5);
        var e=MotionEvent.obtain(0,1,MotionEvent.ACTION_MOVE,1,new MotionEvent.PointerProperties[]{props},
                new MotionEvent.PointerCoords[]{coords},0,0,1,1,1,0,InputDevice.SOURCE_TOUCHPAD,0);
        d.onCapturedPointerEvent(e);
        e.recycle();
        assertEquals(List.of("0 2048 943 545"),events);
    }

    @Test public void cancellingDragKeepsKeyboardUntilWindowFocusLoss() {
        var d=desktop();
        d.dispatchKeyEvent(new KeyEvent(0,KeyEvent.KEYCODE_CTRL_LEFT));
        for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_CANCEL}) {
            var e=MotionEvent.obtain(0,1,action,0,0,0);
            d.onTouchEvent(e);
            e.recycle();
        }
        d.onPointerCaptureChange(true);
        d.onPointerCaptureChange(false);
        assertEquals(List.of("4 0 0 0","1 29 1 0","0 36864 0 0","0 4096 0 0"),events);
        d.onWindowFocusChanged(false);
        d.onWindowFocusChanged(false);
        assertEquals(5,events.size());
        assertEquals("1 29 0 0",events.get(4));
    }

    @Test public void shortcutWithoutScanCodesPreservesPhysicalRightCtrl() {
        var d=desktop();
        d.dispatchKeyEvent(new KeyEvent(0,KeyEvent.KEYCODE_CTRL_RIGHT));
        for (int action : new int[]{0,1})
            d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_C,0,
                    KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON));
        d.dispatchKeyEvent(new KeyEvent(1,KeyEvent.KEYCODE_CTRL_RIGHT));
        assertEquals(List.of("4 0 0 0","1 285 1 0","1 42 1 0","1 46 1 0","1 46 0 0",
                "1 42 0 0","1 285 0 0"),events);
    }

    @Test public void winArrowSurvivesMissingMetaKeyDownAndXrBackWithMeta() {
        var d=desktop();
        for (int action : new int[]{0,1})
            d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_DPAD_LEFT,0,
                    KeyEvent.META_META_ON,1,105));
        assertEquals(List.of("4 0 0 0","1 347 1 0","1 331 1 0","1 331 0 0","1 347 0 0"),events);
        events.clear();
        for (int action : new int[]{0,1})
            assertTrue(d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_BACK,0,
                    KeyEvent.META_META_ON,1,0)));
        assertEquals(List.of("1 347 1 0","1 331 1 0","1 331 0 0","1 347 0 0"),events);
    }

    @Test public void standaloneWinAndOptionalRightCtrl() {
        var d=desktop();
        for (int action : new int[]{0,1})
            d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_META_LEFT,0,0,1,125));
        assertEquals(List.of("4 0 0 0","1 347 1 0","1 347 0 0"),events);
        events.clear();
        d.rightCtrlAsWin=true;
        for (int action : new int[]{0,1})
            d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_CTRL_RIGHT,0,0,1,97));
        assertEquals(List.of("1 348 1 0","1 348 0 0"),events);
    }

    @Test public void winBeforeImeIsHandledOnceAndCountsOnlyWin() {
        var d=desktop();
        for (int action : new int[]{0,1})
            assertTrue(d.onKeyPreIme(KeyEvent.KEYCODE_META_LEFT,
                    new KeyEvent(0,1,action,KeyEvent.KEYCODE_META_LEFT,0,0,1,30)));
        assertEquals(List.of("4 0 0 0","1 347 1 0","1 347 0 0"),events);
        d.dispatchKeyEvent(new KeyEvent(0,KeyEvent.KEYCODE_A));
        assertEquals(1,d.winDown);
        assertEquals(1,d.winUp);
    }

    @Test public void physicalRightWinPassesThroughOnce() {
        var d=desktop();
        d.dispatchKeyEvent(new KeyEvent(0,0,0,KeyEvent.KEYCODE_META_RIGHT,0,0,1,126));
        for (int action : new int[]{0,1})
            d.dispatchKeyEvent(new KeyEvent(0,1,action,KeyEvent.KEYCODE_DPAD_RIGHT,0,
                    KeyEvent.META_META_ON,1,106));
        d.dispatchKeyEvent(new KeyEvent(0,2,1,KeyEvent.KEYCODE_META_RIGHT,0,0,1,126));
        assertEquals(List.of("4 0 0 0","1 348 1 0","1 333 1 0","1 333 0 0","1 348 0 0"),events);
    }

    @Test public void capturedClickOnTopHandleStaysLocal() {
        var d=desktop();
        d.onPointerCaptureChange(true);
        d.cursorPosition(960,12);
        d.menuHandle=new View(d.getContext());
        d.menuHandle.layout(592,0,688,24);
        d.menuHandle.setOnClickListener(v->v.setVisibility(View.GONE));
        var e=MotionEvent.obtain(0,1,MotionEvent.ACTION_DOWN,1,
                new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()},
                new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()},0,1,1,1,1,0,
                InputDevice.SOURCE_MOUSE_RELATIVE,0);
        d.onCapturedPointerEvent(e);
        e.recycle();
        assertEquals(View.GONE,d.menuHandle.getVisibility());
        assertTrue(events.isEmpty());
    }

    @Test public void fallbackKeysAndPhysicalPriority() {
        assertEquals(0x79,AndroidKeys.scan(new KeyEvent(0,KeyEvent.KEYCODE_HENKAN)));
        assertEquals(0x7b,AndroidKeys.scan(new KeyEvent(0,KeyEvent.KEYCODE_MUHENKAN)));
        assertEquals(0x58,AndroidKeys.scan(new KeyEvent(0,KeyEvent.KEYCODE_F12)));
        assertEquals(0x11c,AndroidKeys.scan(new KeyEvent(0,KeyEvent.KEYCODE_NUMPAD_ENTER)));
        assertEquals(0x0b,AndroidKeys.scan(new KeyEvent(0,KeyEvent.KEYCODE_0)));
        assertEquals(0x15,AndroidKeys.scan(new KeyEvent(0,0,0,KeyEvent.KEYCODE_Z,0,0,1,21)));
    }

    @Test public void rightClickAndPrecisionWheel() {
        var d=desktop();
        MotionEvent.PointerProperties props=new MotionEvent.PointerProperties();
        props.toolType=MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coords=new MotionEvent.PointerCoords();
        coords.x=640; coords.y=360;
        for (int action : new int[]{MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE,
                                   MotionEvent.ACTION_SCROLL}) {
            coords.setAxisValue(MotionEvent.AXIS_VSCROLL,-0.5f);
            coords.setAxisValue(MotionEvent.AXIS_HSCROLL,0.25f);
            MotionEvent e=MotionEvent.obtain(0,0,action,1,new MotionEvent.PointerProperties[]{props},
                    new MotionEvent.PointerCoords[]{coords},0,action==MotionEvent.ACTION_BUTTON_PRESS ? 2 : 0,
                    1,1,1,0,InputDevice.SOURCE_MOUSE,0);
            d.onGenericMotionEvent(e);
            e.recycle();
        }
        assertEquals(List.of("0 2048 960 540","0 40960 960 540","0 8192 960 540",
                "0 1054 960 540","0 964 960 540"),events);
    }

    @Test public void resizeToUltrawideKeepsAspectRatio() {
        var d=desktop();
        d.size(3440,1440);
        d.measure(View.MeasureSpec.makeMeasureSpec(1720,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(900,View.MeasureSpec.EXACTLY));
        assertEquals(1720,d.getMeasuredWidth());
        assertEquals(720,d.getMeasuredHeight());
    }

    @Test @Config(qualifiers="w1280dp-h800dp-land-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void renderHomeSpaceLogin() throws Exception {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            View root=controller.get().findViewById(android.R.id.content);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                         View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            root.layout(0,0,1280,800);
            assertTrue(find(root,"接続する").getWidth()>300);
            var image=android.graphics.Bitmap.createBitmap(1280,800,android.graphics.Bitmap.Config.ARGB_8888);
            root.draw(new android.graphics.Canvas(image));
            try(var out=new java.io.FileOutputStream("build/login-test.png")) {
                assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));
            }
        }
    }
}
