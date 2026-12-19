# @baobab/ui-angular

The Angular components Desk is built from, for portals that should look and behave the same. They are styled by the tokens and classes of [`@baobab/web`](../../../sdk/typescript/web/README.md), need no Tailwind, and know nothing about Desk's sign-in, routes or API.

| Use | For |
| --- | --- |
| `<bb-page-header>` | A page's title, a line under it, and its buttons |
| `<bb-dialog>` | A window over the page. It is open while it is in the template |
| `<bb-menu>` | A button with a list of commands |
| `BbOverlay` with `<bb-overlay-outlet>` | Confirmations and short messages |
| `<bb-status-badge>` | A status as a coloured pill. The colour follows the word unless you give a `tone` |
| `<bb-datetime>` | "3 hours ago", with the exact time on hover or focus |
| `<bb-avatar>` | A person's initials |
| `<bb-empty-state>`, `<bb-broken-part>` | Nothing to show; a part that failed |
| `<bb-icon>` | One of the line icons in `ICON_NAMES` |

Buttons, inputs, cards and tables are classes of `@baobab/web`: `bb-btn`, `bb-input`, `bb-card`, `bb-table`.

```ts
@Component({
  imports: [BbDialog, BbIcon, BbMenu, BbPageHeader],
  template: `
    <bb-page-header title="Orders">
      <button type="button" class="bb-btn bb-btn-primary" (click)="adding.set(true)">New order</button>
    </bb-page-header>
    <bb-menu label="Order actions" [choices]="choices"><bb-icon name="settings" /></bb-menu>

    @if (adding()) {
      <bb-dialog title="New order" (closed)="adding.set(false)" #dialog>
        <input class="bb-input" aria-label="Customer">
        <button type="button" bbDialogActions class="bb-btn" (click)="dialog.close()">Cancel</button>
      </bb-dialog>
    }`
})
```

For a confirmation, put `<bb-overlay-outlet />` in the root component once:

```ts
this.overlay.confirm('This cannot be undone.', 'Delete the order?').subscribe(yes => yes && this.remove());
```

## See them

From `desk/`, `npm run ui` opens every component on one page at `http://localhost:4250`.

## Set up a portal

`baobab portal create` does all of this. In an existing portal:

1. Depend on `@baobab/web` and `@baobab/ui-angular` from the clone, as the Task app's portal does, and on `@angular/aria` and `@angular/cdk`.
2. Import `@baobab/web/tokens.css` and `@baobab/web/components.css` in the portal's styles.
3. Set `"preserveSymlinks": true` in the build options of `angular.json`, and map the package in `tsconfig.spec.json` as that portal does. The components then use the portal's Angular.

`baobab portal build` and `portal dev` compile the components when they changed. To do it by hand, run `npm run build:ui` in `desk/`.

## Change or add one

Add a component here when Desk and a portal both need it, or two portals do. Give it inputs, outputs and content, not services that call Baobab. Take colours and sizes from the tokens, make it work from the keyboard, add a test, and show it in `projects/ui-catalogue`.
