"""Built Desk against the real isolated Spring test server. No mocked automation API responses."""
import os
import json
import threading
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from playwright.sync_api import sync_playwright, expect

root = Path(__file__).resolve().parents[2]
assets = root / 'baobab-client/dist/baobab-client/browser'
assert (assets / 'index.html').is_file(), 'Build Desk before this opt-in browser check'


class Proxy(SimpleHTTPRequestHandler):
    extensions_map = {**SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript', '.mjs': 'text/javascript', '.css': 'text/css'}
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(assets), **kwargs)

    def do_GET(self):
        if self.path.startswith('/api/'):
            self.proxy()
            return
        if self.path.startswith(('/desk', '/login')):
            self.path = '/index.html'
        super().do_GET()

    def do_POST(self):
        if not self.path.startswith('/api/'):
            self.send_error(404)
            return
        self.proxy(self.rfile.read(int(self.headers.get('Content-Length', 0))))

    def proxy(self, data=None):
        # Test-only reverse proxy supplies an ephemeral identity; no token reaches assets or external fonts.
        headers = {k: v for k, v in self.headers.items() if k.lower() not in {'host', 'connection', 'origin', 'referer', 'accept-encoding', 'content-length'}}
        headers.update(Authorization='Bearer ' + os.environ['AUTOMATION_TEST_TOKEN'])
        headers['X-Baobab-Tenant'] = os.environ['AUTOMATION_TEST_TENANT']
        request = Request(os.environ['AUTOMATION_TEST_URL'] + self.path, data=data, headers=headers, method=self.command)
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as failure:
            response = failure
        with response:
            body = response.read()
            self.send_response(response.status)
            self.send_header('Content-Type', response.headers.get('Content-Type', 'application/json'))
            self.end_headers()
            self.wfile.write(body)

    def log_message(self, *args):
        pass


server = ThreadingHTTPServer(('127.0.0.1', 0), Proxy)
thread = threading.Thread(target=server.serve_forever, daemon=True)
thread.start()
try:
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=os.environ.get('BAOBAB_TEST_BROWSER'))
        context = browser.new_context()
        context.add_init_script("localStorage.setItem('baobab.request-context', " + json.dumps(json.dumps({'tenantId': os.environ['AUTOMATION_TEST_TENANT']})) + ");")
        for width, height in [(390, 844), (768, 1024), (1440, 1000)]:
            page = context.new_page()
            page.on('pageerror', lambda error: print('Desk page error:', error, flush=True))
            page.on('console', lambda message: print('Desk console:', message.text, flush=True) if message.type == 'error' else None)
            page.set_viewport_size({'width': width, 'height': height})
            page.goto(f'http://127.0.0.1:{server.server_port}/desk/automation')
            try:
                expect(page.get_by_role('heading', name='Automation', exact=True)).to_be_visible(timeout=30_000)
            except Exception:
                print('Desk final URL:', page.url, 'Body:', page.locator('body').inner_text()[:1000], flush=True)
                raise
            row = page.locator('tbody button').filter(has_text='real-http').first
            expect(row).to_be_visible(timeout=30_000)
            row.click()
            expect(page.get_by_role('heading', name='real-http', exact=True)).to_be_visible()
            page.get_by_role('button', name='New run', exact=True).click()
            page.locator('[name=workflow]').select_option('real-http@1')
            page.locator('[name=instanceKey]').fill(f'desk-smoke-{width}')
            page.locator('[name=input]').fill('{"customer":"synthetic"}')
            page.get_by_role('button', name='Submit', exact=True).click()
            expect(page.locator('[name=instanceKey]')).to_have_count(0)
            detail = page.locator('app-automation aside')
            run_id = detail.locator('p.font-mono').inner_text()
            for attempt in range(100):
                request = Request(os.environ['AUTOMATION_TEST_URL'] + '/api/automation/runs/' + run_id, headers={
                    'Authorization': 'Bearer ' + os.environ['AUTOMATION_TEST_TOKEN'],
                    'X-Baobab-Tenant': os.environ['AUTOMATION_TEST_TENANT'],
                    'X-Baobab-Automation-Protocol': 'experimental-1'})
                with urlopen(request, timeout=30) as response:
                    state = json.load(response)
                if state['node'] == 'external' and state['state'] == 'READY':
                    break
                time.sleep(0.05)
            else:
                raise AssertionError(f'Native dispatch did not reach the external node: {state["state"]}')
            page.get_by_role('button', name='Refresh automation').click()
            for label, expected in [('Pause', 'PAUSED'), ('Resume', 'READY'), ('Stop', 'STOPPED')]:
                detail.get_by_role('button', name=label, exact=True).click()
                detail.get_by_role('button', name='Confirm', exact=True).click()
                expect(detail.get_by_text(expected, exact=True)).to_be_visible()
            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), f'Overflow at {width}'
            if width < 768:
                assert page.locator('app-sidebar > aside').bounding_box()['width'] <= 64, 'Sidebar crowds the mobile workspace'
            page.get_by_role('button', name='Next', exact=True).scroll_into_view_if_needed()
            expect(page.get_by_role('button', name='Next', exact=True)).to_be_visible()
            artifacts = root / '.baobab/automation-test-artifacts'
            artifacts.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=str(artifacts / f'desk-{width}.png'), full_page=True)
            page.close()
        context.close()
        browser.close()
finally:
    server.shutdown()
    server.server_close()
    thread.join(timeout=5)
print('Desk verified on mobile, tablet and desktop against the real automation API')
