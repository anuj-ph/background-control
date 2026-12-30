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
    if name in ('setup', 'list', 'off', 'dark', 'old', 'before', 'bounced', 'build-number', 'after-pair', 'settings-usage', 'settings-data', 'code', 'by-hand', 'long', 'lost', 'restoring', 'more', 'failed'):  # small copy in the log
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
# Each build has its own key, so a new version goes on fresh
subprocess.run(['adb', 'uninstall', APP], capture_output=True)
r = subprocess.run(['adb', 'install', 'app/build/outputs/apk/release/app-release.apk'], capture_output=True, text=True)
print(r.stdout, r.stderr)

# Before pairing: the real background usage, and no guess about data
sh(f'cmd appops set {pkg} RUN_ANY_IN_BACKGROUND ignore')
app(); time.sleep(8); shot('setup'); search(); shot('before')
print('Before pairing:', [(n.get('text') or n.get('content-desc'), n.get('checked')) for n in screen() if 'ackground' in (n.get('content-desc') or '') or 'paired' in (n.get('content-desc') or '')])
if switch('usage').get('checked') != 'false': fail('usage should show off')
if find(re.escape(name) + ', background data', tries=1, need=False) is not None: fail('data should be a dash')
agree('usage', False)
sh(f'cmd appops set {pkg} RUN_ANY_IN_BACKGROUND allow'); app()
if switch('usage').get('checked') != 'true': fail('usage should show on')
agree('usage', True)
sh(f'cmd deviceidle whitelist +{pkg}')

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


def enter_code():
    """Taps the notification's Enter code button until its text box opens."""
    box = lambda n: list(map(int, re.findall(r'\d+', n.get('bounds'))))
    for _ in range(4):
        # The screen can report a stale place for the button, so try each one, top first
        found = sorted({tuple(box(n)) for n in screen() if 'Enter code' in ((n.get('text') or '') + (n.get('content-desc') or ''))}, key=lambda b: b[1])
        if not found:
            sh('cmd statusbar collapse'); time.sleep(2); sh('cmd statusbar expand-notifications'); time.sleep(3)
            tap('Expand', tries=2, need=False); continue
        for a, t, c, d in found:
            if c <= a or d <= t: continue
            sh(f'input tap {(a + c) // 2} {(t + d) // 2}'); print('Tapped Enter code at', a, t, c, d, flush=True); time.sleep(2)
            if any('EditText' in (n.get('class') or '') for n in screen()): return
        # Or where the screenshot shows it: just under the notification's text
        text = next((box(n) for n in screen() if (n.get('text') or '').startswith('Type the 6-digit')), None)
        if text:
            sh(f'input tap {text[0] + 90} {text[3] + 60}'); print('Tapped under the code prompt', flush=True); time.sleep(2)
            if any('EditText' in (n.get('class') or '') for n in screen()): return
    print('Text box did not open', flush=True)


enter_code()
time.sleep(1)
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
        enter_code(); continue
    sh('input keyevent ' + ' '.join(['67'] * 14))
shot('typed')
if tap('Send', tries=3, need=False) is None: sh('input keyevent ENTER')
until('Paired', lambda: any((n.get('text') or '') == 'Paired' for n in screen()), 25)
shot('paired')
tap('Paired')

until('Connected', lambda: any('background data' in (n.get('content-desc') or '') and n.get('enabled') == 'true' for n in screen()), 40)
time.sleep(10); shot('list')  # Android's own notification covers the top for a moment

# Android's page won't limit the Messages app, so this one shouldn't either
press(find('Search apps')); sh('input text Messages'); time.sleep(1); sh('input keyevent BACK'); time.sleep(1)
sms = find('Messages, background usage', tries=3, need=False)
print('Messages app:', None if sms is None else (sms.get('enabled'), sms.get('checked')), sh('cmd role get-role-holders android.app.role.SMS').strip())
if sms is not None and 'messaging' in sh('cmd role get-role-holders android.app.role.SMS') and sms.get('enabled') != 'false': fail('Messages should be locked')
press(find('Messages', tries=3)); sh('input keyevent ' + ' '.join(['67'] * 10)); time.sleep(1); sh('input keyevent BACK'); time.sleep(1)
search()
warned = False


def flip(which, on):
    global warned
    off = {'data': data_off, 'usage': usage_off}[which]
    press(switch(which))
    if which == 'usage' and not on and not warned:
        tap('Turn off'); warned = True  # says once that push messages stop
    until(f"{which} turned {'on' if on else 'off'}", lambda: off() != on, 40)
    until('back in the app', lambda: APP in sh('dumpsys activity activities | grep -m1 ResumedActivity'), 20)
    time.sleep(3)
    until(f'{which} switch follows', lambda: switch(which).get('checked') == ('true' if on else 'false'), 15)


