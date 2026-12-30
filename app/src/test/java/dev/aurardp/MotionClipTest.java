package dev.aurardp;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MotionClipTest {
    @Test public void cropOriginAndClippingSurviveNonUniformDisplayScale() {
        Bitmap target=Bitmap.createBitmap(256,192,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(target);
        c.drawColor(Color.GREEN);
        // Desktop 128x64, 4x2 tiles, second-row tiles 1 and 2 change.
        byte[] packet={32,0,32,0,64,0,32,0,0x60,0,0,1};
        MotionTiles t=new MotionTiles(128,64,packet,true);
        assertEquals(9,t.offset);
        t.place(c,new Path(),256,192);
        c.drawColor(Color.RED);
        var paint=new android.graphics.Paint();
        paint.setColor(Color.BLUE);
        c.drawRect(128,0,256,192,paint);
        for(int y=0;y<192;y++) for(int x=0;x<256;x++) {
            int expected=y<96 || x<64 || x>=192 ? Color.GREEN : x<128 ? Color.RED : Color.BLUE;
            assertEquals(expected,target.getPixel(x,y));
        }
    }

    @Test(expected=IllegalArgumentException.class) public void rejectOutOfBoundsCrop() {
        new MotionTiles(128,64,new byte[]{96,0,32,0,64,0,32,0,0x60,1},true);
    }

    @Test public void staticPixelsRemainUntouchedAtTwoTimesScale() {
        Bitmap target=Bitmap.createBitmap(134,70,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(target);
        Path path=new Path();
        // Includes an adjacent pair, a hole, a partial right and bottom edge.
        for(int bits:new int[]{0b100011,0b001010,0,0b111111}) {
            canvas.drawColor(Color.GREEN);
            MotionTiles mask=new MotionTiles(67,35,new byte[]{(byte)bits,1});
            mask.path(path,target.getWidth(),target.getHeight());
            int save=canvas.save();
            canvas.clipPath(path);
            canvas.drawColor(Color.RED);
            canvas.restoreToCount(save);
            for(int y=0;y<70;y++) for(int x=0;x<134;x++) {
                int index=3*(y/64)+x/64;
                assertEquals((bits & (1<<index))==0 ? Color.GREEN : Color.RED,target.getPixel(x,y));
            }
        }
    }
}
