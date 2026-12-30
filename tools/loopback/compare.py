"""Loopback only. Count encrypted RDP stream bytes, never retain any packet data."""
import os
from pathlib import Path
import socket
import subprocess as sp
import sys
import threading
import time
import re

port, client, adb_win, serial = sys.argv[1:]
root=Path(__file__).resolve().parent
def wsl(path, opt):
    return sp.check_output(["wslpath",opt,str(path)],text=True).strip()
listener=socket.socket()
listener.bind(("127.0.0.1",0))
listener.listen(1)
listener.settimeout(28)
relayport=listener.getsockname()[1]
counts=[0,0]
def pipe(src,dst,idx):
    try:
        while True:
            block=src.recv(65536)
            if not block: break
            counts[idx]+=len(block)
            dst.sendall(block)
    except OSError:
        pass
    finally:
        try: dst.shutdown(socket.SHUT_WR)
        except OSError: pass

def serve():
    with listener:
        conn,_=listener.accept()
        with conn,socket.create_connection(("127.0.0.1",int(port))) as server:
            tx=threading.Thread(target=pipe,args=(conn,server,1),daemon=True)
            tx.start()
            pipe(server,conn,0)
            tx.join(timeout=1)

t=threading.Thread(target=serve,daemon=True)
t.start()
token=Path('secret').read_text()
remote=None
if client=='windows':
    cmd=['powershell.exe','-NoProfile','-STA','-WindowStyle','Hidden','-File',
         wsl(root/'microsoft.ps1','-w'),str(relayport)]
elif client=='aura':
    adb=[wsl(adb_win,'-u'),'-s',serial]
    remote=sp.check_output(adb+['reverse','tcp:0','tcp:'+str(relayport)],text=True).strip()
    assert remote.isdigit()
    cmd=adb+['shell','am','instrument','-w','-e','testport',remote,
          '-e','testfp',Path('fingerprint').read_text().strip(),'-e','testtoken',token,
          '-e','compare','true','dev.aurardp.test/dev.aurardp.DecoderProbe']
else: raise ValueError(client)
try:
    p=sp.Popen(cmd,stdin=sp.PIPE,stdout=sp.PIPE,stderr=sp.STDOUT)
    if client=='windows': p.stdin.write((token+'\n').encode())
    p.stdin.close()
    deadline=time.monotonic()+32
    start=end=None
    with open('server.log',errors='replace') as log:
        while p.poll() is None:
            if time.monotonic()>deadline:
                p.terminate()
                break
            for line in log:
                if "AURA_BEGIN" in line: start=counts.copy()
                if "AURA_END" in line and end is None:
                    time.sleep(.35)
                    end=counts.copy()
            time.sleep(.005)
    output=p.stdout.read().decode(errors="replace").replace(token,'[fixture]')
    print(output[-1350:])
    text=Path("server.log").read_text(errors='replace')
    frames=re.findall(r'AVC frame (\d+) codec=(\d+) result=0',text)
    acks=re.findall(r'AURA_ACK (\d+) (\d+)',text)
    print("ack depth",set(re.findall('depth=(\\d+)',text)))
    print(client,"rx,tx",counts,"begin",start,"end",end,"frames",len(frames),
          "acks",len(acks),acks[-1:],"version",re.findall('AURA_VERSION (\\w+)',text))
    wanted=[(str(i),'11') for i in range(1,61)]
    if (frames!=wanted or not start or not end or p.returncode!=0 or
            'AURA_VERSION a0400' not in text or '1920x1080x32' not in text or
            acks!=[(str(i),str(i)) for i in range(1,61)] or
            (client=='aura' and ('PASS comparison 60/60 AVC420 HW' not in output or
                                 'rendered=60 colorChanges=60' not in output))):
        for line in text.splitlines()[-12:]:
            print(line[:155])
        sys.exit(1)
    if end[0] <= start[0]: raise SystemExit("no traffic measured")
    print('RESULT',client,"codec",set(x[1] for x in frames),"rx",end[0]-start[0],"tx",end[1]-start[1],
          "total",sum(end)-sum(start))
finally:
    if remote: sp.run(adb+['reverse','--remove','tcp:'+remote],check=True)
