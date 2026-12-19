"""Inspect a locally built, default release without connecting to any device."""
import re
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
apk = Path(sys.argv[1]) if len(sys.argv) == 2 else root / 'tv-app/ffalcon-leanback-probe.apk'
def check(condition, reason):
    if not condition:
        raise SystemExit(reason)

with zipfile.ZipFile(apk) as z:
    assets = sorted(f for f in z.namelist() if f.startswith('assets/'))
    check(assets == ['assets/app.js', 'assets/index.html', 'assets/style.css'],
          'Expected only three offline assets. Exclude local wallpapers for this check.')
    for name in z.namelist():
        data = z.read(name)
        for marker in ('PRIVATE KEY-----', 'BEGIN CERTIFICATE', 'category.HOME'):
            check(all(marker.encode(enc) not in data for enc in ('ascii','utf-16-le')),
                  'Unexpected certificate, key or HOME declaration')
        check(not re.search(rb'(?<![0-9a-f])[0-9a-f]{64}(?![0-9a-f])',data,re.I),
              'Unexpected embedded hex value')
    check(b'backdrop-filter' not in z.read('assets/style.css'), 'Unsupported CSS')
    js = z.read('assets/app.js')
    check(all(x not in js for x in (b'Bearer ',b'bridgeId',b'BRIDGE_ID_',b'data:image/')), 'Unexpected UI content')
java = (root / 'tv-app/src/MainActivity.java').read_text()
expected = set('control launchApp openSettings openHdmiSources openPs5 goStockHomeTemp getPrefs setPref getHomeState sendHomeAction sendHomeScene sendHomeRestore'.split())
check(set(re.findall(r'@JavascriptInterface public \w+ (\w+)',java)) == expected, 'Review JS bridge')
print('PASS: 3 assets, 12 bridge methods, no HOME category or flagged credential markers')
