"""Drives a debug build on an emulator and photographs every screen, to look at a change before it is published.

Not part of the app. Usage: new.py NEW.apk. Chat switching is timed on that build and on the published one. Pictures, recordings and result.txt go to shots/. All messages are invented; no real chat,
address or token is used.
"""
import json
import os
import re
import subprocess
import sys
import time
import traceback
from xml.sax.saxutils import escape

PKG = 'com.cid0980.workspacechat'
PREFS = '/data/data/%s/shared_prefs/' % PKG
STORES = ['inbox', 'inbox2', 'inbox3', 'together']
os.makedirs('shots', exist_ok=True)
notes = open('shots/result.txt', 'w')


def note(*words):
    line = ' '.join(map(str, words))
    print('RESULT', line, flush=True)
    notes.write(line + '\n')
    notes.flush()


def adb(*args, **more):
    return subprocess.run(['adb', *args], capture_output=True, text=True, timeout=more.get('timeout', 90)).stdout


def sh(*args):
    return adb('shell', *args)


def ui():
    for _ in range(5):
        sh('rm', '-f', '/sdcard/ui.xml')
        sh('uiautomator', 'dump', '/sdcard/ui.xml')
        xml = sh('cat', '/sdcard/ui.xml')
        if '<node' in xml:
            return xml
        time.sleep(1)
    return ''


def tap(pattern, hold=0):
    for _ in range(3):
        for node in re.findall(r'<node [^>]*>', ui()):
            if re.search(r'(text|content-desc)="[^"]*(%s)' % pattern, node):
                a, b, c, d = map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', node).groups())
                x, y = str((a + c) // 2), str((b + d) // 2)
                sh('input', 'swipe', x, y, x, y, str(hold)) if hold else sh('input', 'tap', x, y)
                time.sleep(1.5)
                return True
        time.sleep(1)
    note('NOT ON SCREEN', pattern)
    return False


def shot(name):
    with open('shots/%s.png' % name, 'wb') as out:
        subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=out, timeout=60)


def film(name, seconds, during=None):
    remote = '/sdcard/%s.mp4' % name
    process = subprocess.Popen(['adb', 'shell', 'screenrecord', '--bit-rate', '12000000', '--time-limit', str(seconds), remote])
    time.sleep(1)
    if during:
        during()
    process.wait(timeout=seconds + 30)
    time.sleep(1)
    adb('pull', remote, 'shots/%s.mp4' % name)


REPLIES = [
    'Done. The quote above your message is softer now, and the spacing matches the rest of the page.',
    '**What changed**\n- Search and the menu sit at the right edge\n- The task list is joined to the message box\n- `MainActivity.kt` no longer builds the whole chat at once',
    'I checked the build. All tests pass and the file is ready at https://github.com/cid0980/workspace-live-chat',
    'Copy this:\n```\nadb install -r Blossom-Bridge-arm64.apk\n```',
    '# Plan\n1. Read the notes\n2. Change the header\n3. Look at it on a phone\n\nI will write again when the second step is done.',
]
ASKS = ['Can you check why the header looks crowded?', 'Good', 'Make that one a bit tighter please, it looks odd on my phone.', 'Is the apk ready?', 'Okay']


def rows(count, chat):
    now = int(time.time() * 1000)
    out = []
    for i in range(count):
        user = i % 3 == 0
        row = {'id': i + 1, 'from': 'user' if user else 'agent', 'text': (ASKS if user else REPLIES)[i % 5], 'urgent': i % 30 == 27 and user,
               'time_ms': now - (count - i) * 240000, 'acknowledged': user}
        if chat == 3 and not user:
            row['agent'] = 1 + i % 3 % 2 + (1 if i % 7 == 0 else 0)
        if chat == 3 and user:
            row['read_by'] = [1, 2]
        if i % 11 == 4:
            row['reply_to'] = {'id': i, 'from': 'user', 'text': ASKS[i % 5]}
        out.append(row)
    if count:
        out.append({'id': count + 1, 'from': 'agent', 'text': 'Shall I publish this version?', 'urgent': False, 'time_ms': now - 60000, 'acknowledged': False,
                    'choices': ['Yes, publish it', 'Not yet'], **({'agent': 1} if chat == 3 else {})})
    return out


def store(name, body):
    with open('/tmp/pref.xml', 'w') as out:
        out.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n%s</map>\n" % body)
    adb('push', '/tmp/pref.xml', PREFS + name + '.xml')
    owner = sh('stat', '-c', '%u:%g', '/data/data/' + PKG).strip()
    sh('chown', owner, PREFS + name + '.xml')
    sh('chmod', '660', PREFS + name + '.xml')


def text(key, value):
    return '    <string name="%s">%s</string>\n' % (key, escape(value).replace('\n', '&#10;'))


