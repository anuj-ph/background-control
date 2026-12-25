"""Updates and pairs the app the way a person would, then checks its switches against Android's own pages."""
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
    if name in ('setup', 'list', 'off', 'dark', 'old', 'before', 'bounced', 'build-number', 'after-pair', 'settings-usage', 'settings-data', 'code', 'by-hand', 'failed'):  # small copy in the log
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
    print(*[l for l in log if re.search(r' E AndroidRuntime| [WEI] (PairService|Adb|Main) *:|AdbDebuggingManager.*(air|key)|ForegroundService.*backgroundcontrol|START u0.*(backgroundcontrol|settings)|adbd *:.*(pair|tls|TLS|auth)', l)][-70:], sep='\n')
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
have = sh('pm list packages')
pkg, name = next((p, n) for p, n in [('com.android.deskclock', 'Clock'), ('com.google.android.youtube', 'YouTube'), ('com.google.android.apps.maps', 'Maps'), ('com.android.chrome', 'Chrome'), ('com.google.android.apps.photos', 'Photos'),
    ('com.google.android.apps.messaging', 'Messages'), ('com.google.android.contacts', 'Contacts'), ('com.google.android.deskclock', 'Clock')] if f'package:{p}\n' in have)
uid = re.search(r'uid:(\d+)', sh(f'pm list packages -U {pkg}')).group(1)
print('Trying', pkg, uid)
data_off = lambda: uid in re.findall(r'\d+', sh('cmd netpolicy list restrict-background-blacklist'))
usage_off = lambda: pkg in sh('cmd appops query-op RUN_ANY_IN_BACKGROUND ignore').split()


def switch(which):
    n = find(re.escape(name) + ', background ' + which)
    return n

PAGES = {'data': ('IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS', 'Background data'), 'usage': ('VIEW_ADVANCED_POWER_USAGE_DETAIL', 'Allow background usage')}


def android(which):
    """The switch on Android's own page for the app."""
    page, label = PAGES[which]
    sh(f'am start -W -f 0x10008000 -a android.settings.{page} -d package:{pkg}'); time.sleep(4)
    find(label)
    nodes = screen()
    box = lambda n: list(map(int, re.findall(r'\d+', n.get('bounds'))))
    row = next(box(n) for n in nodes if (n.get('text') or '').lower() == label.lower())
    y = (row[1] + row[3]) // 2
    hit = [n for n in nodes if n.get('checkable') == 'true' and box(n)[1] <= y + 60 and box(n)[3] >= y - 60]
    if not hit: fail(f'no switch beside {label}')
    return hit[-1]


def agree(which, on):
    want = 'true' if on else 'false'
    got = android(which).get('checked')
    shot('settings-' + which)
    if got != want: fail(f"Android's page has {which} checked={got}, expected {want}")
    print('OK:', f"Android's page agrees: {which} {'on' if on else 'off'}", flush=True)


def app():
    sh(f'am start -W -n {APP}/.MainActivity'); time.sleep(3)


def search():
    press(find('Search apps|' + re.escape(name)))
    if find('Search apps', tries=1, need=False) is not None: sh(f'input text {name}')
    time.sleep(1); sh('input keyevent BACK'); time.sleep(1)


sh('logcat -G 16M')
print(subprocess.run(['adb', 'install', 'old.apk'], capture_output=True, text=True).stdout)
app(); time.sleep(8); shot('old')
print('Old version says:', [n.get('text') for n in screen() if n.get('text')][1:3])
r = subprocess.run(['adb', 'install', '-r', 'app/build/outputs/apk/release/app-release.apk'], capture_output=True, text=True)
print(r.stdout, r.stderr)

app(); time.sleep(8)
# With Developer options off. The real switch would also cut adb
sh('settings put global development_settings_enabled 0'); app()
for _ in range(4):
    tap('Pair', tries=3, need=False)
    tap('Allow', tries=3, need=False)
    if find('Go to Build number', tries=4, need=False) is not None: break
