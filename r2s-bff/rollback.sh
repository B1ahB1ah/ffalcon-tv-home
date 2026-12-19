#!/bin/sh
# Run locally on OpenWrt. Preserve keys, rules and unrelated services.
set -eu
init=/etc/init.d/tv-home-bff
if [ -x "$init" ]; then
    "$init" disable || true
    "$init" stop || true
    sleep 1
fi
if netstat -lnt | grep -q ':8790 '; then echo "8790 busy, retaining firewall"; exit 1; fi
echo "BFF stopped. Keep the input filter until the service is removed."
