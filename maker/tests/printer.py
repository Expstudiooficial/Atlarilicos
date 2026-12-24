#!/usr/bin/env python3
"""A stand-in for a printer, made from programs that have nothing to do with Maker: Mosquitto for the live line and
pyftpdlib for the files. It checks that Maker finds its way in, notices a wrong code or a swapped printer, and sends
a print completely. It is not a real printer: how a real one behaves can only be seen on a real one.
Needs: mosquitto, openssl, pip install pyftpdlib pyopenssl paho-mqtt. Build first: cargo build -p maker-printer --example talk"""
import hashlib, json, os, queue, socket, ssl, struct, subprocess, sys, tempfile, threading, time, zipfile
import paho.mqtt.client as mqtt
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import TLS_FTPHandler
from pyftpdlib.servers import FTPServer
import base64

HERE = os.path.dirname(os.path.abspath(__file__)); SERIAL, CODE = '01P00A123456789', '12345678'; M, F, C = 18883, 18990, 16000
d = tempfile.mkdtemp(prefix='maker-'); os.chmod(d, 0o755); card = d + '/card'; os.mkdir(card)
def cert(name, cn): subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', f'{d}/{name}.key', '-out', f'{d}/{name}.crt', '-days', '9', '-subj', f'/O=BBL Technologies/CN={cn}'], check=True, capture_output=True); os.chmod(f'{d}/{name}.key', 0o644); open(f'{d}/{name}.pem', 'w').write(open(f'{d}/{name}.key').read() + open(f'{d}/{name}.crt').read())
cert('a', SERIAL); cert('b', SERIAL)
subprocess.run(['mosquitto_passwd', '-b', '-c', d + '/pw', 'bblp', CODE], check=True, capture_output=True); os.chmod(d + '/pw', 0o644)
def broker(crt):
    open(d + '/m.conf', 'w').write(f'listener {M} 127.0.0.1\ncafile {d}/{crt}.crt\ncertfile {d}/{crt}.crt\nkeyfile {d}/{crt}.key\npassword_file {d}/pw\nallow_anonymous false\n')
    p = subprocess.Popen(['mosquitto', '-c', d + '/m.conf'], stdout=subprocess.DEVNULL, stderr=open(d + '/m.log', 'w')); time.sleep(.6); assert p.poll() is None, open(d + '/m.log').read(); return p

class Printer:
    """Answers like a P1S: everything once, afterwards only what changed."""
    def __init__(s, dev=True): s.dev, s.got, s.state = dev, [], 'IDLE'; s.c = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2); s.c.username_pw_set('bblp', CODE); s.c.tls_set(cert_reqs=ssl.CERT_NONE); s.c.tls_insecure_set(True); s.up = threading.Event(); s.c.on_message = s.msg; s.c.on_subscribe = lambda *a: s.up.set(); s.c.connect('127.0.0.1', M); s.c.subscribe(f'device/{SERIAL}/request', 1); s.c.loop_start(); assert s.up.wait(5)
    def say(s, **k): s.c.publish(f'device/{SERIAL}/report', json.dumps({'print': {'command': 'push_status', 'msg': 1, **k}}))
    def msg(s, c, u, m):
        q = json.loads(m.payload); s.got.append(q)
        if 'pushing' in q: return s.say(gcode_state=s.state, mc_percent=0, mc_remaining_time=0, nozzle_temper=24.8, nozzle_target_temper=0, bed_temper=23.5, bed_target_temper=0, wifi_signal='-51dBm', sdcard=True, nozzle_diameter='0.4', print_error=0, lights_report=[{'node': 'chamber_light', 'mode': 'off'}], ams={'ams': [{'id': '0', 'tray': [{'id': '0', 'tray_type': 'PLA', 'tray_color': 'F72323FF'}, {'id': '1'}]}]}, filler='x' * 9000)
        k = next(iter(q)); v = q[k]; 
        if not s.dev: return s.c.publish(f'device/{SERIAL}/report', json.dumps({k: {'command': v['command'], 'sequence_id': v['sequence_id'], 'result': 'failed', 'reason': 'mqtt message verify failed', 'err_code': 84033543}}))
        if v['command'] == 'ledctrl': s.say(lights_report=[{'node': 'chamber_light', 'mode': v['led_mode']}])
        if v['command'] == 'project_file': s.state = 'RUNNING'; s.say(gcode_state='PREPARE', subtask_name=v['subtask_name']); time.sleep(.5); s.say(gcode_state='RUNNING', mc_percent=2, mc_remaining_time=31, layer_num=1, total_layer_num=18)
        if v['command'] in ('pause', 'stop', 'resume'): s.state = {'pause': 'PAUSE', 'stop': 'FAILED', 'resume': 'RUNNING'}[v['command']]; s.say(gcode_state=s.state)
