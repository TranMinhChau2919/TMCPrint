#!/bin/bash
# Hai máy in giả: một máy chỉ nhận URF, một máy chỉ nhận PWG Raster.
sudo apt-get update -qq && sudo apt-get install -y -qq cups-ipp-utils libcups2-dev libcupsimage2-dev avahi-daemon > /dev/null
sudo systemctl start avahi-daemon || true
mkdir -p /tmp/urf /tmp/pwg /tmp/queue /tmp/cancel
gcc ci/readraster.c -o /tmp/readraster -lcupsimage -lcups
for t in "8631 urf image/urf" "8632 pwg image/pwg-raster" "8634 queue image/urf" "8635 cancel image/urf"; do
  set -- $t
  nohup ippeveprinter -v -k -p $1 -d /tmp/$2 -f $3 -r off "Test $2" > /tmp/$2.log 2>&1 &
done
nohup python3 ci/scanner.py > /tmp/scanner.log 2>&1 &
sleep 3
for p in 8631 8632; do ipptool -tv ipp://localhost:$p/ipp/print get-printer-attributes.test 2>&1 | grep -E "urf-supported|raster-document-resolution|document-format-supported|printer-resolution-supp|print-quality-supp" | sed 's/^/PRINTER /'; done
