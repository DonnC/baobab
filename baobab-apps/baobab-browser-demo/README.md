# Browser Demo

Optional reference RPA app, versioned alongside Task. Source presence does not install it; select it during clone setup or install separately. Its Python worker runs independently of Desk.

## Description

Browser session, private File evidence, asynchronous ExceptionLog, pause/resume and recovery against The Internet's public synthetic login site. Browser choice and headless/GUI mode remain app-owned.

## Java Module Path

`com.example.browserdemo`

## Notes

Public test data only. Setup never starts a worker or installs a browser implicitly. See the canonical [automation guide](../../docs/build/automation.mdx#live-browser-sample) for setup, process controls, permissions and verification boundaries.

Generated structure:

- documents in `src/main/java/.../document`
- services in `src/main/java/.../service`
- metadata in `src/main/resources/baobab/metadata`
- app manifest in `src/main/resources/baobab-app.json`
