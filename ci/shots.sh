#!/bin/bash
# In ảnh màn hình ra nhật ký để xem lại, chỉ dùng ở nhánh thử.
adb pull /sdcard/shots /tmp/shots > /dev/null || exit 0
pip install -q pillow || exit 0
for f in /tmp/shots/*.png; do
  python3 -c "
import sys,io,base64
from PIL import Image
i=Image.open(sys.argv[1]).convert('RGB');i.thumbnail((1100,1100));b=io.BytesIO();i.save(b,'JPEG',quality=70)
t=base64.b64encode(b.getvalue()).decode()
n=sys.argv[1].split('/')[-1]
for k in range(0,len(t),4000): print('SHOT',n,t[k:k+4000])" "$f"
done