for which in 'data', 'usage':
    if switch(which).get('checked') != 'true': fail(f'{which} should start on')
    flip(which, False)
if f'user,{pkg},' in sh('cmd deviceidle whitelist'): fail('still on the unrestricted list')
shot('off')

sh('input keyevent HOME')
until('Wireless debugging off after leaving', lambda: sh('settings get global adb_wifi_enabled').strip() == '0', 20)
agree('data', False); agree('usage', False)

# Both come on again behind the app's back, and Restore puts them back
sh(f'cmd netpolicy remove restrict-background-blacklist {uid}; cmd appops set {pkg} RUN_ANY_IN_BACKGROUND allow')
if data_off() or usage_off(): fail('could not turn them on for the test')
app(); find('2 switches you turned off are on again.', tries=40); shot('lost')
tap('Restore'); time.sleep(1); shot('restoring')
until('Restored both', lambda: data_off() and usage_off(), 40)
until('Nothing left to restore', lambda: find('.*you turned off.*', tries=1, need=False) is None and switch('data').get('checked') == 'false', 20)
agree('data', False); agree('usage', False)

# Everything on, then keep it
app(); until('Connected before turning everything on', lambda: switch('usage').get('enabled') == 'true', 40)
tap('More options'); shot('more'); tap('Turn everything on'); tap('Turn on')
until('Everything on', lambda: not data_off() and not usage_off(), 40)
if f'user,{pkg},' not in sh('cmd deviceidle whitelist'): fail('should be Unrestricted again')
tap('Leave on', tries=20)
until('Kept on', lambda: find('.*you turned off.*', tries=1, need=False) is None, 10)
sh('input keyevent HOME'); time.sleep(5); app(); time.sleep(8)
if find('.*you turned off.*', tries=1, need=False) is not None: fail('should not ask again after Leave on')
until('Connected again after Leave on', lambda: switch('usage').get('enabled') == 'true', 40)
for which in 'data', 'usage': flip(which, False)

# Change them on Android's pages, and the app should follow
for which in 'data', 'usage': press(android(which)); time.sleep(2)
if data_off() or usage_off(): fail("Android's switches did not turn on")
app()
until('Reconnected by itself, both show on', lambda: all((lambda n: n is not None and n.get('checked') == 'true' and n.get('enabled') == 'true')(find(re.escape(name) + ', background ' + w, tries=1, need=False)) for w in ('data', 'usage')), 40)
for which in 'data', 'usage': flip(which, False); flip(which, True)
agree('data', True); agree('usage', True)

# Switched off on Android's page, then back on in the app
press(android('usage')); time.sleep(2)
if not usage_off(): fail("Android's usage switch did not turn off")
app(); until('Reconnected, usage shows off', lambda: switch('usage').get('enabled') == 'true' and switch('usage').get('checked') == 'false', 40)
flip('usage', True); agree('usage', True)


