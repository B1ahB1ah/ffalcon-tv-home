"""Single TV HTTPS facade for the loopback v2 bridge. Python >=3.10."""
import hmac, re
import http.client
import json
import os
import ssl
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import quote

from ipaddress import IPv4Address

ROOT = Path('/etc/tv-home-bff')

def lan(name):
    addr = IPv4Address((ROOT/name).read_text().strip())
    if addr.packed[0] != 10 and addr.packed[:2] != bytes([192,168]) and not (
        addr.packed[0] == 172 and 16 <= addr.packed[1] <= 31):
        raise ValueError('LAN IPv4 required')
    return str(addr)

TTL = 900
CLOCK = time.monotonic


COMMANDS = {
    'ac_on':('ac','on',True),'ac_off':('ac','on',False),
    'ac_up':('ac','target',1),'ac_down':('ac','target',-1),
    'ac_cool':('ac','mode',2),'ac_dry':('ac','mode',3),'ac_air':('ac','mode',4),'ac_heat':('ac','mode',5),
    'fan_on':('fan','on',True),'fan_off':('fan','on',False),
    **{'fan_'+str(i):('fan','level',i) for i in range(1,5)},
    **{'fan_'+axis+suffix:('fan',axis,flag) for axis in ('horizontal','vertical')
       for suffix,flag in [('_on',True),('_off',False)]},
    'cancel':('cooker','cancel',None)
}


class Error(Exception):
    def __init__(self, status, code):
        self.status, self.code = status, code


def upstream(method, path, data=None):
    conn = http.client.HTTPConnection('127.0.0.1', 8788, timeout=39 if path=='/appliance' else 14 if data else 1)
    try:
        body = json.dumps(data) if data else None
        headers = {'X-Cloud-Action': 'light-control', 'Content-Type': 'application/json'} if data else {}
        if path=='/appliance':
            headers['X-Appliance-Key']=(ROOT/'appliance.key').read_bytes().strip()
        conn.request(method, path, body, headers)
        response = conn.getresponse()
        if path=='/appliance' and response.status==409:
            raise Error(409,'unsafe_state')
        if response.status != 200:
            raise Error(503 if response.status == 503 else 502, 'bridge_error')
        result = json.loads(response.read(8193))
        if type(result) is not dict:
            raise ValueError()
        return result
    except TimeoutError:
        raise Error(504, 'bridge_timeout')
    except (ValueError, OSError, http.client.HTTPException):
        raise Error(502, 'bridge_unreachable')
    finally:
        conn.close()


def appliances(raw):
    clean = {}
    ranges = {'ac':dict(mode=(2,5),target=(16,31),temperature=(-50,150)),
              'fan':dict(level=(1,4),temperature=(0,45),humidity=(0,100)),
              'cooker':dict(status=(1,10))}
    for name, fields in ranges.items():
        src = raw.get(name) if isinstance(raw,dict) else None
        if not isinstance(src,dict) or type(src.get('online')) is not bool:
            continue
        out = clean[name] = {'online':src['online']}
        if not src['online']:
            continue
        if name in ('ac','fan') and type(src.get('on')) is bool:
            out['on'] = src['on']
        for flag in ('horizontal','vertical') if name=='fan' else ('remote',) if name=='cooker' else ():
            if type(src.get(flag)) is bool:out[flag]=src[flag]
        if name=='cooker':
            out['safe']=out.get('remote') is True and all(type(src.get(k)) is int and src[k]==v
                for k,v in dict(status=1,fault=0,pan=0,pressure=0).items())
        for k,(lo,hi) in fields.items():
            val = src.get(k)
            if k in ('status','mode','level') and type(val) is not int:
                continue
            if type(val) in (int,float) and lo<=val<=hi and not (k=='status' and val in (5,6)):
                out[k] = round(val,1)
    return clean


