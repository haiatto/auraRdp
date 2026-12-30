package dev.aurardp;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.graphics.Canvas;
import android.graphics.Path;
import android.widget.FrameLayout;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.util.Log;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

// Separate, non-interactive layer. RDP retains the desktop geometry and input path.
@SuppressWarnings("ViewConstructor")
final class StreamView extends TextureView implements TextureView.SurfaceTextureListener {
    record Packet(byte[] data,int width,int height,boolean key,long at,MotionTiles tiles) {}
    private volatile MotionTiles pendingTiles,tiles;
    private final Path maskPath=new Path();
    private FrameLayout layer;
    FrameLayout overlay() {
        layer=new FrameLayout(getContext()) {
            @Override protected boolean drawChild(Canvas c,View v,long time) {
                if (tiles==null || !visible) return super.drawChild(c,v,time);
                int save=c.save();
                try {
                    tiles.place(c,maskPath,getWidth(),getHeight());

                    return super.drawChild(c,v,time);
                } finally { c.restoreToCount(save); }
            }
        };
        layer.addView(this);
        return layer;
    }
    private final ArrayBlockingQueue<Packet> queue=new ArrayBlockingQueue<>(6);
    private final Session session;
    private final View stop;
    private volatile int shown;
    private volatile long lastShown;
    private volatile boolean closed,visible;
    private volatile SurfaceTexture target;
    private int generation;
    private boolean needKey=true;
    private int dropped;
    private final java.util.concurrent.atomic.AtomicInteger decodedTotal=new java.util.concurrent.atomic.AtomicInteger();
    StreamView(Context context, Session session,View stop) {
        super(context);
        this.session=session;
        this.stop=stop;
        setOpaque(false);
        setAlpha(0.001f);
        setFocusable(false);
        setClickable(false);
        setSurfaceTextureListener(this);
    }
    synchronized void offer(byte[] data,int w,int h,boolean key,int sw,int sh,boolean cropped) {
        if (closed || target==null) return;
        if (queue.remainingCapacity()==0) {
            dropped+=queue.size();
            queue.clear();
            needKey=true;
        }
        if (needKey && !key) { dropped++; return; }
        needKey=false;
        queue.offer(new Packet(data,w,h,key,SystemClock.elapsedRealtime(),sw>0 ? new MotionTiles(sw,sh,data,cropped) : null));
    }
    private void reveal(boolean show) {
        if (show==visible) return;
        visible=show;
        post(()->{
            boolean active=visible && !closed;
            setAlpha(active ? 1f : 0.001f);
            if(layer!=null) layer.invalidate();
            Log.i("AuraStream",active ? (tiles==null ? "video full" : "video tiles") : "standard RDP");
            stop.setVisibility(active ? VISIBLE : GONE);
        });
    }
    private static MediaCodec open(Packet packet,Surface surface) throws Exception {
        String hw=AvcDecoders.find(packet.width,packet.height).hardware();
        if (hw.isEmpty()) throw new IllegalStateException("No hardware decoder");
        MediaCodec codec=MediaCodec.createByCodecName(hw);
        try {
            MediaFormat fmt=MediaFormat.createVideoFormat("video/avc",packet.width,packet.height);
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,1024*1024);
            if(codec.getCodecInfo().getCapabilitiesForType("video/avc")
                    .isFeatureSupported(android.media.MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))
                fmt.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
            codec.configure(fmt,surface,null,0);
            codec.start();
            Log.i("AuraStream","HW "+hw+" "+packet.width+"x"+packet.height);
            return codec;
        } catch(Exception ex) { releaseCodec(codec); throw ex; }
    }
    private static void releaseCodec(MediaCodec codec) {
        if(codec==null) return;
        try { codec.release(); }
        catch(IllegalStateException ex) { Log.w("AuraStream","Decoder already stopped"); }
    }
    private void worker(SurfaceTexture texture) {
        while(!closed && target==texture) decode(texture);
    }
    private void decode(SurfaceTexture texture) {
        Surface surface=new Surface(texture);
        MediaCodec codec=null;
        int width=0,height=0,decoded=decodedTotal.get(),submitted=decoded,lastCount=decoded,stage=20;
        long last=0,logged=0,first=0,waitingSince=-1;
        Packet retry=null;
        long slotSince=-1;
        record Output(long pts,MotionTiles region) {}
        java.util.ArrayDeque<Output> rendering=new java.util.ArrayDeque<>();
        long nextPts=0;
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        try {
            while(!closed && target==texture) {
                Packet p=retry!=null ? retry : queue.poll(codec==null ? 100 : 5,TimeUnit.MILLISECONDS);
                long now=SystemClock.elapsedRealtime();
                if(p!=null) {
                    if(codec!=null && (width!=p.width || height!=p.height || now-last>1800)) {
                        reveal(false);
                        releaseCodec(codec); codec=null; rendering.clear();
                        waitingSince=-1;
                    }
                    if(codec==null) {
                        if(!p.key) continue;
                        stage=20;
                        width=p.width; height=p.height;
                        codec=open(p,surface);
                        first=now;
                    }
                    if(p.key && now-last>300) first=now;
                    last=now;
                    stage=21;
                    int i=codec.dequeueInputBuffer(4000);
                    if(i<0) {
                        // Drain output before retrying the same access unit. A transient
                        // unavailable input buffer is common after a resolution switch.
                        retry=p;
                        if(slotSince<0) slotSince=now;
                        if(now-slotSince>220) throw new IllegalStateException("Decoder input timeout");
                    } else {
                        slotSince=-1;
                        retry=null;
                        stage=22;
                        java.nio.ByteBuffer in=codec.getInputBuffer(i);
                        int offset=p.tiles==null ? 0 : p.tiles.offset;
                        int length=p.data.length-offset;
                        if(in==null || in.capacity()<length) throw new IllegalStateException("Invalid access unit");
                        in.clear();
                        in.put(p.data,offset,length);
                        long pts=Math.max(nextPts,p.at*1000L);
                        nextPts=pts+1;
                        rendering.addLast(new Output(pts,p.tiles));
                        if(rendering.size()>32) throw new IllegalStateException("Decoder backlog");
                        codec.queueInputBuffer(i,0,length,pts,p.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                        submitted++;
                    }
                }
                if(codec==null) continue;
                stage=23;
                for(int n=0;n<8;n++) {
                    int out=codec.dequeueOutputBuffer(info,0);
                    if(out==MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    if(out>=0) {
                        // Associate the clip with the decoded access unit, even when
                        // the next crop was already queued before this output arrived.
                        while(!rendering.isEmpty() && rendering.peekFirst().pts()<info.presentationTimeUs)
                            rendering.removeFirst();
                        if(rendering.isEmpty() || rendering.peekFirst().pts()!=info.presentationTimeUs) {
                            codec.releaseOutputBuffer(out,false);
                            continue;
                        }
                        pendingTiles=rendering.removeFirst().region();
                        codec.releaseOutputBuffer(out,true);
                        decoded=decodedTotal.incrementAndGet();
                    }
                }
                boolean active=session.reportVideo(decoded,shown,0);
                boolean current=lastShown>=first && now-lastShown<1300 && (pendingTiles==null || tiles!=null);
                reveal(active && current);
                // Count only time actually waiting for a picture. A long static
                // interval or a preceding trial must never expire the next frame.
                stage=24;
                if(!active || current) waitingSince=-1;
                else if(waitingSince<0) waitingSince=now;
                else if(now-waitingSince>1250) throw new IllegalStateException("Stale preview");
                if(now-logged>=1000 && decoded!=lastCount) {
                    Log.i("AuraStream","submitted="+submitted+" decoded="+decoded+" texture="+shown+" dropped="+dropped+" active="+active);
                    lastCount=decoded; logged=now;
                }
                if(now-last>1800) { releaseCodec(codec); codec=null; rendering.clear(); reveal(false); }
            }
        } catch(Exception error) {
            if(closed || target!=texture) return;
            synchronized(this) {
                queue.clear();
                needKey=true;
            }
            String diagnostic=error instanceof MediaCodec.CodecException c ? c.getDiagnosticInfo() : error.getClass().getSimpleName();
            Log.w("AuraStream","Video stopped stage="+stage+" size="+width+"x"+height+" error="+diagnostic);
            session.reportVideo(decoded,shown,stage);
        } finally {
            if(target==texture) reveal(false);
            releaseCodec(codec);
            surface.release();
        }
    }
    @Override public synchronized void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) {
        if(closed) return;
        target=t;
        new Thread(()->worker(t),"Aura-AVC-"+(++generation)).start();
    }
    @Override public synchronized boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        target=null;
        queue.clear();
        needKey=true;
        reveal(false);
        return true;
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {
        MotionTiles update=pendingTiles;
        if(update!=tiles && (update==null || !update.same(tiles))) {
            tiles=update;
            if(layer!=null) layer.invalidate();
        }
        lastShown=SystemClock.elapsedRealtime();
        shown++;
    }
    void finish() { closed=true; queue.clear(); reveal(false); }
}
