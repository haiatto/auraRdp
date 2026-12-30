package dev.aurardp;

import org.junit.Test;
import static org.junit.Assert.*;

public class SessionMetricsTest {
    @Test public void sessionBaselineExcludesEarlierConnections() {
        var start=new SessionTraffic(9_000_000_000L,7_000_000_000L);
        var end=new SessionTraffic(9_053_080_907L,7_000_607_134L);
        var used=end.since(start);
        assertEquals("53.69 MB",used.total());
        assertEquals(53_080_907L,used.rx());
        assertEquals(607_134L,used.tx());
        assertEquals("0 B",end.since(end).total());
        assertEquals("5.00 GB",SessionTraffic.bytes(5_000_000_000L));
    }
    @Test public void unavailableOrResetCountersAreNotZeroUsage() {
        var start=new SessionTraffic(99,21);
        assertNull(new SessionTraffic(98,100).since(start));
        assertNull(start.since(new SessionTraffic(-1,-1)));
        assertNull(new SessionTraffic(120,-1).since(start));
    }
    @Test public void viewportMatchesPixelsAndHandlesSmallOrLargeSizes() {
        assertEquals(new WindowSize(2560,1440),WindowSize.fit(2560,1440));
        assertEquals(new WindowSize(1920,1440),WindowSize.fit(1920,1440));
        assertNull(WindowSize.fit(0,900));
        assertEquals(new WindowSize(1280,720),WindowSize.fit(1280,720));
        assertEquals(new WindowSize(1282,722),WindowSize.fit(1281,721));
        assertEquals(new WindowSize(400,300),WindowSize.fit(400,300));
        assertEquals(new WindowSize(320,240),WindowSize.fit(160,120));
        assertEquals(new WindowSize(3840,2160),WindowSize.fit(7680,4320));
        assertEquals(new WindowSize(2160,3840),WindowSize.fit(4320,7680));
        assertEquals(new WindowSize(3440,1440),WindowSize.fit(3440,1440));
    }
}