class Home:
    def __init__(self, config, call=upstream):
        self.call = call
        self.ids = {k: v['bridgeId'] for k, v in config['devices'].items()
                    if v['actions'] == {'on': [False, True]}}
        if any(not re.fullmatch(r'[A-Za-z0-9_-]{1,64}', key) for key in self.ids.values()):
            raise ValueError('configure bridge aliases first')
        self.scenes = config['scenes']
        if (len(set(self.ids.values())) != len(config['devices']) or not self.ids or
                any(s.keys() != self.ids.keys() or any(type(v) is not bool for v in s.values())
                    for s in self.scenes.values())):
            raise ValueError('invalid mapping')
        self.lock = threading.Lock()
        self.snapshot = {}
        self.expiry = self.retry = self.next_write = 0
        self.delay = 1
        self.last = None
        self.cached = None
        self.cache_until = 0

    def path(self, key):
        return '/device/' + quote(self.ids[key], safe='')

    def read(self, key):
        on = self.call('GET', self.path(key)).get('on')
        if type(on) is not bool:
            raise Error(502, 'invalid_state')
        return on

    def read_all(self):
        values = {k:self.read(k) for k in self.ids}
        self.last = int(time.time())
        return values

    def environment(self):
        env = dict(air_pm25=None, air_co2=None, living_temp=None, living_humidity=None)
        try:
            raw = self.call('GET', '/environment')
        except Error:
            return env, {}
        for k,lo in [('living_temp', -30), ('living_humidity', 0)]:
            value = raw.get(k)
            if type(value) in (int,float) and lo <= value <= 100:
                env[k] = value
        return env, appliances(raw.get("appliances"))

    def state(self):
        # Collapse simultaneous UI reads only. Writes always use a new bridge read.
        if self.cached is None or CLOCK() >= self.cache_until:
            self.cached = self.read_all()
            self.env, self.apps = self.environment()
            self.cache_until = CLOCK() + 0.5
        return dict(devices=[dict(id=k, on=v, brightness=None) for k,v in self.cached.items()],
                    environment=self.env, appliances=self.apps,
                    updatedAt=self.last, source='bridge_cache', bridgeHealthy=True,
                    snapshotAvailable=bool(self.snapshot), snapshotTtlSec=max(0,int(self.expiry-CLOCK())) if self.snapshot else 0)

    def backoff(self):
        self.retry = CLOCK() + self.delay
        self.delay = min(60, self.delay * 2)

    def write(self, targets, single=False, restoring=False):
        # Separate opposite values. Never retry writes whose outcome is uncertain.
        accepted, failures, cached = [], {}, {}
        groups = [[k for k,v in targets.items() if v is flag] for flag in (False, True)]
        for keys in groups:
            if not keys:
                continue
            if restoring and CLOCK() >= self.expiry:
                failures.update(dict.fromkeys(keys, 'expired'))
                continue
            if self.retry > CLOCK():
                failures.update(dict.fromkeys(keys, 'not_sent'))
                continue
            on = targets[keys[0]]
            try:
                if single:
                    reply = self.call('POST', self.path(keys[0]), {'on':on})
                    ok = keys if reply.get('accepted') is True else []
                else:
                    ids = [self.ids[k] for k in keys]
                    reply = self.call('POST','/batch',{'devices':ids, 'on':on})
                    raw = reply.get('ok')
                    if (reply.get('accepted') is not True or reply.get('total') != len(ids)
                            or type(raw) is not list or any(x not in ids for x in raw)
                            or len(set(raw)) != len(raw)):
                        raise Error(502, 'invalid_ack')
                    ok = [k for k in keys if self.ids[k] in raw]
                accepted.extend(ok)
                failures.update({k:'rejected' for k in keys if k not in ok})
            except Error as exc:
                failures.update(dict.fromkeys(keys, exc.code + '_unknown'))
                self.backoff()
        for k in accepted:
            try:
                cached[k] = self.read(k)
                if cached[k] != targets[k]:
                    failures[k] = 'cache_mismatch'
            except Error:
                failures[k] = 'cache_unavailable'
        return dict(accepted=accepted, failed=failures, cacheReadback=cached, physicalConfirmed=False)

    def run(self, path, data):
        if path == '/api/appliance':
            cmd=data.get('command')
            if type(cmd) is not str or cmd not in COMMANDS:
                raise Error(400,'unknown_command')
            if set(data) != {'command'}:
                raise Error(400,'invalid_fields')
        elif path == '/api/action':
            if set(data) != {'id','on'} or type(data['id']) is not str or type(data['on']) is not bool:
                raise Error(400,'invalid_action')
            if data['id'] not in self.ids:
                raise Error(404,'unknown_device')
        elif path.startswith('/api/scene/'):
            if path[11:] not in self.scenes:
                raise Error(404,'unknown_scene')
            if data:
                raise Error(400,'unexpected_fields')
        elif path not in ('/api/restore','/api/state'):
            raise Error(404,'not_found')
        elif data:
            raise Error(400,'unexpected_fields')

        if not self.lock.acquire(timeout=0.35):
            raise Error(429,'busy')
        try:
            if CLOCK() >= self.expiry:
                self.snapshot.clear()
            if path == '/api/restore' and not self.snapshot:
                raise Error(409,'no_snapshot')
            if CLOCK() < self.retry:
                raise Error(503,'backoff')
            if path == '/api/state':
                result = self.state()
                self.delay = 1
                return 200, result
            if CLOCK() < self.next_write:
                raise Error(429,'rate_limit')
            self.next_write = CLOCK() + 1
            self.cached = None
            if path=='/api/appliance':
                reply=self.call('POST','/appliance',{'command':cmd})
                if reply.get('accepted') is not True:raise Error(502,'no_ack')
                return 200,dict(accepted=True,physicalConfirmed=False)
            if path == '/api/action':
                k = data['id']
                self.snapshot.pop(k, None)
                result = self.write({k:data['on']}, True)
            else:
                before = self.read_all()
                if path == '/api/restore':
                    if CLOCK() >= self.expiry:
                        self.snapshot.clear()
                        raise Error(409,'no_snapshot')
                    # Only changed binary channels are tracked. If already back, leave them alone.
                    todo = {k:v for k,v in self.snapshot.items() if before[k] != v}
                    skipped = [k for k in self.snapshot if k not in todo]
                    result = self.write(todo, restoring=True)
                    result['skipped'] = skipped
                    self.snapshot = {k:v for k,v in todo.items() if result['failed'].get(k) in ('rejected','not_sent')}
                else:
                    plan = self.scenes[path[11:]]
                    todo = {k:v for k,v in plan.items() if before[k] != v}
                    if not todo:
                        return 200, dict(accepted=[],failed={},unchanged=list(plan),snapshotAvailable=bool(self.snapshot))
                    self.snapshot = {k:before[k] for k in todo}
                    self.expiry = CLOCK() + TTL
                    result = self.write(todo)
                    self.snapshot = {k:v for k,v in self.snapshot.items() if k in result['accepted']}
                    result['unchanged'] = [k for k in plan if k not in todo]
            if CLOCK() >= self.expiry:
                self.snapshot.clear()
            result['snapshotAvailable'] = bool(self.snapshot)
            if result['failed']:
                if self.retry <= CLOCK():
                    self.backoff()
                return (207 if result['accepted'] else 502), result
            self.delay = 1
            return 200, result
        except Error as exc:
            if exc.status >= 500 and exc.code != 'backoff':
                self.backoff()
            raise
        finally:
            self.lock.release()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, result):
        raw = json.dumps(result, separators=(',',':')).encode()
        self.send_response(status)
        if status == 401:
            self.send_header('WWW-Authenticate','Bearer')
        self.send_header('Cache-Control','no-store')
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def dispatch(self):
        if self.command == 'GET' and self.path == '/health':
            return self.reply(200, {'ok':True})
        try:
            auth = self.headers.get_all('Authorization', [])
            if len(auth) != 1 or not hmac.compare_digest(auth[0].encode('latin1'), self.server.auth):
                raise Error(401,'unauthorized')
            if self.command != ('GET' if self.path == '/api/state' else 'POST'):
                raise Error(405,'method')
            lengths = self.headers.get_all('Content-Length', ['0'])
            if len(lengths) != 1 or not lengths[0].isascii() or not lengths[0].isdigit() or 'Transfer-Encoding' in self.headers:
                raise Error(400,'framing')
            n = int(lengths[0])
            if n > 1024:
                raise Error(413,'too_large')
            if n and (self.command != 'POST' or self.headers.get_content_type() != 'application/json'):
                raise Error(400,'expected_json')
            data = json.loads(self.rfile.read(n)) if n else {}
            if type(data) is not dict:
                raise Error(400,'invalid_body')
            status, result = self.server.home.run(self.path,data)
        except (ValueError,RecursionError):
            status, result = 400, {'error':'bad_request'}
        except Error as exc:
            status, result = exc.status, {'error':exc.code}
            if self.path == '/api/state' and status >= 500:
                result.update(bridgeHealthy=False, updatedAt=self.server.home.last)
        self.reply(status,result)

    def __getattr__(self, name):
        if name.startswith('do_'):
            return self.dispatch
        raise AttributeError(name)


class Server(ThreadingHTTPServer):
    slots = threading.BoundedSemaphore(6)

    def verify_request(self, request, address):
        return address[0] == self.tv_ip

    def process_request(self, request, address):
        if not self.slots.acquire(False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            request.settimeout(4)
            with self.tls.wrap_socket(request, server_side=True) as stream:
                self.finish_request(stream, client_address)
        except (OSError, ValueError):
            pass
        finally:
            request.close()
            self.slots.release()

    def handle_error(self, *args):
        pass


if __name__ == '__main__':
    if os.getuid() == 0 or os.access('/etc/xiaomi-cloud-bridge/config.json', os.R_OK):
        raise SystemExit(1)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(ROOT/'server.crt', ROOT/'server.key')
    token = (ROOT/'token').read_bytes().strip()
    if not re.fullmatch(rb'[0-9a-f]{64}', token):
        raise SystemExit(1)
    with Server((lan('router.ip'), 8790), Handler) as server:
        server.tv_ip = lan('tv.ip')
        server.tls = tls
        server.auth = b'Bearer ' + token
        server.home = Home(json.loads((ROOT/'devices.json').read_bytes()))
        server.serve_forever()
