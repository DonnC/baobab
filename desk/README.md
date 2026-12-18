# Desk

Baobab's administration interface, in Angular and Tailwind CSS.

| Command | Does |
| --- | --- |
| `baobab up` (from the repository root) | Runs the server and Desk together at `http://127.0.0.1:4200` |
| `npm run build` | Builds Desk |
| `npm test -- --watch=false` | Runs the tests of Desk and its components |
| `npm run ui` | Shows the shared components on one page |
| `npm run build:ui` | Compiles the shared components for portals |

[`projects/ui-angular`](projects/ui-angular/README.md) holds the components shared with app portals. `src/app/shared/ui` is for components only Desk needs.
