package dev.aurardp;

import org.junit.Test;
import static org.junit.Assert.*;

public class MotionTilesTest {
    @Test public void onlyMaskedTilesUseVideo() {
        // 3x3 grid, partial last row and column, with payload following.
        MotionTiles t=new MotionTiles(65,70,new byte[]{(byte)0x88,1,9});
        assertEquals(2,t.bytes.length);
        for(int y=0;y<3;y++) for(int x=0;x<3;x++)
            assertEquals(y==1 && x==0 || y==2 && x>=1,t.changed(x,y));
        assertTrue(t.same(new MotionTiles(65,70,new byte[]{(byte)0x88,1,0})));
        assertFalse(t.same(new MotionTiles(65,70,new byte[]{(byte)0x88,0,0})));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectMissingPayload() {
        new MotionTiles(1920,1040,new byte[248]);
    }
}
