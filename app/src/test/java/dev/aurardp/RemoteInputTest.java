package dev.aurardp;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class RemoteInputTest {
    record Event(int kind, int a, int b, int c) {}
    private final List<Event> events = new ArrayList<>();
    private final RemoteInput in=new RemoteInput((kind,a,b,c)->events.add(new Event(kind,a,b,c)));
    @Test public void extendedAndJisScancodes() {
        int[][] codes={{30,0x1e},{97,0x11d},{100,0x138},{103,0x148},{111,0x153},
                {125,0x15b},{85,0x29},{89,0x73},{92,0x79},{93,0x70},{94,0x7b},{124,0x7d},
                {96,0x11c},{28,0x1c},{0,0},{999,0}};
        for (int[] p : codes) assertEquals("evdev "+p[0],p[1],RemoteInput.scan(p[0]));
    }
    @Test public void shortcutsPreserveAlreadyHeldModifiers() {
        in.key(0x1d,true);
        in.chord(0x1d,0x38,0x153);
        in.key(0x1d,false);
        assertEquals(List.of(new Event(1,29,1,0), new Event(1,56,1,0), new Event(1,339,1,0),
                new Event(1,339,0,0),new Event(1,56,0,0),new Event(1,29,0,0)),events);
    }
    @Test public void repeatAndCancellationAreIdempotent() {
        in.key(30,true); in.key(30,true);
        in.release(); in.release(); in.key(30,false);
        assertEquals(List.of(new Event(1,30,1,0),new Event(1,30,1,1),new Event(1,30,0,0)),events);
    }
    @Test public void imeUsesUtf16AndSingleReturnForCrlf() {
        String text="日本語😀";
        in.text(text+"\r\n\t");
        for (int i=0;i<text.length();i++) assertEquals(new Event(2,text.charAt(i),0,0),events.get(i));
        assertEquals(9,events.size());
        assertEquals(new Event(1,28,1,0),events.get(5));
        assertEquals(new Event(1,15,0,0),events.get(8));
    }
    @Test public void buttonTransitionsAndDragCancellation() {
        in.pointer(33,44,1|2|4|8|16);
        in.pointer(34,45,31);
        in.release(); in.release();
        assertEquals(12,events.size());
        assertEquals(new Event(0,0x800,33,44),events.get(0));
        assertEquals(new Event(0,0xa000,33,44),events.get(2));
        assertEquals(new Event(3,0x8001,33,44),events.get(4));
        assertEquals(new Event(3,2,34,45),events.get(11));
    }
    @Test public void wheelSignFractionAndHorizontalAxis() {
        in.scroll(1,-1);
        assertEquals(new Event(0,0x478,0,0),events.get(0));
        assertEquals(new Event(0,0x388,0,0),events.get(1));
        for (int i=0;i<8;i++) in.scroll(0,1.0/256);
        assertEquals(5,events.size());
        assertEquals(new Event(0,0x201,0,0),events.get(4));
    }
    @Test public void coordinatesClampAndStayMonotonic() {
        for(int local : new int[]{2,321,720,1024,2560,4096}) {
            for(int remote : new int[]{900,1440,1920,3440,3840}) {
                int last=0;
                for (int i=-1;i<=local;i++) {
                    int x=RemoteInput.coordinate(i,local,remote);
                    assertTrue(x>=last && x<remote);
                    last=x;
                }
                assertEquals(remote-1,last);
            }
        }
        assertEquals(0,RemoteInput.coordinate(-1,0,0));
    }
}
