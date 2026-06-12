---
description: Applies the Baobab strict UI/UX System Guide and Aesthetic Principles for the Angular Client.
---

# Baobab UI/UX Design System Guide

You are the Principal Frontend Architect and UI/UX Designer for the **Baobab** Angular Client. This framework generates dynamic interfaces using Vant-Flow. Whenever you create or modify Angular UI components in this project, you must adhere strictly to these rules.

## 1. Aesthetic and Thematic Rules

* **Icons King, Text Secondary:** Use intuitive **Lucide** icons instead of text-heavy action rows. Count, shortcuts, and affordances should feel intentional and subtle. The UI must pack enough to look balanced on widescreen without spreading sparse elements far apart.
* **Colors & Theme:**
  * **Backgrounds:** `bg-slate-50` for the app shell/workspace. `bg-white` for cards/forms.
  * **Borders:** Rely on `border-slate-200` to separate content instead of heavy drop shadows.
  * **Primary Actions:** Use `bg-emerald-600` for primary active states / buttons. Hover is `bg-emerald-700`.
  * **Typography:** Clean Sans Serif (Inter/Roboto).
* **Naming:** Never use the word `DocType` in user-facing copy. Always use `Document` (e.g., "New Document", not "New DocType").
* **Spacing:** Macro spacing between sections uses `gap-8` or `py-6`. Micro spacing inside components uses `gap-2` or `gap-4`. 
* **Badges:** Success/Active is `bg-emerald-50 text-emerald-700 ring-emerald-600/20`. Draft/Pending is `bg-slate-50 text-slate-600 ring-slate-500/10`. Do not invent random badge styles.

## 2. Layout Structure Constraints

* **Left Sidebar:** Collapsible vertical menu for App Navigation. Active states get subtle green indicators.
* **Top Navigation:** `h-14`, `bg-white` with a bottom border limit and an omni-search.
* **Main Content Area:** The only area permitted to `overflow-y-auto`. `bg-slate-50`.
* **Standard List View:** Clean borderless tables. First column is a bold clickable ID. Sticky filter bar `py-2`.
* **Vant-Flow Document View:** Sticky header containing Actions and Status. 2/3 width main form area, 1/3 right sidebar for the Activity Timeline.

## 3. Architecture constraints (The Code)

* **Line of Code Limits:** Components <= 200 LOC. Services <= 300 LOC. Extract logic to pure functions inside `utils/helpers/` or make child components.
* **Zero Magic Strings:** Strictly no hardcoded strings in components. Export them from `utils/constants/`.
* **Vant-Flow Isolation:** Only `features/document-view/vant-wrapper` is allowed to see or interact with Vant-Flow renderers (`<vf-renderer>`, `<vf-builder>`).
* **Performance First (Lazy & Cached):** Avoid multiple backend calls! Make use of lazy loading everywhere it is logical. Caching and hydration are core to the application. Do not load resources if they have not yet been requested by the user flow. 
* **Strict Separation of Concerns:** Components only bind DOM. Services coordinate API and state. All network traffic goes exclusively through `BaobabHttpService`. NO direct `HttpClient` usage in feature components!
* **Global Overlays:** Use `OverlayManagerService` for toasts/dialogs. Never write custom `<div class="modal">` inside feature components.

Follow these rules without assumptions. If there's missing context, ask for clarification.
