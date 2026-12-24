"""Pairs the app on an emulator the way a person would, flips both switches and asks Android what changed."""
import base64, io, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APP = 'anujph.backgroundcontrol'
os.makedirs('phone', exist_ok=True)
shots = 0


def sh(cmd):
    return subprocess.run(['adb', 'shell', cmd], capture_output=True, text=True, timeout=90).stdout.replace('\r', '')


def shot(name):
    global shots
    shots += 1
    with open(f'phone/{shots:02}-{name}.png', 'wb') as f:
        f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
    if name in ('setup', 'list', 'off', 'dark', 'off-setup', 'off-pair', 'code', 'failed'):  # small copy in the log
        from PIL import Image
        small = io.BytesIO()
        Image.open(f.name).convert('RGB').resize((400, 889)).save(small, 'JPEG', quality=55)
        print(f'SHOT {name} ' + base64.b64encode(small.getvalue()).decode())


def fail(why):
    shot('failed')
    open('phone/screen.xml', 'w').write(sh('cat /sdcard/ui.xml'))
    open('phone/logcat.txt', 'w').write(subprocess.run(['adb', 'logcat', '-d'], capture_output=True, text=True, errors='replace').stdout)
    print('On screen:', [t for n in screen() for t in (n.get('text'), n.get('content-desc')) if t])
    log = open('phone/logcat.txt').read().splitlines()
    print(*[l for l in log if re.search(r' E AndroidRuntime| [WE] (PairService|Adb|Main) *:|AdbDebuggingManager.*(air|key)|ForegroundService.*backgroundcontrol|START u0.*(backgroundcontrol|settings)|adbd *:.*(pair|tls|TLS|auth)', l)][-70:], sep='\n')
    sys.exit('FAILED: ' + why)


def screen():
    sh('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml')
    try:
        nodes = list(ET.fromstring(sh('cat /sdcard/ui.xml')).iter('node'))
        if any('responding' in (n.get('text') or '') for n in nodes):
            for n in nodes:
                if n.get('text') == 'Wait': press(n)
            return []
        return nodes
    except ET.ParseError:
        return []


def find(pattern, tries=15, need=True):
    for _ in range(tries):
        for n in screen():
            if re.fullmatch(pattern, n.get('text') or '', re.I) or re.fullmatch(pattern, n.get('content-desc') or '', re.I):
                return n
        time.sleep(1)
    if need:
        fail(f'no "{pattern}" on screen')


def press(n):
    a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
    sh(f'input tap {(a + c) // 2} {(b + d) // 2}')
    print('Tapped', n.get('text') or n.get('content-desc'), n.get('bounds'), flush=True)
    time.sleep(1.5)


def tap(pattern, **k):
    n = find(pattern, **k)
    if n is not None:
        press(n)
    return n


def until(what, check, secs=30):
    for _ in range(secs):
        if check():
            print('OK:', what, flush=True)
            return
        time.sleep(1)
    fail(what)


sh('settings put global development_settings_enabled 1; settings put global hide_error_dialogs 1')
for _ in range(20):  # let the first start finish
    load = float(sh('cat /proc/loadavg').split()[0])
    if load < 4: break
    time.sleep(10)
print('Load', load)
sh('input keyevent 82')
r = subprocess.run(['adb', 'install', 'app/build/outputs/apk/release/app-release.apk'], capture_output=True, text=True)
print(r.stdout, r.stderr)
sh('logcat -G 16M')
sh(f'am start -W -n {APP}/.MainActivity')
time.sleep(10); shot('setup')
# With Developer options switched off, the way a person does it
sh(f'pm grant {APP} android.permission.POST_NOTIFICATIONS')
sh('am start -W -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS'); time.sleep(4)
tap('Use developer options'); time.sleep(2)
print('Developer options now', sh('settings get global development_settings_enabled').strip())
sh('input keyevent HOME'); time.sleep(5); sh(f'am start -W -n {APP}/.MainActivity'); time.sleep(3); shot('off-setup')
tap('Pair'); time.sleep(4); shot('off-pair')
print('Pair with them off opens:', [n.get('text') for n in screen() if n.get('text')][:10])
sh(f'am start -W -n {APP}/.MainActivity'); time.sleep(3)
tap('About phone'); time.sleep(3)
for _ in range(8):
    if find('Build number', tries=1, need=False) is not None: break
    sh('input swipe 500 1700 500 900 800')
