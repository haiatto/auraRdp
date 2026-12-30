"""Offline, generated pixels only. Run after BuildStream.ps1. No screen or RDP access."""
from pathlib import Path
import ctypes as ct
import sys
import argparse
import time

deps = Path(__file__).resolve().parents[2] / ".deps"
sys.path.insert(0, str(deps / "quality-py"))
import av
import numpy as np
from PIL import Image, ImageDraw, ImageFont

lib = ct.CDLL(str(deps / "stream/AuraRegion.dll"))
ptr, uint = ct.c_void_p, ct.c_uint
lib.aura_device.argtypes = [ct.POINTER(ptr)] * 2
lib.aura_init.argtypes = [ptr] + [uint]*7
lib.aura_fixture.argtypes = [ptr,ptr,uint]
lib.aura_motion.argtypes = [ptr,ptr,ptr,uint]
lib.aura_region.argtypes = [ptr]+[uint]*6+[ptr, uint]
lib.aura_encode.argtypes = [ptr, ptr, uint, uint, ptr, uint, ct.POINTER(uint)]
lib.aura_free.argtypes = [ptr]
lib.aura_free.restype = None
W, H = 1920, 1040
FPS = 30
FONT = "C:/Windows/Fonts/msgothic.ttc"

def check(result):
    if result:
        raise RuntimeError(f"GPU status {result:#x}")

def page(w, h, offset):
    doc = Image.new("RGB", (w, h), "#142335")
    d = ImageDraw.Draw(doc)
    fonts = [ImageFont.truetype(FONT, n) for n in (15, 18, 21)]
    for y in range(0,h,28):
        i = offset+y//28
        label = f"{i:04}  文字の輪郭と細線  Windows 123  接続中の画面  {i*173:08x}  GPU 低遅延"
        d.text((6,y), label*3, font=fonts[i%3], fill="#e0fffa" if i%4 else "#51e6bf")
        d.line((0,y+25,w,y+25), "#30475d")
    return np.asarray(doc)

