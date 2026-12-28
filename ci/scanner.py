"""Máy scan eSCL giả: lần hỏi đầu báo bận, lần sau trả ảnh."""
import os
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
JPEG = open(os.path.join(os.path.dirname(__file__), 'scan.jpg'), 'rb').read()
asked = 0
done = True   # lệnh trước đã được hỏi hết trang chưa
busy = 0
class H(BaseHTTPRequestHandler):
    def send(self, code, body=b'', **head):
        self.send_response(code)
        for k, v in head.items(): self.send_header(k, v)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        global asked, done
        if self.path == '/eSCL/ScannerCapabilities':
            return self.send(200, b'<scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3508</scan:MaxHeight><scan:XResolution>100</scan:XResolution><scan:XResolution>300</scan:XResolution><scan:XResolution>600</scan:XResolution>')
        if self.path == '/eSCL/ScanJobs/7/NextDocument':
            asked += 1
            if asked == 1: return self.send(503)
            if asked == 2: return self.send(200, JPEG)
            done = True
            return self.send(404)
        self.send(404)
    def do_POST(self):
        global asked, done, busy
        body = self.rfile.read(int(self.headers['Content-Length']))
        if self.path == '/slow':  # máy in im lặng, không trả lời
            time.sleep(60)
            return self.send(200)
        if self.path != '/eSCL/ScanJobs' or b'<pwg:InputSource>Platen' not in body: return self.send(400)
        if not done: return self.send(503)  # chưa hỏi hết trang cũ thì từ chối lệnh mới
        busy += 1
        if busy == 2: return self.send(503)  # thanh quét đang chạy về
        asked, done = 0, False
        self.send(201, Location='http://printer.local/eSCL/ScanJobs/7')
ThreadingHTTPServer(('', 8633), H).serve_forever()