def long_list(expect):
    """Taps each part of the usage switches in a list long enough for a scroll bar."""
    sh(f'am force-stop {APP}'); app(); time.sleep(8); tap('System apps'); time.sleep(3)
    until('Connected with a long list', lambda: any('background usage' in (n.get('content-desc') or '') and n.get('enabled') == 'true' for n in screen()), 40)
    shot('long')
    limited = lambda: set(sh('cmd appops query-op RUN_ANY_IN_BACKGROUND ignore').split())
    rows = [list(map(int, re.findall(r'\d+', n.get('bounds')))) for n in screen() if 'background usage' in (n.get('content-desc') or '') and n.get('enabled') == 'true' and n.get('checked') == 'true'][:4]
    width = int(re.search(r'(\d+)x\d+', sh('wm size')).group(1)); worked = 0
    for (a, b, c, d) in rows:
        for part, x in ('left', a + 6), ('middle', (a + c) // 2), ('right', c - 6), ('column edge', width - 45):
            for _ in 'off', 'on':
                before = limited(); sh(f'input tap {x} {(b + d) // 2}'); t = time.time()
                while time.time() - t < 6 and limited() == before: pass
                worked += limited() != before
                if limited() == before: print('Long list: tap ignored,', part, 'at', x, 'of', width, '| still in app', APP in sh('dumpsys window | grep -m1 mCurrentFocus'), flush=True)
                if APP not in sh('dumpsys window | grep -m1 mCurrentFocus'): sh('input keyevent BACK'); time.sleep(4)
                time.sleep(0.5)
    print('Long list:', worked, 'of', len(rows) * 8, 'taps worked', expect, flush=True)
    for p in limited() - {'No', 'operations.'}: sh(f'cmd appops set {p} RUN_ANY_IN_BACKGROUND allow')
    return worked == len(rows) * 8 and rows


if not long_list('in this version'): fail('usage taps in a long list')

# Many apps in a row, tapping the next as soon as the app is back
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


def quick(label, spot, off, pause=1.0):
    before, t = blocked(), time.time()
    sh('input tap ' + spot)
    while time.time() - t < 25:
        if len(blocked()) == len(before) + (1 if off else -1) and in_app():
            print(f'OK: {label} {"off" if off else "on"} in {time.time() - t:.1f}s', flush=True)
            time.sleep(pause)
            return
    fail(f'{label} did not turn {"off" if off else "on"}: {before} -> {blocked()}, in app {in_app()}')


sh(f'am force-stop {APP}'); app()
until('Connected again', ready, 40); time.sleep(8)
at = dict(list(spots().items())[:6]); print('In a row:', at)
for off in True, False, True, False:
    for label, spot in at.items(): quick(label, spot, off)

# Two taps at once: the second waits its turn
labels = list(at)
sh(f'input tap {at[labels[0]]}; input tap {at[labels[1]]}'); time.sleep(12)
print('Two at once:', len(blocked()), 'blocked, in app', in_app(), '| app got', [l.split('Main')[-1].strip(' :') for l in sh('logcat -d -s Main:I').splitlines() if 'Now:' in l or 'Next:' in l][-3:])
for label in labels[:len(blocked())]: quick(label, at[label], False)

# Going back before it is done must not lock the others
for wait in 0.2, 0.5, 0.9:
    sh(f'input tap {at[labels[0]]}; sleep {wait}; input keyevent BACK'); time.sleep(3)
    if not in_app(): app(); time.sleep(4)
    print(f'Back after {wait}s: blocked', len(blocked()))
    if blocked(): quick(labels[0], at[labels[0]], False)
    quick(labels[1], at[labels[1]], True); quick(labels[1], at[labels[1]], False)

# When the app can't do it, a person does, and the other switches still work
sh('settings put system accelerometer_rotation 0; settings put system user_rotation 1'); time.sleep(6)
until('Connected in landscape', ready, 40)
side = spots(); print('Landscape:', side); label = list(side)[0]
sh('input tap ' + side[label]); time.sleep(12)
if in_app(): print('Landscape worked by itself')
else:
    shot('by-hand')
    for _ in range(4):
        sh('input swipe 1200 800 1200 300 300'); time.sleep(1.5)
        hit = [n for n in screen() if n.get('checkable') == 'true']
        if hit: break
    press(hit[0]); sh('input keyevent BACK'); time.sleep(3)
print('Blocked after landscape:', len(blocked()), 'in app', in_app())
if len(blocked()) != 1 or not in_app(): fail('landscape')
sh('settings put system user_rotation 0'); time.sleep(6)
until('Connected upright', ready, 40); time.sleep(2)
at = spots()
quick(label, at[label], False)
other = [l for l in at if l != label][0]
quick(other, at[other], True); quick(other, at[other], False)
search()

# And they survive a restart
app()
until('Reconnected', lambda: switch('data').get('enabled') == 'true', 40)
for which in 'data', 'usage': flip(which, False)
sh('input keyevent HOME'); time.sleep(5)
subprocess.run(['adb', 'reboot']); time.sleep(20); subprocess.run(['adb', 'wait-for-device'])
until('Restarted', lambda: sh('getprop sys.boot_completed').strip() == '1', 240)
time.sleep(60); sh('input keyevent 82')
if not (data_off() and usage_off()): fail(f'lost in the restart: data off {data_off()}, usage off {usage_off()}')
agree('data', False); agree('usage', False)
app(); time.sleep(8); search()
until('Reconnected after the restart, both still off', lambda: all(switch(w).get('checked') == 'false' and switch(w).get('enabled') == 'true' for w in ('data', 'usage')), 40)
# Leaving from an Android page: Wireless debugging goes off later
press(next(n for n in screen() if n.get('text') == name and 'EditText' not in (n.get('class') or ''))); time.sleep(4)
if in_app() or sh('settings get global adb_wifi_enabled').strip() != '1': fail('app info should open and keep the connection')
if 'CloseReceiver' not in sh('dumpsys alarm'): fail('no timer to turn Wireless debugging off')
subprocess.run(['adb', 'root']); time.sleep(5); subprocess.run(['adb', 'wait-for-device'])
sh(f'am broadcast -n {APP}/.CloseReceiver')
until('Timer turns Wireless debugging off', lambda: sh('settings get global adb_wifi_enabled').strip() == '0', 15)
app(); time.sleep(8)
sh('settings put secure ui_night_mode 2; cmd uimode night yes'); time.sleep(3); shot('dark')
print('All good')
