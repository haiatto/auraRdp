package dev.aurardp;

import android.graphics.Canvas;
import android.graphics.Path;
import java.util.Arrays;

// One bit per 32x32 source tile, row-major. Clip in desktop coordinates,
// independent of encoder resolution. Merge each contiguous row into one rect.
final class MotionTiles {
    private final int width,height,cols,rows;
    final int left,top,regionWidth,regionHeight,offset;
    final byte[] bytes;
    private static int u16(byte[] b,int i) { return (b[i]&255) | (b[i+1]&255)<<8; }
    MotionTiles(int w,int h,byte[] packet) { this(w,h,packet,false); }
    MotionTiles(int w,int h,byte[] packet,boolean cropped) {
        if(w<1 || w>8192 || h<1 || h>8192) throw new IllegalArgumentException();
        width=w; height=h;
        cols=(w+31)/32; rows=(h+31)/32;
        int n=(cols*rows+7)/8;
        int header=cropped ? 8 : 0;
        offset=n+header;
        if(packet.length<=offset) throw new IllegalArgumentException();
        left=cropped ? u16(packet,0) : 0;
        top=cropped ? u16(packet,2) : 0;
        regionWidth=cropped ? u16(packet,4) : w;
        regionHeight=cropped ? u16(packet,6) : h;
        if(regionWidth==0 || regionHeight==0 || left+regionWidth>w || top+regionHeight>h)
            throw new IllegalArgumentException();
        bytes=Arrays.copyOfRange(packet,header,offset);
    }
    boolean same(MotionTiles t) {
        return t!=null && width==t.width && height==t.height && left==t.left && top==t.top &&
                regionWidth==t.regionWidth && regionHeight==t.regionHeight && Arrays.equals(bytes,t.bytes);
    }
    boolean changed(int x,int y) {
        int i=y*cols+x;
        return (bytes[i/8] & (1<<(i%8)))!=0;
    }
    void place(Canvas c,Path p,int w,int h) {
        path(p,w,h);
        c.clipPath(p);
        c.translate((float)left*w/width,(float)top*h/height);
        c.scale((float)regionWidth/width,(float)regionHeight/height);
        c.clipRect(0,0,w,h);
    }
    void path(Path p,int w,int h) {
        p.rewind();
        float dx=(float)w/width,dy=(float)h/height;
        for(int y=0;y<rows;y++) {
            int x=0;
            while(x<cols) {
                if(!changed(x,y)) { x++; continue; }
                int start=x++;
                while(x<cols && changed(x,y)) x++;
                p.addRect(start*32*dx,y*32*dy,Math.min(width,x*32)*dx,
                        Math.min(height,(y+1)*32)*dy,Path.Direction.CW);
            }
        }
    }
}
