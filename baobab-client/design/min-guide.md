Here is the comprehensive, engineering-focused prompt you can hand directly to your UI-UX AI agent (like v0, Lovable, or Midjourney) to generate the first version of the Baobab Angular Client.

It strictly defines the architecture, the layout zones, and the specific aesthetic palette you need for a metadata-driven enterprise system.

---

**Copy and paste the following prompt to your UI-UX Agent:**

> **System Context & Goal:**
> You are an expert Enterprise UI/UX Designer and Angular Developer. Design the core "Desk" interface for **Baobab**, a metadata-driven ERP framework (similar to Frappe/ERPNext). The frontend is a "dumb terminal" powered by a dynamic JSON schema engine called Vant-Flow. The UI must be highly modular, scalable to 100+ business apps, and optimized for high-density data entry.
> **Aesthetics & Theme:**
> The design must be clean, engineering-focused, and professional.
> * **Primary Colors:** Slate grays, muted dark tones for structural elements (sidebar, borders), and a crisp Emerald/Forest Green for primary actions (Save, Submit, Active States).
> * **Typography:** highly legible sans-serif (e.g., Inter or Roboto).
> * **Density:** Compact but breathable. Use subtle borders and distinct card backgrounds (off-white or very light slate) to separate data sections.
> 
> 
> **Core Layout Architecture (The Shell):**
> Design a responsive web application shell with three persistent zones:
> 1. **Left Sidebar (App Navigation):** A collapsible vertical menu showing installed Modules (e.g., HRMS, Fleet, Accounts). Include subtle icons. The active module should have a subtle green indicator.
> 2. **Top Navigation Bar:** Contains a global search bar (Omni-search for records), a notification bell, and a user profile avatar.
> 3. **Main Content Area:** The dynamic rendering zone.
> 
> 
> **Generate the two critical views that live inside the Main Content Area:**
> **View 1: The Standard List View**
> * **Header:** Title of the Document (e.g., "Field Service Work Orders"), a breadcrumb trail, and a primary green " + New " button.
> * **Filter Bar:** A horizontal row below the header with dropdowns to dynamically add filters (e.g., Status = Open).
> * **Data Grid:** A clean, borderless table. The first column should be a bold, clickable ID (e.g., WO-2026-0042). Include a "Status" column utilizing small, pill-shaped colored badges (e.g., Green for Active, Slate for Draft).
> 
> 
> **View 2: The Vant-Flow Form View (Document View)**
> * **Sticky Header:** Must contain the Document ID, a Status Badge, an "Actions" dropdown menu (for workflows), and a primary "Save" button on the far right.
> * **Body (Vant-Flow Renderer Zone):** Display a form organized into two distinct "Sections" using card layouts. Inside the cards, show a 2-column grid containing standard input fields (text inputs, dropdowns, and one file upload zone).
> * **Right Sidebar / Bottom Section (The Activity Timeline):** A dedicated vertical timeline showing system events. It must show a mix of different record types: A system audit log ("Status changed to Approved"), a user comment ("Checked the diagnostics"), and an attached file ("signature.png").
> 
> 
> **Output Requirements:**
> Please generate the high-fidelity HTML/Tailwind wireframes for this exact layout, ensuring the HTML structure allows for the Vant-Flow dynamic renderer to easily slot into the "Body" zone.
