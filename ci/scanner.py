"""Máy scan eSCL giả: lần hỏi đầu báo bận, lần sau trả ảnh."""
import os
from http.server import BaseHTTPRequestHandler, HTTPServer
JPEG = open(os.path.join(os.path.dirname(__file__), 'scan.jpg'), 'rb').read()
asked = 0
class H(BaseHTTPRequestHandler):
    def send(self, code, body=b'', **head):
        self.send_response(code)
        for k, v in head.items(): self.send_header(k, v)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        global asked
        if self.path == '/eSCL/ScannerCapabilities':
            return self.send(200, b'<scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3508</scan:MaxHeight>')
        if self.path == '/eSCL/ScanJobs/7/NextDocument':
            asked += 1
            return self.send(503) if asked == 1 else self.send(200, JPEG)
        self.send(404)
    def do_POST(self):
        body = self.rfile.read(int(self.headers['Content-Length']))
        if self.path != '/eSCL/ScanJobs' or b'<pwg:InputSource>Platen' not in body: return self.send(400)
        self.send(201, Location='http://printer.local/eSCL/ScanJobs/7')
HTTPServer(('', 8633), H).serve_forever()
