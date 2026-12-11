#!/usr/bin/env bash
set -euo pipefail

# Run once on the VPS as root. Existing R2 or Linux releases are not moved.
install -d -o root -g www-data -m 2750 /var/lib/lychee-vpn
install -d -o vpn-backend -g www-data -m 2750 /var/lib/lychee-vpn/apk
install -d -o vpn-backend -g vpn-backend -m 0700 /var/lib/lychee-vpn/apk/.uploads