shot('bounced')
tap('Go to Build number'); time.sleep(6)
dev_on = lambda: sh('settings get global development_settings_enabled').strip() == '1'
for _ in range(3):
    # The uptime on this page keeps changing, so its text can't be read
    for _ in range(6): sh('input swipe 500 1900 500 500 300'); time.sleep(0.7)
    time.sleep(2); shot('build-number')
    for _ in range(7): sh('input tap 400 740')
    time.sleep(2)
    if dev_on(): break
    if 'MyDeviceInfo' not in sh('dumpsys activity activities | grep -m1 topResumedActivity'): sh('input keyevent BACK'); time.sleep(3)
until('Build number turns Developer options on', lambda: sh('settings get global development_settings_enabled').strip() == '1', 10)
sh('input keyevent BACK'); time.sleep(4)
tap('Pair')
for _ in range(4):
    if tap('Allow', tries=3, need=False) is None: break
time.sleep(4); shot('after-pair')
print('After Pair:', [n.get('text') for n in screen() if n.get('text')][:12])
for i in range(24):
    if find('Wireless debugging', tries=1, need=False) is not None: break
    sh('input swipe 500 1000 500 1600 600' if i < 8 else 'input swipe 500 1600 500 1000 600')
tap('Wireless debugging')
tap('Use wireless debugging')
tap('OK', tries=4, need=False)  # newer Android 17 asks this first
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
for _ in range(8):  # a slow emulator drops keys
    for d in code: sh(f'input keyevent {7 + int(d)}')
    time.sleep(2)
    typed = [n.get('text') for n in screen() if 'EditText' in (n.get('class') or '')]
    print('Typed', typed, 'for', code)
    if code in typed: break
    if not typed:
        # Some emulators draw the notification half hidden. Open the panel again
        sh('cmd statusbar collapse'); time.sleep(2); sh('cmd statusbar expand-notifications'); time.sleep(3)
        if _ % 2: tap('Expand', tries=2, need=False)
        tap('Enter code', tries=8, need=False); time.sleep(2); continue
    sh('input keyevent ' + ' '.join(['67'] * 14))
shot('typed')
if tap('Send', tries=3, need=False) is None: sh('input keyevent ENTER')
until('Paired', lambda: any((n.get('text') or '') == 'Paired' for n in screen()), 25)
shot('paired')
tap('Paired')

until('Connected', lambda: any('background data' in (n.get('content-desc') or '') and n.get('enabled') == 'true' for n in screen()), 40)
time.sleep(10); shot('list')  # Android's own notification covers the top for a moment
# The window that gets taps, not just the one starting
in_app = lambda: APP + '/' in sh('dumpsys window | grep -m1 mCurrentFocus')
blocked = lambda: set(re.findall(r'\d+', sh('cmd netpolicy list restrict-background-blacklist')))
ready = lambda: any('background data' in (n.get('content-desc') or '') and n.get('enabled') == 'true' for n in screen())


def spots():
    found = {}
    for n in screen():
        m = re.fullmatch('(.*), background data', n.get('content-desc') or '')
        if m and n.get('enabled') == 'true':
            a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
            found[m.group(1)] = f'{(a + c) // 2} {(b + d) // 2}'
    return found


sh(f'am force-stop {APP}'); app()
until('Connected again', ready, 40); time.sleep(8)
at = dict(list(spots().items())[:6]); print('In a row:', at)
state = {l: True for l in at}; lost = 0; n = 0
for turn in range(10):
    for label, spot in at.items():
        n += 1; want = not state[label]; before = len(blocked()); sh('logcat -c'); t = time.time()
        r = subprocess.run(['adb', 'shell', 'input tap ' + spot], capture_output=True, text=True)
        while time.time() - t < 14 and not (len(blocked()) == before + (1 if state[label] else -1) and in_app()): pass
        ok = len(blocked()) == before + (1 if state[label] else -1)
        print(f'{"OK:" if ok else "PROBE LOST"} {n} {label} {want} {time.time() - t:.1f}s', r.stderr.strip()[:200], flush=True)
        if ok: state[label] = want
        else:
            lost += 1
            for l in sh('logcat -d -s Main:I ActivityTaskManager:I InputDispatcher:V WindowManager:I Input:V').splitlines()[:30]: print('PROBE   ', l[:230])
            d = sh('dumpsys input'); i = d.find('RecentQueue'); print('PROBE    recent', d[i:i + 900].replace('\n', ' | '))
            shot('failed'); time.sleep(3)
        time.sleep(0.8)
print('PROBE lost', lost, 'of', n)
print('All good')
