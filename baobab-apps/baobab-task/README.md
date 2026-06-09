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
- annotation-driven lifecycle hooks in `hooks/`

The hook examples intentionally show both supported styles:

- sync blocking validation: `TimesheetHooks`
- async fire-and-forget side effect: `TaskHooks`

That keeps normal business validation inside the trusted save lifecycle, while allowing notification-style work to run after save without holding the request path open.
