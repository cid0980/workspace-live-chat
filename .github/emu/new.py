"""Temporary: drives the released and the fixed build on an emulator. Not part of the app."""
import os
import re
import subprocess
import sys
import time

PKG = 'com.cid0980.workspacechat'
os.makedirs('shots', exist_ok=True)


def adb(*args):
    return subprocess.run(['adb', *args], capture_output=True, text=True).stdout


def shown():
    found = re.search(r'mInputShown=(\w+)', adb('shell', 'dumpsys', 'input_method'))
    return found.group(1) if found else '?'


def ui():
    for _ in range(5):
        adb('shell', 'rm', '-f', '/sdcard/ui.xml')
        adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml')
        xml = adb('shell', 'cat', '/sdcard/ui.xml')
        if '<node' in xml:
            return xml
        time.sleep(1)
    return ''


def bounds(pattern, xml):
    for node in re.findall(r'<node [^>]*>', xml):
        if re.search(pattern, node):
            return list(map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups()))
    return None


def tap(pattern):
    for _ in range(4):
        xml = ui()
        box = bounds(pattern, xml)
        if box:
            adb('shell', 'input', 'tap', str((box[0] + box[2]) // 2), str((box[1] + box[3]) // 2))
            return box
        time.sleep(2)
    shot('failed')
    sys.exit('not on screen: %s\n%s' % (pattern, ' '.join(re.findall(r'(?:text|content-desc)="([^"]+)"', xml))))


def shot(name):
    with open('shots/%s.png' % name, 'wb') as out:
        subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=out)


# The ongoing notification with two chats working, with messages and a task list from the app's own local server.
import json
import urllib.request

adb('shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '1')
adb('shell', 'wm', 'size', '1080x2400')
adb('shell', 'wm', 'density', '480')
print(adb('install', '-r', '-g', sys.argv[1]).strip())
adb('shell', 'dumpsys', 'deviceidle', 'whitelist', '+' + PKG)
adb('shell', 'am', 'start', '-W', '-n', PKG + '/.MainActivity')
time.sleep(10)
adb('forward', 'tcp:8765', 'tcp:8765')
token = re.search(r'name="token">([^<]+)<', adb('shell', 'run-as', PKG, 'cat', 'shared_prefs/settings.xml')).group(1)


def api(path, body):
    request = urllib.request.Request('http://127.0.0.1:8765' + path, data=json.dumps(body).encode(), method='POST')
    request.add_header('Authorization', 'Bearer ' + token)
    request.add_header('Content-Type', 'application/json')
    with urllib.request.urlopen(request, timeout=20) as answer:
        return answer.status


def box(label, pattern):
    found = bounds(pattern, ui())
    print('RESULT', label, found)
    return found


second = re.search(r'name="token2">([^<]+)<', adb('shell', 'run-as', PKG, 'cat', 'shared_prefs/settings.xml')).group(1)


def status(key, body):
    request = urllib.request.Request('http://127.0.0.1:8765/agent/status', data=json.dumps(body).encode(), method='POST')
    request.add_header('Authorization', 'Bearer ' + key)
    request.add_header('Content-Type', 'application/json')
    with urllib.request.urlopen(request, timeout=20) as answer:
        return answer.status


def drawer(name):
    adb('shell', 'cmd', 'statusbar', 'expand-notifications')
    time.sleep(3)
    shot(name + '-shade')
    # A downward drag on the notification opens it to its full height.
    found = bounds(r'text="(2 chats working|Run tests|Chat 1[^"]*)"', ui())
    print('RESULT', name, 'notification title at', found)
    if found:
        x, y = (found[0] + found[2]) // 2, (found[1] + found[3]) // 2
        adb('shell', 'input', 'swipe', str(x), str(y), str(x), str(y + 500), '300')
        time.sleep(2)
        shot(name + '-open')
    adb('shell', 'cmd', 'statusbar', 'collapse')
    time.sleep(2)


tasks = [{'text': 'Read your notes', 'state': 'done'}, {'text': 'Run tests', 'state': 'active'}, {'text': 'Publish the APK', 'state': 'pending'}]
print('RESULT chat 1 status', status(token, {'state': 'working', 'message': 'Running tests', 'tasks': tasks}))
time.sleep(3)
drawer('one-chat')
print('RESULT chat 2 status', status(second, {'state': 'working', 'message': 'Checking the layout on a small screen'}))
time.sleep(3)
drawer('two-chats')
