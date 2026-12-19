"""One authenticated ADB transport. No local listener, pairing prompts or user commands."""
import re, socket, struct, subprocess, sys, time

SERVICE = 'dev.ffalcon.home.probe/.HomeService'
CHECK = 'am get-current-user; getprop ro.build.version.incremental'
FOCUS = 'dumpsys window windows | grep mCurrentFocus | grep -Fq " u0 com.tcl.cyberui/com.tcl.cyberui.MainActivity}"'
START = ('am start --user 0 -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER '
         '-n dev.ffalcon.home.probe/.MainActivity')
EVENTS = 'localabstract:dev.ffalcon.home.probe.events'
KEY = '/etc/tv-home-assist/adbkey'

class Transport:
    def __init__(self, sock):
        self.sock = sock
        self.seq = 0
        self.watching = False
        sock.setsockopt(socket.IPPROTO_TCP,socket.TCP_NODELAY,1)
        sock.setsockopt(socket.SOL_SOCKET,socket.SO_KEEPALIVE,1)
        for opt,n in [(socket.TCP_KEEPIDLE,35),(socket.TCP_KEEPINTVL,8),(socket.TCP_KEEPCNT,3)]:
            sock.setsockopt(socket.IPPROTO_TCP,opt,n)
        self.send(b'CNXN',0x01000000,4096,b'host::\0')
        cmd,a,b,data = self.recv()
        if (cmd,a,len(data)) != (b'AUTH',1,20):
            raise ConnectionError()
        sig = subprocess.run(['/usr/bin/openssl','pkeyutl','-sign','-inkey',KEY,
                              '-pkeyopt','digest:sha1'],input=data,stdout=subprocess.PIPE,
                             stderr=subprocess.DEVNULL,check=True,timeout=3).stdout
        self.send(b'AUTH',2,0,sig)
        if self.recv()[0] != b'CNXN':
            raise PermissionError()
    def send(self,cmd,a,b,data=b''):
        magic = 0xffffffff ^ int.from_bytes(cmd,'little')
        self.sock.sendall(struct.pack('<4s5I',cmd,a,b,len(data),sum(data),magic)+data)
    def read(self,n):
        buf=bytearray()
        while len(buf)<n:
            part=self.sock.recv(n-len(buf))
            if not part: raise ConnectionError()
            buf.extend(part)
        return bytes(buf)
    def recv(self):
        cmd,a,b,n,checksum,magic=struct.unpack('<4s5I',self.read(24))
        if n>4096 or magic != 0xffffffff ^ int.from_bytes(cmd,'little'):
            raise ValueError()
        data=self.read(n)
        if sum(data)!=checksum: raise ValueError()
        return cmd,a,b,data
    def shell(self,command,stream=False):
        self.seq+=1
        local=self.seq
        self.sock.settimeout(4)
        self.send(b'OPEN',local,0,(b'' if stream else b'shell:')+command.encode()+b'\0')
        while True:
            cmd,a,b,data=self.recv()
            if b!=local:
                if cmd==b"CLSE" and b<=self.seq and (b!=2 or not self.watching): continue
                # Ignore simultaneous notifications while checking a request.
                if b==2 and cmd==b'WRTE':
                    self.send(b'OKAY',b,a)
                    continue
                raise ConnectionError()
            if cmd==b'OKAY':
                if stream:
                    self.watching = True
                    print('watching',flush=True)
                    self.sock.settimeout(None)
            elif cmd==b'WRTE':
                self.send(b'OKAY',b,a)
                yield data
                if stream: self.sock.settimeout(None)
            elif cmd==b'CLSE':
                self.send(b'CLSE',b,a)
                return
            else: raise ConnectionError()
    def run(self,command):
        return b''.join(self.shell(command)).strip().splitlines()

def watch(adb,probe=False):
    if adb.run(CHECK)!=[b'0',b'TVOS-04.16.031.01.12']:
        raise ValueError()
    if probe:
        print('authorized, user and firmware match')
        print('bound',any(b'bound=true' in line for line in adb.run('dumpsys activity service '+SERVICE)))
        print('focus gate',adb.run('if '+FOCUS+'; then echo stock; else echo skipped; fi')==[b'skipped'])
        return
    tail=b''
    last=time.monotonic()
    for part in adb.shell(EVENTS,True):
        lines=(tail+part).split(b'\n')
        tail=lines.pop()[-128:]
        for line in lines:
            if line.strip()==b'ready':
                print('subscribed',flush=True)
                continue
            match=re.fullmatch(rb'request=home event=([0-9]{1,18})',line.strip())
            now=time.monotonic()
            if not match or now-last<0.8: continue
            last=now
            event=match[1].decode()
            guard='dumpsys activity service '+SERVICE+' assist | grep -Eq "^ *assist='+event+'$"'
            command='if '+guard+' && '+FOCUS+'; then '+START+'; else echo skipped; fi'
            result=adb.run(command)
            print('skipped' if result==[b'skipped'] else 'attempted',int((time.monotonic()-now)*1000),flush=True)
    raise ConnectionError()

if __name__=='__main__':
    from pathlib import Path
    from ipaddress import IPv4Address
    tv = IPv4Address(Path('/etc/tv-home-assist/tv.ip').read_text().strip())
    if not (tv.packed[0] == 10 or tv.packed[:2] == bytes([192,168]) or
            (tv.packed[0] == 172 and 16 <= tv.packed[1] <= 31)):
        raise SystemExit('LAN IPv4 required')
    if sys.argv[1:] not in ([], ['--probe']):
        raise SystemExit('usage: tv_home_assist.py [--probe]')
    delay=2
    probe=sys.argv[1:]==['--probe']
    while True:
        start=time.monotonic()
        try:
            with socket.create_connection((str(tv),5555),4) as conn:
                watch(Transport(conn),probe)
                if probe: break
        except Exception as exc:
            print('disconnected',type(exc).__name__,flush=True)
            if probe: raise SystemExit(1)
        if time.monotonic()-start>90: delay=2
        time.sleep(delay)
        delay=min(delay*2,120)