n = find('Build number', tries=3)
for _ in range(7): press(n)
until('Build number turns Developer options on', lambda: sh('settings get global development_settings_enabled').strip() == '1', 10)
sh('input keyevent HOME'); time.sleep(5); sh(f'am start -W -n {APP}/.MainActivity'); time.sleep(3)
tap('Pair')
for _ in range(4):
    if tap('Allow', tries=3, need=False) is None: break
time.sleep(4); shot('developer-options')
print('After Pair:', [n.get('text') for n in screen() if n.get('text')][:12])
tap('Wireless debugging')
tap('Use wireless debugging')
tap('Always allow on this network', tries=8, need=False)
tap('Allow', tries=4, need=False)
until('Wireless debugging is on', lambda: sh('settings get global adb_wifi_enabled').strip() == '1', 15)
tap('Pair device with pairing code')
time.sleep(2); shot('code')
code = next((n.get('text') for n in screen() if re.fullmatch(r'\d{6}', n.get('text') or '')), None) or fail('no pairing code')
sh('cmd statusbar expand-notifications'); time.sleep(2); shot('notification')
if find('Enter code', tries=3, need=False) is None:
    tap('Expand', tries=3, need=False)
tap('Enter code')
time.sleep(3)
for _ in range(5):  # a slow emulator drops keys
    for d in code: sh(f'input keyevent {7 + int(d)}')
    time.sleep(2)
    typed = [n.get('text') for n in screen() if 'EditText' in (n.get('class') or '')]
    print('Typed', typed, 'for', code)
    if code in typed: break
    sh('input keyevent ' + ' '.join(['67'] * 14))
shot('typed')
if tap('Send', tries=3, need=False) is None: sh('input keyevent ENTER')
until('Paired', lambda: any((n.get('text') or '') == 'Paired' for n in screen()), 25)
shot('paired')
tap('Paired')

have = sh('pm list packages')
pkg, name = next((p, n) for p, n in [('com.android.deskclock', 'Clock'), ('com.google.android.youtube', 'YouTube'), ('com.google.android.apps.maps', 'Maps'), ('com.android.chrome', 'Chrome'), ('com.google.android.apps.photos', 'Photos'),
    ('com.google.android.apps.messaging', 'Messages'), ('com.google.android.contacts', 'Contacts'), ('com.google.android.deskclock', 'Clock')] if f'package:{p}\n' in have)
uid = re.search(r'uid:(\d+)', sh(f'pm list packages -U {pkg}')).group(1)
print('Trying', pkg, uid)
sh(f'cmd deviceidle whitelist +{pkg}')
data_off = lambda: uid in re.findall(r'\d+', sh('cmd netpolicy list restrict-background-blacklist'))
usage_off = lambda: pkg in sh('cmd appops query-op RUN_ANY_IN_BACKGROUND ignore').split()


def switch(which):
    n = find(re.escape(name) + ', background ' + which)
    return n


until('Connected', lambda: any('background data' in (n.get('content-desc') or '') and n.get('enabled') == 'true' for n in screen()), 40)
time.sleep(10); shot('list')  # Android's own notification covers the top for a moment
press(find('Search apps')); sh(f'input text {name}'); time.sleep(1); sh('input keyevent BACK'); time.sleep(1)
for which, off in ('data', data_off), ('usage', usage_off):
    if off(): fail(f'{which} already off')
    press(switch(which)); until(f'{which} turned off', off, 15)
    until(f'{which} switch shows off', lambda: switch(which).get('checked') == 'false', 10)
if f'user,{pkg},' in sh('cmd deviceidle whitelist'): fail('still on the unrestricted list')
shot('off')

sh('input keyevent HOME')
until('Wireless debugging off after leaving', lambda: sh('settings get global adb_wifi_enabled').strip() == '0', 20)
if not (data_off() and usage_off()): fail('limits lost')
sh(f'am start -W -n {APP}/.MainActivity')
until('Reconnected by itself, switches still off', lambda: (lambda n: n is not None and n.get('checked') == 'false')(find(re.escape(name) + ', background data', tries=1, need=False)), 40)
for which, off in ('data', data_off), ('usage', usage_off):
    press(switch(which)); until(f'{which} turned back on', lambda: not off(), 15)
shot('on')
sh('settings put secure ui_night_mode 2; cmd uimode night yes'); time.sleep(3); shot('dark')
print('All good')