def seed(counts, chat=0, **choices):
    sh('am', 'force-stop', PKG)
    for index, count in enumerate(counts):
        messages = rows(count, index)
        store(STORES[index], '    <long name="next" value="%d" />\n' % (len(messages) + 1) + text('rows', json.dumps(messages)))
    old = sh('cat', PREFS + 'settings.xml')
    tokens = ''.join(re.findall(r'    <string name="token\d?">[^<]*</string>\n', old))
    body = tokens + '    <int name="current_chat" value="%d" />\n    <boolean name="chat2_used" value="true" />\n    <boolean name="battery_card_hidden" value="true" />\n' % chat
    for key, value in choices.items():
        body += '    <boolean name="%s" value="%s" />\n' % (key, str(value).lower()) if isinstance(value, bool) else text(key, value)
    store('settings', body)


def start(*extra):
    sh('am', 'start', '-W', '-n', PKG + '/.MainActivity', *extra)
    time.sleep(6)


def install(apk):
    note('install', apk, adb('install', '-r', '-g', apk, timeout=240).strip()[-60:])
    sh('dumpsys', 'deviceidle', 'whitelist', '+' + PKG)
    start()


def swipe(left=True):
    a, b = ('950', '150') if left else ('150', '950')
    sh('input', 'swipe', a, '1300', b, '1300', '140')


def switching(name):
    """How long the screen stands still when chats of 300 messages are changed."""
    seed([300, 300, 300, 300], theme='night')
    start()
    skipped = []
    for turn in range(6):
        adb('logcat', '-c')
        swipe(left=turn % 2 == 0)
        time.sleep(7)
        found = [int(n) for n in re.findall(r'Skipped (\d+) frames', adb('logcat', '-d', '-s', 'Choreographer'))]
        skipped.append(sum(found))
    note(name, 'frames skipped at each change of chat (60 are one second):', skipped)
    film(name + '-switch', 8, lambda: (swipe(), time.sleep(3), swipe(False)))


def screens():
    for theme in ('day', 'night'):
        for chat in range(4):
            seed([14, 14, 14, 14], chat, theme=theme)
            start()
            shot('%s-chat%d' % (theme, chat + 1))
        seed([0, 0, 0, 0], theme=theme)
        start()
        shot(theme + '-empty')
    seed([14, 14, 14, 14], 0, theme='night')
    start()
    film('header-chat1', 10)
    tap('Menu')
    shot('night-menu')
    sh('input', 'keyevent', 'BACK')
    time.sleep(1)
    tap('Attach a file or mark urgent')
    shot('night-plus')
    sh('input', 'keyevent', 'BACK')
    time.sleep(1)
    tap('What changed', hold=900)
    shot('night-hold')
    sh('input', 'keyevent', 'BACK')
    time.sleep(1)
    sh('input', 'keyevent', 'BACK')
    time.sleep(1)
    shot('night-leave')
    tap('Stay')
    tap('Search this chat')
    sh('input', 'text', 'header')
    time.sleep(2)
    shot('night-search')
    sh('input', 'keyevent', 'BACK')
    sh('input', 'keyevent', 'BACK')
    time.sleep(1)
    seed([14, 14, 14, 14], 3, theme='night')
    start()
    film('header-together', 11)
    seed([200, 5, 5, 5], 0, theme='day')
    start()
    for _ in range(3):
        sh('input', 'swipe', '540', '900', '540', '1900', '200')
    time.sleep(1)
    shot('day-scrolled')
    for theme in ('day', 'night'):
        seed([14, 5, 5, 5], 0, theme=theme)
        start()
        for page in ('home', 'appearance', 'notifications', 'connection', 'running', 'files', 'attachments', 'updates', 'about', 'activity', 'vibration'):
            sh('am', 'start', '-W', '-n', PKG + '/.SettingsActivity', *([] if page == 'home' else ['--es', 'page', page]))
            time.sleep(1.5)
            shot('%s-settings-%s' % (theme, page))
            if page in ('home', 'appearance', 'connection'):
                sh('input', 'swipe', '540', '1900', '540', '500', '300')
                time.sleep(1)
                shot('%s-settings-%s-below' % (theme, page))
            sh('am', 'force-stop', PKG) if page == 'vibration' else sh('input', 'keyevent', 'BACK')
            time.sleep(.6)


def step(run, *args):
    try:
        run(*args)
    except Exception:
        note('FAILED', run.__name__, traceback.format_exc()[-700:])


adb('root')
time.sleep(4)
adb('wait-for-device')
sh('settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '1')
sh('wm', 'size', '1080x2400')
sh('wm', 'density', '480')
PUBLISHED = '/tmp/published.apk'
subprocess.run(['curl', '-sfL', '-o', PUBLISHED, 'https://github.com/cid0980/workspace-live-chat/releases/latest/download/Blossom-Bridge-arm64.apk'])
if os.path.exists(PUBLISHED):
    step(install, PUBLISHED)
    step(switching, 'published')
    adb('uninstall', PKG)
step(install, sys.argv[1])
adb('logcat', '-c')
step(switching, 'new')
step(screens)
crash = adb('logcat', '-d', '-b', 'crash')
note('crashes:', crash[-3000:] if PKG in crash else 'none')
