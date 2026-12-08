"""Verify the final APK against the independently downloaded v1.0.1 release asset."""
import os
from pathlib import Path
import re
import subprocess
import sys

# Aura.Music-v1.0.1.apk: file SHA-256 cf55492f77b26283906ad1045fddfa12f6a4dd329e1c0679210051d92981dde1.
# Its embedded versionName is 1.0. Refresh these pins from the last public APK before each release.
SIGNER = '621cf8aedaac68f7eb60ddd6ab76405d058a2ae83124c5a6ff5bbc18c280706b'
PACKAGE = 'com.aura.music'
PREVIOUS_CODE = 1
PREVIOUS_TAG = (1, 0, 1)


def check(certificates, badging, tag):
    fingerprints = re.findall(r'^.*?certificate SHA-256 digest:\s*([0-9a-fA-F]+)\s*$', certificates, re.M)
    if not re.fullmatch('[0-9a-f]{64}', SIGNER) or {s.lower() for s in fingerprints} != {SIGNER}:
        raise ValueError('Missing or unexpected APK signer')
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if not package or package[1] != PACKAGE or int(package[2]) <= PREVIOUS_CODE:
        raise ValueError('Package or versionCode is not an update to the previous release')
    if not re.fullmatch(r'v\d+\.\d+(?:\.\d+)?', tag) or tag != 'v' + package[3]:
        raise ValueError('Tag does not match embedded versionName')
    if tuple(map(int, tag[1:].split('.'))) <= PREVIOUS_TAG:
        raise ValueError('Version tag does not advance the last public release')


if __name__ == '__main__':
    tools, apk, tag = sys.argv[1:]
    signer = Path(tools) / ('apksigner.bat' if os.name == 'nt' else 'apksigner')
    aapt = Path(tools) / ('aapt.exe' if os.name == 'nt' else 'aapt')
    certs = subprocess.check_output([signer, 'verify', '--print-certs', apk], text=True)
    metadata = subprocess.check_output([aapt, 'dump', 'badging', apk], text=True, encoding='utf-8')
    check(certs, metadata, tag)