class H(TLS_FTPHandler):
    """Encrypted from the first byte, as the printers do it."""
    def handle(self): self.secure_connection(self.ssl_context); super().handle()
    def ftp_AUTH(self, line): self.respond('502 no')
def files(): a = DummyAuthorizer(); a.add_user('bblp', CODE, card, perm='elradfmw'); H.certfile = d + '/a.pem'; H.authorizer = a; H.tls_control_required = H.tls_data_required = True; H.passive_ports = range(18991, 18999); s = FTPServer(('127.0.0.1', F), H); threading.Thread(target=s.serve_forever, daemon=True).start()
def camera():
    x = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); x.load_cert_chain(d + '/a.pem'); l = socket.create_server(('127.0.0.1', C))
    def go():
        while True:
            c, _ = l.accept()
            try:
                c = x.wrap_socket(c, server_side=True); h = b''
                while len(h) < 80: h += c.recv(80 - len(h))
                if struct.unpack('<4I', h[:16]) != (64, 0x3000, 0, 0) or h[16:48].rstrip(b'\0') != b'bblp' or h[48:80].rstrip(b'\0') != CODE.encode(): c.close(); continue
                for i in range(40): j = b'\xff\xd8' + bytes([i]) * 3000 + b'\xff\xd9'; c.sendall(struct.pack('<4I', len(j), 0, 1, 0) + j); time.sleep(.1)
            except OSError: pass
    threading.Thread(target=go, daemon=True).start()

