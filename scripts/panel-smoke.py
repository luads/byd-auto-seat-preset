#!/usr/bin/env python3
"""Non-actuating Android 11 Live check on a dedicated emulator with Home panel already enabled."""
import argparse
import json
import subprocess
import time

parser = argparse.ArgumentParser()
parser.add_argument('--serial', required=True)
serial = parser.parse_args().serial
pkg = 'dev.lua.seatpreset'
setting = 'sys.share.gpack.agent.data'

def adb(*args):
    return subprocess.check_output(['adb', '-s', serial, *args], timeout=20).decode()

if not serial.startswith('emulator-') or adb('shell', 'getprop', 'ro.kernel.qemu').strip() != '1':
    raise RuntimeError('Emulator only')
if pkg+'/' not in adb('shell','settings','get','secure','enabled_accessibility_services'):
    raise RuntimeError('Set up Home panel in Live first')
original = adb('shell','settings','get','global',setting).strip()
allowed = ['null'] + [json.dumps({'gearMode': v},separators=(',',':')) for v in range(1,5)]
if original not in allowed:
    raise RuntimeError('Use a dedicated emulator without vehicle data')

def gear(value):
    if value=='null':
        adb('shell','settings','delete','global',setting)
    else:
        adb('shell',f"settings put global {setting} '{value}'")

def panel(visible):
    # UiAutomator temporarily unbinds the very service under test. Observe actual windows instead.
    limit = time.monotonic()+8
    stable = 0
    while time.monotonic()<limit:
        windows=adb('shell','dumpsys','window','windows')
        shown=f'package={pkg} appop=SYSTEM_ALERT_WINDOW' in windows
        stable=stable+1 if shown==visible else 0
        if stable>=4:
            return
        time.sleep(.3)
    raise AssertionError('Expected panel visible='+str(visible))

try:
    gear(allowed[1])
    for _ in range(3):
        adb('shell','am','start','-W','-n',pkg+'/.MainActivity')
        panel(False)
        adb('shell','input','keyevent','3')
        panel(True)
    for value in (allowed[4],'null'):
        gear(value)
        panel(False)
        gear(allowed[1])
        panel(True)
    adb('shell','cmd','statusbar','expand-settings')
    try:
        panel(False)
    finally:
        adb('shell','cmd','statusbar','collapse')
    panel(True)
    adb('shell','input','keyevent','223')
    time.sleep(2)
    adb('shell','input','keyevent','224')
    adb('shell','wm','dismiss-keyguard')
    panel(True)
    print('PASS: Home, app, D, missing gear, P, notification shade and wake')
finally:
    gear(original)
