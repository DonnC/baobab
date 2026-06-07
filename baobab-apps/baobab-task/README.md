# baobab-task

`baobab-task` is the reference example of what a real Baobab app should look like during v1:

- metadata in `src/main/resources/baobab/metadata`
- generated private documents in `document/_*.java`
- developer-owned public documents in `document/*.java`
- typed services in `service/`
- annotation-driven lifecycle hooks in `hooks/`

The hook examples intentionally show both supported styles:

- sync blocking validation: `TimesheetHooks`
- async fire-and-forget side effect: `TaskHooks`

That keeps normal business validation inside the trusted save lifecycle, while allowing notification-style work to run after save without holding the request path open.
