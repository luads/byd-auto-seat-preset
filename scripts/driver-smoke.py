#!/usr/bin/env python3
"""Exercise a new emulator-only Live install. No seat, mirror or vehicle commands."""
import argparse
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser()
parser.add_argument('--serial', required=True)
serial = parser.parse_args().serial
package = 'dev.lua.seatpreset'

def adb(*args):
    return subprocess.check_output(['adb', '-s', serial, *args], timeout=25)

if not serial.startswith('emulator-') or adb('shell', 'getprop', 'ro.kernel.qemu').strip() != b'1':
    raise RuntimeError('Emulator only')

def start():
    adb('shell', 'am', 'force-stop', package)
    adb('shell', 'am', 'start', '-W', '-n', package+'/.MainActivity')

def control(text, click=True):
    xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty').split(b'</hierarchy>')[0]
    for el in ET.fromstring(xml+b'</hierarchy>').iter('node'):
        if el.get('text', '').strip() == text:
            if click:
                x, y, endx, endy = map(int, re.findall(r'\d+', el.get('bounds')))
                adb('shell', 'input', 'tap', str((x+endx)//2), str((y+endy)//2))
                time.sleep(.25)
            return
    raise AssertionError('Missing '+text)

def document():
    raw=adb('exec-out', 'run-as', package, 'cat', 'files/presets.json')
    if b'No such file or directory' in raw:
        return {'schema':1, 'favourites':['driver-one','driver-two'], 'presets':[
            {'id':'driver-one','name':'Driver 1'}, {'id':'driver-two','name':'Driver 2'}]}
    return json.loads(raw)

start()
control('Driver setup')
initial = document()
assert all('position' not in p and 'cabin' not in p for p in initial['presets']), 'Use a fresh emulator'
control('Android Auto')
control('Apply after loading the seat')
control('Save')
saved = document()
first = next(p for p in saved['presets'] if p['id']==saved['favourites'][0])
assert first['cabin'] == {'projection':'ANDROID', 'afterSeat':True}
control('Apply')
control('Cancel')
start()
control('Driver setup')
control('Apply')
control('Apply now')
control('Select P and apply the parking brake.', False)
assert document()==saved
control('CarPlay')
control('Back')
control('Discard')
assert document()==saved
control('Driver setup')
control('Leave as is')
control('Save')
assert document()==initial
print('PASS: driver setup save, opt-in, restart, cancel, no park evidence, discard, reset')
