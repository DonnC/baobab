"""Browser acceptance checks and screenshots on the CLI-owned import review site."""
import json
import base64
import uuid
import time
from pathlib import Path
from urllib.request import Request, urlopen


def check_import_desk(workspace):
    from playwright.sync_api import sync_playwright, expect
    state = json.loads((workspace.state_dir / "engine.json").read_text())
    root = Path(state["log_path"]).parent.resolve()
    if root.parent != (workspace.config_dir / "test-runs").resolve() or not (root / "review.json").is_file():
        raise ValueError("Start an isolated review with baobab test import --review first")
    identity = Request("http://127.0.0.1:8080/api/testing/identity", headers={"Authorization": "Basic " + base64.b64encode(b"developer-client:developer-secret").decode()})
    with urlopen(identity, timeout=10) as response:
        if json.load(response).get("runId") != root.name:
            raise ValueError("Review server identity does not match the owned workspace")
    evidence = root / ("desk-import-" + uuid.uuid4().hex[:8])
    evidence.mkdir()
    suffix = uuid.uuid4().hex[:6]
    projects = evidence / "projects.csv"
    projects.write_text("project_name,start_date,status,description\n"
                        f"Office move {suffix},2026-12-06,Planning,Prepare the new office\n"
                        f"Website launch {suffix},2026-12-10,Planning,Publish the refreshed website\n"
                        f"Year-end review {suffix},2026-12-15,Planning,Review delivery and outcomes\n")
    steps = []
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        page = browser.new_page(viewport={"width": 1440, "height": 1000}, device_scale_factor=1.25)
        page_errors = []
        page.on("pageerror", lambda error: page_errors.append(str(error)))
        try:
            page.goto("http://127.0.0.1:4200/login")
            page.locator("#login-tenant").fill("default")
            page.locator("input[name=email]").fill("developer@baobab.local")
            page.locator("input[name=password]").fill("developer-secret")
            page.get_by_role("button", name="Sign in", exact=True).click()
            page.wait_for_url("**/desk/**", timeout=30000)
            page.goto("http://127.0.0.1:4200/desk/imports/Project")
            expect(page.get_by_role("heading", name="Import Project", exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "01-upload.png"))
            with page.expect_download() as template_download:
                page.get_by_role("button", name="Download template", exact=True).click()
            template_path=evidence / "project-template.csv"
            template_download.value.save_as(str(template_path))
            import csv
            with template_path.open(newline="") as source:
                assert len(list(csv.reader(source))) == 4, "Template must contain three sample records"
            transfer=page.evaluate_handle("({name,text}) => { const files=new DataTransfer(); files.items.add(new File([text],name,{type:'text/csv'})); return files; }", {"name":"projects.csv","text":projects.read_text()})
            page.get_by_text("Drop a CSV or Excel file here",exact=True).locator("..").dispatch_event("drop",{"dataTransfer":transfer})
            expect(page.get_by_text("projects.csv",exact=True)).to_be_visible()
            page.get_by_role("button", name="Upload", exact=True).click()
            expect(page.get_by_label("Map project_name", exact=True)).to_be_visible(timeout=30000)
            expect(page.get_by_role("heading",name="File preview",exact=True)).to_be_visible()
            expect(page.get_by_text("First 3 of 3 records",exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "02-mapping.png"))
            page.get_by_role("button", name="Check file", exact=True).click()
            expect(page.get_by_role("button", name="Start checked import", exact=True)).to_be_enabled(timeout=30000)
            page.screenshot(path=str(evidence / "03-preview.png"))
            page.get_by_role("button", name="Start checked import", exact=True).click()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            expect(page.locator("tbody").get_by_text("Success", exact=False)).to_have_count(3)
            page.screenshot(path=str(evidence / "04-project-results.png"))
            steps.append({"document": "Project", "url": page.url, "rows": 3})
            tasks = evidence / "tasks.csv"
            tasks.write_text("subject,project,priority,due_date\n"
                             f"Book transport,Office move {suffix},High,2026-12-12\n"
                             f"Pack equipment,Office move {suffix},Medium,2026-12-13\n"
                             f"Review page copy,Website launch {suffix},High,2026-12-14\n")
            page.goto("http://127.0.0.1:4200/desk/imports/Task")
            page.locator("input[type=file]").set_input_files(str(tasks))
            page.get_by_role("button", name="Upload", exact=True).click()
            expect(page.get_by_label("Map subject", exact=True)).to_be_visible(timeout=30000)
            page.get_by_role("button", name="Check file", exact=True).click()
            expect(page.get_by_role("button", name="Start checked import", exact=True)).to_be_enabled(timeout=30000)
            page.get_by_role("button", name="Start checked import", exact=True).click()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "05-task-results.png"))
            steps.append({"document": "Task", "url": page.url, "rows": 3})
            # The completed run remains available after a full page reload.
            page.reload()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            expect(page.get_by_role("link",name="Background job",exact=True)).to_be_visible()
            page.get_by_role("link",name="Background job",exact=True).click()
            page.wait_for_url("**/desk/app/BackgroundJob/**",timeout=30000)
            page.locator("app-background-jobs").wait_for(timeout=30000)
            expect(page.get_by_role("heading",name="Job details",exact=True)).to_be_visible()
            expect(page.get_by_text("Completed",exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "06-background-job.png"))
            workspace_job_url=page.url
            page.get_by_role("link",name="Default document view",exact=True).click()
            expect(page).to_have_url(__import__('re').compile(r"/desk/documents/BackgroundJob/"))
            expect(page.locator("app-document-view app-vant-wrapper")).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "06b-default-job-document.png"))
            page.get_by_role("link",name="Workspace view",exact=True).click()
            expect(page).to_have_url(workspace_job_url)
            page.goto("http://127.0.0.1:4200/desk/documents/BackgroundJob")
            expect(page.locator("app-list-view tbody tr").first).to_be_visible(timeout=30000)
            expect(page.locator("app-list-view tbody tr a").first).to_have_attribute("href",__import__('re').compile(r"/desk/documents/BackgroundJob/"))
            designer=page.get_by_role("link",name="Design this form",exact=True)
            if designer.count():
                expect(designer).to_have_attribute("href",__import__('re').compile(r"/desk/documents/BackgroundJob/new\?mode=dev"))
            page.screenshot(path=str(evidence / "06c-default-job-list.png"))
            steps.append({"document":"BackgroundJob","case":"default document/list escape and workspace return","url":page.url})
            page.goto("http://127.0.0.1:4200/desk/imports/Task")
            invalid=evidence / "invalid-tasks.csv"
            invalid.write_text("subject,due_date\nInvalid date,not-a-date\n")
            page.locator("input[type=file]").set_input_files(str(invalid))
            page.get_by_role("button",name="Upload",exact=True).click()
            expect(page.get_by_label("Map subject",exact=True)).to_be_visible(timeout=30000)
            page.get_by_role("button",name="Check file",exact=True).click()
            expect(page.get_by_text("Import needs attention",exact=True).first).to_be_visible(timeout=30000)
            expect(page.get_by_role("button",name="Download errors — attention required",exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "07-error-alert.png"))
            with page.expect_download() as error_download:
                page.get_by_role("button",name="Download errors — attention required",exact=True).click()
            error_path=evidence / "row-errors.csv";error_download.value.save_as(str(error_path))
            assert "Due Date" in error_path.read_text(), "Error report must explain the failing field"
            steps.append({"document":"Task","case":"invalid date popup and highlighted error download","url":page.url})
            request=Request("http://127.0.0.1:8080/api/testing/jobs/review",data=b"",headers=dict(identity.headers),method="POST")
            with urlopen(request,timeout=20) as response:
                review_jobs=json.load(response)["jobs"]
            # Wait on the server before opening the manual-refresh workspace.
            for attempt in range(150):
                request=Request("http://127.0.0.1:8080/api/document/BackgroundJob/"+review_jobs[31],headers=dict(identity.headers))
                with urlopen(request,timeout=10) as response: status=json.load(response).get("status")
                if status == "Failed": break
                time.sleep(0.2)
            assert status == "Failed", "Review failure job did not complete"
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob/"+review_jobs[31])
            expect(page.get_by_role("heading",name="Failure details",exact=True)).to_be_visible(timeout=30000)
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob")
            expect(page.get_by_role("heading",name="Background Jobs",exact=True)).to_be_visible()
            expect(page.get_by_text("Chunked task 1",exact=True)).to_be_visible(timeout=30000)
            expect(page.get_by_role("button",name="Auto-refresh on",exact=True)).to_have_count(0)
            page.screenshot(path=str(evidence / "08-jobs-list.png"))
            expect(page.locator("tbody tr")).to_have_count(25)
            first_job_href=page.locator("tbody tr a").first.get_attribute("href")
            page.get_by_role("button",name="Next page",exact=True).click()
            expect(page).to_have_url(__import__('re').compile(r"page=2"))
            expect(page.locator("tbody tr a").first).not_to_have_attribute("href",first_job_href)
            page.screenshot(path=str(evidence / "09-jobs-page-two.png"))
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob/"+review_jobs[28])
            expect(page.get_by_role("heading",name="Failure details",exact=True)).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "10-job-failure.png"))
            request=Request("http://127.0.0.1:8080/api/document/BackgroundJob?job_class=backgroundJobReview&limit=200&order_by=created_at&order=desc",headers=dict(identity.headers))
            with urlopen(request,timeout=20) as response:
                candidates=json.load(response)
            progressing=next((job["name"] for job in candidates if 0 < int(job.get("progress") or 0) < 100),review_jobs[32])
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob/"+progressing)
            expect(page.get_by_role("heading",name="Job details",exact=True)).to_be_visible()
            expect(page.get_by_role("progressbar",name="Job progress")).to_be_visible()
            for attempt in range(40):
                request=Request("http://127.0.0.1:8080/api/document/BackgroundJob/"+progressing,headers=dict(identity.headers))
                with urlopen(request,timeout=10) as response: progress=json.load(response).get("progress",0)
                if progress: break
                time.sleep(0.2)
            page.get_by_role("button",name="Refresh jobs",exact=True).click()
            expect(page.get_by_role("progressbar",name="Job progress")).not_to_have_attribute("value","0",timeout=20000)
            page.screenshot(path=str(evidence / "11-job-progress.png"))
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob/"+review_jobs[0])
            expect(page.get_by_role("heading",name="Result",exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "12-job-result.png"))
            page.goto("http://127.0.0.1:4200/desk/app/BackgroundJob/"+review_jobs[32])
            page.get_by_role("link",name="Default document view",exact=True).click()
            expect(page.locator("app-document-view app-vant-wrapper")).to_be_visible(timeout=30000)
            assert page.locator("app-vant-wrapper input, app-vant-wrapper textarea, app-vant-wrapper select").evaluate_all("inputs => inputs.every(input => input.disabled || input.readOnly)"), "Server-owned form controls must be read-only"
            expect(page.get_by_role("button",name="Save",exact=True)).to_have_count(0)
            values=page.locator("app-vant-wrapper input").evaluate_all("inputs => inputs.map(input => input.value)")
            assert "reports" in values or page.get_by_text("reports",exact=True).count(), "Default form must display custom queue names"
            page.screenshot(path=str(evidence / "13-default-custom-queue.png"))
            page.goto("http://127.0.0.1:4200/desk/app/ExceptionLog")
            expect(page.get_by_role("heading",name="Exception Logs",exact=True)).to_be_visible()
            expect(page.locator("app-exception-logs tbody tr a").first).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "14-exceptions-list.png"))
            page.locator("app-exception-logs tbody tr a").first.click()
            expect(page.get_by_role("heading",name="Exception details",exact=True)).to_be_visible()
            expect(page.get_by_role("heading",name="Stack trace",exact=True)).to_be_visible()
            expect(page.get_by_role("heading",name="Original captured context",exact=True)).to_be_visible()
            expect(page.get_by_role("button",name="Save",exact=True)).to_have_count(0)
            page.screenshot(path=str(evidence / "15-exception-details.png"))
            page.get_by_role("link",name="Default document view",exact=True).click()
            expect(page.locator("app-document-view app-vant-wrapper")).to_be_visible(timeout=30000)
            expect(page.get_by_role("button",name="Save",exact=True)).to_have_count(0)
            page.screenshot(path=str(evidence / "16-default-exception.png"))
            steps.append({"document":"ExceptionLog","case":"manual summary/detail view, read-only default form","url":page.url})
            steps.append({"document":"BackgroundJob","case":"36 real simulated queue executions, server paging, results, failed and chunked details","url":page.url})
            if page_errors:
                raise ValueError("Desk raised a browser error; see browser-errors.json")
            (evidence / "result.json").write_text(json.dumps({"passed": True, "steps": steps}, indent=2) + "\n")
        except BaseException:
            page.screenshot(path=str(evidence / "failure.png"))
            (evidence / "browser-errors.json").write_text(json.dumps(page_errors))
            raise
        finally:
            browser.close()
    return evidence