class Maker:
    def __init__(s): s.p = subprocess.Popen([HERE + '/../target/debug/examples/talk', str(M), str(F), str(C)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True); s.a, s.news = queue.Queue(), []; threading.Thread(target=s.read, daemon=True).start()
    def read(s):
        for l in s.p.stdout: s.news.append(json.loads(l[5:])) if l.startswith('news ') else s.a.put(json.loads(l))
    def call(s, call, **k): s.p.stdin.write(json.dumps({'call': call, 'with': k}) + '\n'); s.p.stdin.flush(); return s.a.get(timeout=45)
def ok(t, c, more=''): print('ok  ' if c else 'FAIL', t, '' if c else more); c or bad.append(t)
bad = []; mos = broker('a'); files(); camera(); pr = Printer(); m = Maker(); to = dict(ip='127.0.0.1', code=CODE)
try:
    r = m.call('printer.connect', ip='127.0.0.1', code='wrong'); ok('a wrong code is told in words', 'access code' in r.get('error', ''), r)
    r = m.call('printer.connect', ip='8.8.8.8', code=CODE); ok('no address outside the home', 'home network' in r.get('error', ''), r)
    r = m.call('printer.connect', **to); s = r.get('ok', {}); ok('connects, and finds the serial number itself', s.get('serial') == SERIAL and s.get('state') == 'IDLE' and s.get('model') == 'p1s' and s['trays'] == [{'type': 'PLA', 'color': '#F72323'}], r); trust = s.get('trust')
    r = m.call('printer.do', what='light', on=True); time.sleep(.6); ok('light', 'ok' in r and any(n.get('printer', {}).get('light') for n in m.news), r)
    g = HERE + '/../target/sample.gcode.3mf'; data = open(g, 'rb').read() if os.path.exists(g) else os.urandom(700000)
    def load(): i = m.call('file.begin', name='Größe "1".gcode.3mf', size=len(data))['ok']['file']; [m.call('file.more', file=i, data=base64.b64encode(data[k:k + 300000]).decode()) for k in range(0, len(data), 300000)]; return i
    r = m.call('printer.print', file=load(), model='a1', rest=100); ok('a print for another model is stopped', 'P1S' in r.get('error', '') and not os.listdir(card), r)
    t = time.time(); r = m.call('printer.print', file=load(), model='p1s', rest=100); f = os.listdir(card); q = next((x['print'] for x in pr.got if x.get('print', {}).get('command') == 'project_file'), {}); ok('the print arrives complete', len(f) == 1 and open(f'{card}/{f[0]}', 'rb').read() == data, [r, f]); ok('and starts', 'ok' in r and q.get('url') == 'file:///sdcard/' + f[0] and q['md5'] == hashlib.md5(data).hexdigest().upper(), [r, q]); time.sleep(1.2); l = [n['printer'] for n in m.news if 'printer' in n][-1]; ok('progress comes back', l['state'] == 'RUNNING' and l['percent'] == 2 and l['left'] == 31 and l['nozzle'] == 24.8, l); ok('sending shows its progress', any(n.get('sent') == 100 for n in m.news))
    r = m.call('printer.print', file=load(), model='p1s', rest=100); ok('nothing is sent to a busy printer', 'busy' in r.get('error', ''), r)
    r = m.call('printer.do', what='stop'); time.sleep(.6); ok('stop', 'ok' in r and pr.state == 'FAILED', r)
    r = m.call('printer.camera', on=True); time.sleep(1.5); n = sum('camera' in x for x in m.news); ok('camera pictures', 'ok' in r and 2 <= n <= 6 and base64.b64decode(next(x['camera'] for x in m.news if 'camera' in x))[:2] == b'\xff\xd8', [r, n]); m.call('printer.camera', on=False)
    pr.dev = False; r = m.call('printer.do', what='light', on=False); ok('without Developer Mode it says what to do', 'Developer Mode' in r.get('error', ''), r); pr.dev = True
    r = m.call('printer.connect', **to, trust=trust); ok('knows the printer again', r.get('ok', {}).get('trust') == trust, r)
    m.call('printer.leave'); pr.c.loop_stop(); pr.c.disconnect(); mos.terminate(); mos.wait(); mos = broker('b'); pr = Printer(); r = m.call('printer.connect', **to, trust=trust); ok('a swapped printer is noticed', 'not the printer' in r.get('error', ''), r); ok('and never gets the code', not any('bblp' in l for l in open(d + '/m.log') if 'maker-' in l))
    mos.terminate(); mos.wait()
    # Two printers call out in the network.
    def shout():
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        for _ in range(8):
            for port, sn, name, md in ((2021, SERIAL, 'Kitchen', 'C12'), (1990, '03900A000000002', 'Office', 'N2S')): s.sendto(f'NOTIFY * HTTP/1.1\r\nLocation: 127.0.0.1\r\nUSN: {sn}\r\nDevModel.bambu.com: {md}\r\nDevName.bambu.com: {name}\r\n\r\n'.encode(), ('127.0.0.1', port))
            time.sleep(.2)
    threading.Thread(target=shout, daemon=True).start(); r = m.call('printer.find', wait=1500); ok('finds printers in the network', sorted((p['name'], p['model'], p['id']) for p in r['ok']) == [('Kitchen', 'P1S', 'p1s'), ('Office', 'A1', 'a1')], r)
finally: m.p.kill(); mos.poll() is None and mos.terminate()
print('All good.' if not bad else f'{len(bad)} failed'); sys.exit(bool(bad))
