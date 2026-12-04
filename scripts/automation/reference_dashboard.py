"""Read-only real-Desk acceptance checks at mobile, tablet and desktop widths."""
import os
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

APP = Path(__file__).resolve().parents[2] / "baobab-apps/python-rpa-selenium"
with sync_playwright() as pw:
    browser = pw.chromium.launch(headless=True, executable_path=os.environ.get('BAOBAB_BOT_BROWSER'))
    context = browser.new_context()
    page = context.new_page()
    page.goto('http://127.0.0.1:4200/login')
    page.locator('#login-tenant').fill(os.environ.get('BAOBAB_TENANT','default'))
    page.locator('#login-username').fill(os.environ['BAOBAB_BOT_USERNAME'])
    page.locator('#login-password').fill(os.environ['BAOBAB_BOT_PASSWORD'])
    page.get_by_role('button',name='Sign in',exact=True).click()
    page.wait_for_url('**/desk/**')
    page.goto('http://127.0.0.1:4200/desk/automation')
    expect(page.locator('tbody tr').first).to_be_visible()
    for width,height in [(390,844),(390,600),(768,1024),(1440,1000)]:
        page.set_viewport_size({'width':width,'height':height})
        expect(page.get_by_text('Total runs',exact=True)).to_be_visible()
        page.locator('tbody tr td:nth-child(2)').first.click()
        expect(page.locator('aside[aria-label="Run details"]')).to_be_visible()
        page.get_by_role('button',name='Close run details').click()
        expect(page.locator('aside[aria-label="Run details"]')).to_have_count(0)
        page.get_by_role('button',name='Open run details').click()
        page.get_by_role('button',name='Close run details').focus()
        page.keyboard.press('Escape')
        expect(page.locator('aside[aria-label="Run details"]')).to_have_count(0)
        page.get_by_role('button',name='New run',exact=True).click()
        expect(page.locator('[name=instanceKey]')).to_be_visible()
        page.get_by_role('button',name='New run',exact=True).click()
        page.get_by_role('button',name='bots',exact=True).click()
        expect(page.get_by_role('heading',name='Registered bots')).to_be_visible()
        expect(page.get_by_text('External Python',exact=True).first).to_be_visible()
        page.get_by_role('button',name='workers',exact=True).click()
        expect(page.get_by_role('heading',name='Connected external workers')).to_be_visible()
        expect(page.get_by_text('Browser Demo / Playwright',exact=True).first).to_be_visible()
        page.get_by_role('button',name='runs',exact=True).click()
        page.get_by_role('button',name='Next',exact=True).scroll_into_view_if_needed()
        expect(page.get_by_role('button',name='Next',exact=True)).to_be_visible()
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), f'Overflow at {width}'
        page.screenshot(path=str(APP/'.demo'/f'dashboard-{width}-{height}.png'),full_page=True)
        print(f'PASS dashboard {width}px: metrics, full-row selection, collapse/reopen, Escape, forms, bots/workers, pagination, no document overflow',flush=True)
    context.close()
    browser.close()
