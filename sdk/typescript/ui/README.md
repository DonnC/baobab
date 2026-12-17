# @baobab/ui

Baobab's shared look: the design tokens, a few plain CSS components and a Tailwind theme that Desk and app portals use, so
everything an organisation runs on Baobab looks like one product.

| File | Use it for |
| --- | --- |
| `tokens.css` | Colours, type, radii, spacing and shadows as CSS variables. Import it first, everywhere. |
| `components.css` | `bb-btn`, `bb-input`, `bb-card`, `bb-badge`, `bb-table` and friends, for portals in any framework or none. |
| `tailwind-theme.css` | Tailwind CSS 4: `@import "@baobab/ui/tailwind-theme.css";` after `tailwindcss` and the tokens. |
| `vant-flow.css` | Vant Flow forms in Baobab's colours, font and corners. Import after `tokens.css` wherever Vant forms render. |

Colours are RGB channels, so `rgb(var(--bb-brand) / 0.1)` and Tailwind's `bg-brand/10` both work.

Angular portals also have [components](../../../desk/projects/ui-angular/README.md): menus, dialogs, messages, badges and more.

## Theming

Override tokens after importing them. A rebrand or a tenant theme is one block, with no rebuild:

```css
@import "@baobab/ui/tokens.css";
:root { --bb-brand: 37 99 235; --bb-brand-muted: 219 234 254; }
```

Keep colours in tokens. A component that hard-codes a colour stops following the theme.

## Use from a portal

In an app's portal, depend on the copy shipped with Baobab, as the Task app's operations portal does:

```json
"dependencies": { "@baobab/ui": "file:../../../../sdk/typescript/ui" }
```
