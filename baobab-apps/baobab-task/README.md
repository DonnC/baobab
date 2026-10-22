# baobab-task


```
to show the links or db relations part on a document. Kindly use the example task app we have to include these
1. assume a project has a direct Task to it
2. a task has many sub task items

I need to see how the core generates this and makes use of this. Also give realistic logic in project and task services and also a realistic hook along these lines.
Also add example logic where, a service/hook adds a comment to a project and or add a file to a task.
```

`baobab-task` is the reference example of what a real Baobab app should look like during v1:

- metadata in `src/main/resources/baobab/metadata`
- generated private documents in `document/_*.java`
- developer-owned public documents in `document/*.java`
- typed services in `service/`
- structured document lifecycle listeners in `hooks/`
- annotation-driven extension hooks in `hooks/`

The hook examples intentionally show both supported styles:

- core blocking document lifecycle logic with shared-state handoff:
  `ProjectDocumentListener` and `TaskDocumentListener`
- sync validation extension hook: `TimesheetHooks`
- async fire-and-forget extension hooks: `TaskHooks` and `ProjectHooks`

In this sample:

- the document listeners own lifecycle defaults, relation-aware validation, and cross-phase shared state
- the annotated hooks stay as lighter extension points for notifications and tenant activity
- child table rows are manipulated directly through the generated relation list on the document, not through document helper methods

## Client Script
Example client script logic for `Project` and `Task` documents.
```js
{"script":"function buildOpsTerminalHtml() {\r\n  return `\r\n    <section style=\"background:#050816;border:1px solid #1f2937;border-radius:16px;padding:20px;color:#d1fae5;font-family:Consolas,Monaco,'Courier New',monospace;box-shadow:0 20px 50px rgba(0,0,0,.35);\">\r\n      <div style=\"display:flex;justify-content:space-between;align-items:center;gap:16px;margin-bottom:16px;\">\r\n        <div>\r\n          <div style=\"font-size:12px;letter-spacing:.25em;text-transform:uppercase;color:#6ee7b7;\">Terminal Control</div>\r\n          <h2 style=\"margin:6px 0 0;font-size:24px;color:#ecfdf5;\">Operations Runtime Console</h2>\r\n        </div>\r\n        <div style=\"display:flex;gap:8px;flex-wrap:wrap;\">\r\n          <span style=\"padding:6px 10px;border-radius:999px;background:#052e16;color:#86efac;border:1px solid #166534;\">● Connected</span>\r\n          <span style=\"padding:6px 10px;border-radius:999px;background:#172554;color:#93c5fd;border:1px solid #1d4ed8;\">Cluster A</span>\r\n          <span style=\"padding:6px 10px;border-radius:999px;background:#3f1d0b;color:#fdba74;border:1px solid #c2410c;\">3 Active Jobs</span>\r\n        </div>\r\n      </div>\r\n\r\n      <div style=\"display:grid;grid-template-columns:2fr 1fr;gap:18px;\">\r\n        <div style=\"background:#000;border:1px solid #14532d;border-radius:12px;padding:16px;min-height:280px;overflow:auto;\">\r\n          <div style=\"color:#22c55e;\">baobab@ops:~$ systemctl status task-runtime</div>\r\n          <div style=\"color:#4ade80;margin-top:8px;\">[ OK ] Realtime channel connected</div>\r\n          <div style=\"color:#4ade80;\">[ OK ] Scheduler heartbeat stable</div>\r\n          <div style=\"color:#facc15;\">[WARN] Queue depth above threshold: 18</div>\r\n          <div style=\"color:#38bdf8;\">[INFO] Last sync: 2026-07-13 10:42:12</div>\r\n          <div style=\"color:#22c55e;margin-top:12px;\">baobab@ops:~$ tail -f /var/log/baobab/runtime.log</div>\r\n          <div style=\"color:#86efac;\">TaskRuntime started successfully</div>\r\n          <div style=\"color:#86efac;\">Worker pool size: 8</div>\r\n          <div style=\"color:#fca5a5;\">Request timeout detected on node-3</div>\r\n          <div style=\"color:#d1fae5;\">Awaiting next operator command...</div>\r\n        </div>\r\n\r\n        <div style=\"display:flex;flex-direction:column;gap:12px;\">\r\n          <button id=\"ops-start\" style=\"display:flex;align-items:center;justify-content:center;gap:10px;border:none;border-radius:12px;padding:14px 16px;background:#166534;color:white;font-weight:700;cursor:pointer;\">▶ Start</button>\r\n          <button id=\"ops-pause\" style=\"display:flex;align-items:center;justify-content:center;gap:10px;border:none;border-radius:12px;padding:14px 16px;background:#b45309;color:white;font-weight:700;cursor:pointer;\">⏸ Pause</button>\r\n          <button id=\"ops-stop\" style=\"display:flex;align-items:center;justify-content:center;gap:10px;border:none;border-radius:12px;padding:14px 16px;background:#b91c1c;color:white;font-weight:700;cursor:pointer;\">■ Stop</button>\r\n          <button id=\"ops-restart\" style=\"display:flex;align-items:center;justify-content:center;gap:10px;border:1px solid #374151;border-radius:12px;padding:14px 16px;background:#111827;color:#e5e7eb;font-weight:700;cursor:pointer;\">↻ Restart</button>\r\n\r\n          <div style=\"margin-top:6px;background:#111827;border:1px solid #374151;border-radius:12px;padding:14px;\">\r\n            <div style=\"font-size:12px;text-transform:uppercase;letter-spacing:.18em;color:#9ca3af;margin-bottom:8px;\">Status</div>\r\n            <div style=\"display:grid;gap:8px;\">\r\n              <div style=\"display:flex;justify-content:space-between;\"><span style=\"color:#9ca3af;\">Runtime</span><strong style=\"color:#86efac;\">Healthy</strong></div>\r\n              <div style=\"display:flex;justify-content:space-between;\"><span style=\"color:#9ca3af;\">Queue</span><strong style=\"color:#fcd34d;\">Elevated</strong></div>\r\n              <div style=\"display:flex;justify-content:space-between;\"><span style=\"color:#9ca3af;\">Agents</span><strong style=\"color:#bfdbfe;\">8 Online</strong></div>\r\n            </div>\r\n          </div>\r\n        </div>\r\n      </div>\r\n\r\n      <script>\r\n        console.log('HTML field terminal widget loaded');\r\n        document.getElementById('ops-start')?.addEventListener('click', () => console.log('Start clicked'));\r\n        document.getElementById('ops-pause')?.addEventListener('click', () => console.log('Pause clicked'));\r\n        document.getElementById('ops-stop')?.addEventListener('click', () => console.log('Stop clicked'));\r\n        document.getElementById('ops-restart')?.addEventListener('click', () => console.log('Restart clicked'));\r\n      </script>\r\n    </section>\r\n  `;\r\n}\r\n\r\nfunction renderOpsTerminal(frm) {\r\n  frm.set_value('ops_terminal', buildOpsTerminalHtml());\r\n}\r\n\r\nfrm.on('refresh', (_value, frm) => {\r\n  renderOpsTerminal(frm);\r\n});\r\n\r\nfrm.on('status', async (val, frm) => {\r\n  frm.set_intro('Project status changed: ' + val, 'blue');\r\n  console.log(frm.metadata, \"Form metadata\");\r\n});"}
```