def run(name, flags, crop, kbps, count, case, scale, samples):
    x,y,w,h = (128,128,896,512) if case!="large" else (0,0,1664,896)
    # Repeatable scrolling with non-periodic fractional-block displacements.
    frame = np.empty((H,W,4),np.uint8)
    frame[:,:,:3] = page(W,H,61)[:,:,::-1]
    frame[:,:,3] = 255
    doc = page(w,h+count*15+64,0)
    xx, yy = np.meshgrid(np.arange(w//2),np.arange(h))
    screen = frame[y:y+h,x:x+w]
    out = ct.create_string_buffer(1024*1024)
    enc, dev = ptr(), ptr()
    check(lib.aura_device(ct.byref(enc),ct.byref(dev)))
    # Drop the extra COM reference normally transferred to WGC.
    vt = ct.cast(dev, ct.POINTER(ct.POINTER(ptr)))[0]
    ct.WINFUNCTYPE(uint,ptr)(vt[2])(dev)
    decoder = av.CodecContext.create("h264","r")
    decoder.thread_count = 1
    counts = np.zeros(((H+31)//32,(W+31)//32),np.uint32)
    kinds = np.zeros_like(counts,np.uint8)
    lengths, times, squared, text, first = [],[],[],[],[]
    try:
        ow,oh = W*scale//100,H*scale//100
        check(lib.aura_init(enc,W,H,ow,oh,FPS,kbps*(900 if flags else 1000),flags))
        for i in range(count):
            pos = i*13+(i//7)*4
            screen[:,:,:3] = doc[pos:pos+h,:,::-1]
            if case=="mixed":
                v = (np.sin(xx*.09+i*.45)+np.cos(yy*.1+i*.35))*45+128
                screen[:,w//2:,:3] = np.stack([v,255-v,127+v*.4],2)
            check(lib.aura_fixture(enc,frame.ctypes.data,frame.nbytes))
            start=time.perf_counter()
            check(lib.aura_motion(enc,None,counts.ctypes.data,counts.size))
            # Same display mask for every candidate. Keep the whole moving window.
            active=np.s_[y//32:(y+h)//32,x//32:(x+w)//32]
            kinds[active]=np.where(((counts[active]>>16)>=48) & ((counts[active]&65535)<900),2,1)
            # A 32-pixel guard, snapped out to a 128-pixel boundary.
            left,top,right,bottom=0,0,W,H
            if crop and case!="large":
                left,top,right,bottom=0,0,1152,768
            cw,ch=right-left,bottom-top
            ew,eh=cw*scale//100,ch*scale//100
            if name=="native" and cw<=ow and ch<=oh:
                ew,eh=cw,ch
            if flags:
                check(lib.aura_region(enc,left,top,cw,ch,ew,eh,kinds.ctypes.data,kinds.size))
            n=uint()
            check(lib.aura_encode(enc,None,i,int(i%(FPS*2 if flags else FPS)==0),out,len(out),ct.byref(n)))
            times.append((time.perf_counter()-start)*1000)
            lengths.append(n.value)
            decoded=decoder.decode(av.Packet(out.raw[:n.value]))
            assert len(decoded)==1 and (decoded[0].width,decoded[0].height)==(ew,eh)
            pixels=decoded[0].reformat(width=cw,height=ch,format="gray",interpolation="BILINEAR").to_ndarray()
            view = pixels[y-top:y-top+h,x-left:x-left+w]
            ref = screen[:,:,0]*.114+screen[:,:,1]*.587+screen[:,:,2]*.299
            diff=(ref-view)**2
            if samples is not None and i==count//2:
                if not samples:
                    samples["source"]=np.rint(ref[:84,:420]).astype(np.uint8)
                samples[name]=view[:84,:420].copy()
            squared.append(diff.mean())
            text.append(diff[:,:w//2].mean())
            if i%(FPS*2 if flags else FPS)==0: first.append(diff.mean())
        def psnr(v):
            return 10*np.log10(255**2/np.mean(v))
        print(f"{case:6} {name:10} {ew}x{eh} n={count} bytes={sum(lengths)} Mbps={sum(lengths)*8e-6*FPS/count:.3f} "
              f"PSNR={psnr(squared):.3f} text={psnr(text):.3f} IDR={psnr(first):.3f} ms={np.mean(times):.2f} p95={np.percentile(times,95):.2f}",flush=True)
        return sum(lengths), psnr(squared)
    finally:
        lib.aura_free(enc)

def chart(samples,results,path):
    # Test data only. Show actual decoded luma samples at 2x without smoothing.
    labels={"source":"元の文字","original":"0.1.9　全画面を 75%","compat":"新版 Windows と 0.1.9",
            "multi":"0.1.10　領域を 75%","native":"0.1.10　領域を等倍"}
    paper=Image.new("RGB",(912,128+222*len(samples)), "#101c2c")
    draw=ImageDraw.Draw(paper)
    draw.text((36,20),"日本語スクロールの復号結果",font=ImageFont.truetype(FONT,28),fill="#ffffff")
    font=ImageFont.truetype(FONT,17)
    draw.text((36,61),"同じ時刻の輝度を 2 倍で表示。数値はテスト区間全体の H.264 本体と輝度 PSNR。",font=font,fill="#bad0e2")
    for i,(mode,values) in enumerate(samples.items()):
        y=96+i*222
        draw.text((36,y),labels.get(mode,mode),font=font,fill="#7cffe2")
        if mode in results:
            n,q=results[mode]
            draw.text((876,y),f"{n:,} B     {q:.2f} dB",font=font,fill="#f4f6fa",anchor="rt")
        image=Image.fromarray(values).resize((840,168),Image.Resampling.NEAREST)
        paper.paste(image,(36,y+30))
    paper.save(path)

def switch_test():
    enc,dev=ptr(),ptr()
    check(lib.aura_device(ct.byref(enc),ct.byref(dev)))
    vt=ct.cast(dev,ct.POINTER(ct.POINTER(ptr)))[0]
    ct.WINFUNCTYPE(uint,ptr)(vt[2])(dev)
    try:
        check(lib.aura_init(enc,W,H,1440,780,30,2250000,31))
        out=ct.create_string_buffer(1024*1024)
        kinds=np.ones(((H+31)//32,(W+31)//32),np.uint8)
        src=np.zeros((H,W,4),np.uint8)
        decoder=av.CodecContext.create("h264","r")
        decoder.thread_count=1
        for i,(x,y,w,h,ew,eh) in enumerate([(640,256,640,384,640,384),(0,0,W,H,1440,780),
                                          (1536,784,384,256,288,192),(0,0,W,H,1440,780)]):
            src[:]=32
            src[y:y+h//2,x:x+w//2,:]=230
            check(lib.aura_fixture(enc,src.ctypes.data,src.nbytes))
            check(lib.aura_region(enc,x,y,w,h,ew,eh,kinds.ctypes.data,kinds.size))
            n=uint()
            check(lib.aura_encode(enc,None,i,1,out,len(out),ct.byref(n)))
            frame,=decoder.decode(av.Packet(out.raw[:n.value]))
            assert frame.key_frame and (frame.width,frame.height)==(ew,eh)
            v=frame.to_ndarray(format="gray")
            assert v[eh//4,ew//4]>200 and v[3*eh//4,3*ew//4]<60
        print("PASS crop offsets, bottom-right edge, four IDRs and resolution changes",flush=True)
    finally:
        lib.aura_free(enc)

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--frames",type=int,default=90)
    parser.add_argument("--kbps",type=int,default=2500)
    parser.add_argument("--scale",type=int,choices=[50,75,100],default=75)
    parser.add_argument("--cases",nargs="+",choices=["scroll","mixed","large"],default=["scroll","mixed","large"])
    parser.add_argument("--modes",nargs="+")
    parser.add_argument("--chart",type=Path)
    parser.add_argument("--check",action="store_true")
    args=parser.parse_args()
    modes={"original":(0,False),"mask":(1,False),"crop":(1,True),"qp":(3,True),
           "native":(31,True),"compat":(31,False),"legacy":(7,False),"sharp":(7,True),"p5":(9,True),"p5qp":(11,True),"detail":(15,True),"multi":(31,True)}
    if args.check:
        switch_test()
    for case in args.cases:
        results={}
        samples={} if case=="scroll" and args.chart else None
        for mode in args.modes or modes:
            results[mode]=run(mode,*modes[mode],args.kbps,args.frames,case,args.scale,samples)
        if samples:
            chart(samples,results,args.chart)
        if args.check:
            old,ref=results["original"]
            new,score=results["native"]
            assert new+8*args.frames <= old and score>ref, (case,old,ref,new,score)
            print(f"PASS {case} fewer bytes including crop metadata and lower mean square error")
