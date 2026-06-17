import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import {
    Search,
    Bell,
    Plus,
    ChevronDown,
    Wrench,
    Truck,
    Users,
    Calculator,
    Boxes,
    FolderKanban,
    Filter,
    X,
    Upload,
    FileText,
    MessageSquare,
    Activity,
    Paperclip,
    MoreHorizontal,
    Circle,
    ChevronRight,
    ChevronLeft,
    LayoutGrid,
    Home,
    ArrowLeft,
    Code2,
    Hammer,
    GripVertical,
    Type,
    Hash,
    Calendar,
    List as ListIcon,
    AlignLeft,
    ToggleLeft,
    Trash2,
    Save,
    PanelRightClose,
    PanelRightOpen,
    AlertCircle,
    CheckCircle2,
    AtSign,
    GitCommit,
} from "lucide-react";

export const Route = createFileRoute("/")({
    head: () => ({
        meta: [
            { title: "Baobab Desk — Operations Workspace" },
            {
                name: "description",
                content:
                    "Metadata-driven ERP desk for operations teams. Manage work orders, inventory, fleet and accounts from a single workspace.",
            },
        ],
    }),
    component: Desk,
});

type ViewKey = "home" | "documents" | "list" | "form" | "builder";

type Doc = { name: string; desc: string; count: number; icon: typeof Wrench };

type Module = {
    name: string;
    icon: typeof Wrench;
    count: number;
    tone: string;
    doctype: string;
    desc: string;
    docs: Doc[];
};

const modules: Module[] = [
    {
        name: "Field Service",
        icon: Wrench,
        count: 12,
        tone: "emerald",
        doctype: "Work Order",
        desc: "Work orders, dispatch, SLAs",
        docs: [
            { name: "Work Order", desc: "Dispatch & service execution", count: 128, icon: Wrench },
            { name: "Service Contract", desc: "SLAs and entitlements", count: 24, icon: FileText },
            { name: "Service Request", desc: "Customer intake tickets", count: 47, icon: AlertCircle },
            { name: "Inspection Report", desc: "On-site evidence", count: 61, icon: CheckCircle2 },
        ],
    },
    {
        name: "Fleet Control",
        icon: Truck,
        count: 4,
        tone: "blue",
        doctype: "Vehicle",
        desc: "Vehicles, drivers, telemetry",
        docs: [
            { name: "Vehicle", desc: "Fleet master records", count: 56, icon: Truck },
            { name: "Driver", desc: "Licensed operators", count: 23, icon: Users },
            { name: "Trip Log", desc: "Routes & telemetry", count: 412, icon: GitCommit },
        ],
    },
    {
        name: "Inventory",
        icon: Boxes,
        count: 27,
        tone: "amber",
        doctype: "Item",
        desc: "Stock, warehouses, transfers",
        docs: [
            { name: "Item", desc: "Catalog & SKUs", count: 1204, icon: Boxes },
            { name: "Warehouse", desc: "Storage locations", count: 8, icon: Home },
            { name: "Stock Transfer", desc: "Movements between sites", count: 92, icon: GitCommit },
        ],
    },
    {
        name: "HR Management",
        icon: Users,
        count: 3,
        tone: "violet",
        doctype: "Employee",
        desc: "Employees, leave, payroll",
        docs: [
            { name: "Employee", desc: "Workforce master", count: 184, icon: Users },
            { name: "Leave Request", desc: "Time-off workflow", count: 12, icon: Calendar },
            { name: "Payroll Run", desc: "Monthly payroll cycles", count: 6, icon: Calculator },
        ],
    },
    {
        name: "Accounts",
        icon: Calculator,
        count: 9,
        tone: "rose",
        doctype: "Invoice",
        desc: "AR/AP, journals, taxes",
        docs: [
            { name: "Invoice", desc: "Customer billing", count: 312, icon: FileText },
            { name: "Payment", desc: "Receipts & remittances", count: 287, icon: CheckCircle2 },
            { name: "Journal Entry", desc: "Manual postings", count: 84, icon: GitCommit },
        ],
    },
    {
        name: "Projects",
        icon: FolderKanban,
        count: 5,
        tone: "cyan",
        doctype: "Project",
        desc: "Plans, tasks, billing",
        docs: [
            { name: "Project", desc: "Plans & milestones", count: 22, icon: FolderKanban },
            { name: "Task", desc: "Work items", count: 348, icon: CheckCircle2 },
        ],
    },
];

function Desk() {
    const [view, setView] = useState<ViewKey>("home");
    const [activeModuleIdx, setActiveModuleIdx] = useState<number>(0);
    const [activeDocName, setActiveDocName] = useState<string>(modules[0].docs[0].name);
    const [devMode, setDevMode] = useState<boolean>(true);
    const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(false);
    const activeModule = modules[activeModuleIdx];
    const activeDoc =
        activeModule.docs.find((d) => d.name === activeDocName) ?? activeModule.docs[0];

    const goHome = () => setView("home");
    const openModule = (idx: number) => {
        setActiveModuleIdx(idx);
        setActiveDocName(modules[idx].docs[0].name);
        setView("documents");
    };
    const openDoc = (docName: string) => {
        setActiveDocName(docName);
        setView("list");
    };

    return (
        <div className="flex h-screen w-full overflow-hidden bg-[#f8fafc] font-['Inter'] text-slate-900 antialiased">
            <Sidebar
                activeIdx={activeModuleIdx}
                currentView={view}
                collapsed={sidebarCollapsed}
                onToggle={() => setSidebarCollapsed((v) => !v)}
                onHome={goHome}
                onOpenModule={openModule}
                devMode={devMode}
                onOpenBuilder={() => setView("builder")}
            />
            <div className="flex min-w-0 flex-1 flex-col">
                <TopBar devMode={devMode} setDevMode={setDevMode} />
                <div className="flex-1 overflow-y-auto overflow-x-hidden">
                    {view === "home" && <HomeView onOpenModule={openModule} />}
                    {view === "documents" && (
                        <DocumentsView
                            module={activeModule}
                            devMode={devMode}
                            onHome={goHome}
                            onOpenDoc={openDoc}
                            onNewDocType={() => setView("builder")}
                        />
                    )}
                    {view === "list" && (
                        <ListView
                            module={activeModule}
                            doc={activeDoc}
                            onNew={() => setView("form")}
                            onOpen={() => setView("form")}
                            onHome={goHome}
                            onBackToDocs={() => setView("documents")}
                        />
                    )}
                    {view === "form" && (
                        <FormView
                            module={activeModule}
                            doc={activeDoc}
                            onBack={() => setView("list")}
                        />
                    )}
                    {view === "builder" && devMode && (
                        <BuilderView
                            module={activeModule}
                            onBack={() => setView("documents")}
                        />
                    )}
                </div>
            </div>
        </div>
    );
}

/* ---------------- Sidebar ---------------- */

function Sidebar({
                     activeIdx,
                     currentView,
                     collapsed,
                     onToggle,
                     onHome,
                     onOpenModule,
                     devMode,
                     onOpenBuilder,
                 }: {
    activeIdx: number;
    currentView: ViewKey;
    collapsed: boolean;
    onToggle: () => void;
    onHome: () => void;
    onOpenModule: (i: number) => void;
    devMode: boolean;
    onOpenBuilder: () => void;
}) {
    const width = collapsed ? "w-16" : "w-64";
    return (
        <aside
            className={
                "relative flex flex-shrink-0 flex-col border-r border-slate-800 bg-[#111827] transition-[width] duration-200 " +
                width
            }
        >
            <button
                onClick={onHome}
                className="flex h-14 items-center border-b border-slate-800 px-4 text-left transition-colors hover:bg-slate-800/40"
            >
                <div className="flex size-7 flex-shrink-0 items-center justify-center rounded-md bg-emerald-500 font-bold tracking-tighter text-white">
                    B
                </div>
                {!collapsed && (
                    <span className="ml-3 truncate text-[15px] font-semibold tracking-tight text-slate-100">
            Baobab Desk
          </span>
                )}
            </button>

            {/* Collapse handle */}
            <button
                onClick={onToggle}
                className="absolute -right-3 top-16 z-10 grid size-6 place-items-center rounded-full border border-slate-700 bg-slate-800 text-slate-300 shadow-md hover:bg-slate-700 hover:text-white"
                title={collapsed ? "Expand sidebar" : "Collapse sidebar"}
            >
                {collapsed ? <ChevronRight className="size-3" /> : <ChevronLeft className="size-3" />}
            </button>

            <nav className="flex-1 overflow-y-auto overflow-x-hidden p-3">
                <SideItem
                    collapsed={collapsed}
                    active={currentView === "home"}
                    icon={<Home className="size-4" />}
                    label="Workspace Home"
                    onClick={onHome}
                />

                {!collapsed && (
                    <div className="mb-2 mt-4 px-3 text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Main Modules
                    </div>
                )}
                {collapsed && <div className="my-3 mx-auto h-px w-8 bg-slate-800" />}
                <div className="space-y-0.5">
                    {modules.map((m, i) => {
                        const isActive = currentView !== "home" && i === activeIdx;
                        return (
                            <SideItem
                                key={m.name}
                                collapsed={collapsed}
                                active={isActive}
                                icon={<m.icon className="size-4" />}
                                label={m.name}
                                badge={m.count}
                                onClick={() => onOpenModule(i)}
                            />
                        );
                    })}
                </div>

                {!collapsed && (
                    <div className="mb-2 mt-6 px-3 text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Workspace
                    </div>
                )}
                <div className="space-y-0.5">
                    {[
                        { label: "Saved Filters", icon: <Circle className="size-3" /> },
                        { label: "Reports", icon: <Circle className="size-3" /> },
                        { label: "Dashboards", icon: <Circle className="size-3" /> },
                    ].map((it) => (
                        <SideItem
                            key={it.label}
                            collapsed={collapsed}
                            icon={it.icon}
                            label={it.label}
                            onClick={() => {}}
                        />
                    ))}
                </div>

                {devMode && (
                    <>
                        {!collapsed && (
                            <div className="mb-2 mt-6 flex items-center justify-between px-3 text-[10px] font-bold uppercase tracking-widest text-amber-400/80">
                                <span>Developer</span>
                                <span className="rounded-sm bg-amber-400/10 px-1.5 py-0.5 font-mono text-amber-300">
                  DEV
                </span>
                            </div>
                        )}
                        {collapsed && <div className="my-3 mx-auto h-px w-8 bg-amber-400/30" />}
                        <SideItem
                            collapsed={collapsed}
                            active={currentView === "builder"}
                            icon={<Hammer className="size-4" />}
                            label="Form Builder"
                            onClick={onOpenBuilder}
                            tone="amber"
                        />
                        <SideItem
                            collapsed={collapsed}
                            icon={<Code2 className="size-4" />}
                            label="DocType Editor"
                            onClick={() => {}}
                        />
                    </>
                )}
            </nav>

            <div className="border-t border-slate-800 p-3">
                <div className={"flex items-center text-xs text-slate-400 " + (collapsed ? "justify-center" : "px-1")}>
                    <div className="size-2 rounded-full bg-emerald-500 shadow-[0_0_8px_rgba(16,185,129,0.6)]" />
                    {!collapsed && (
                        <>
                            <span className="ml-2">Server: Online</span>
                            <span className="ml-auto font-mono text-[10px] text-slate-500">v1.4.2</span>
                        </>
                    )}
                </div>
            </div>
        </aside>
    );
}

function SideItem({
                      collapsed,
                      active,
                      icon,
                      label,
                      badge,
                      onClick,
                      tone = "emerald",
                  }: {
    collapsed: boolean;
    active?: boolean;
    icon: React.ReactNode;
    label: string;
    badge?: number;
    onClick: () => void;
    tone?: "emerald" | "amber";
}) {
    const accent =
        tone === "amber"
            ? active
                ? "bg-amber-400/10 text-amber-200 ring-1 ring-amber-400/30"
                : "text-slate-400 hover:bg-slate-800 hover:text-slate-100"
            : active
                ? "bg-slate-800/60 text-white"
                : "text-slate-400 hover:bg-slate-800 hover:text-slate-100";
    const iconColor =
        tone === "amber"
            ? active
                ? "text-amber-300"
                : "text-slate-500"
            : active
                ? "text-emerald-400"
                : "text-slate-500";
    return (
        <button
            onClick={onClick}
            title={collapsed ? label : undefined}
            className={
                "group flex w-full items-center rounded-md text-sm transition-colors " +
                (collapsed ? "justify-center px-2 py-2.5 " : "px-3 py-2 ") +
                accent
            }
        >
            <span className={"flex-shrink-0 " + iconColor + (collapsed ? "" : " mr-3")}>{icon}</span>
            {!collapsed && <span className="truncate font-medium">{label}</span>}
            {!collapsed && badge != null && (
                <span className="ml-auto rounded bg-slate-700/60 px-1.5 py-0.5 text-[10px] font-semibold text-slate-300">
          {badge}
        </span>
            )}
        </button>
    );
}

/* ---------------- Top Bar ---------------- */

function TopBar({ devMode, setDevMode }: { devMode: boolean; setDevMode: (v: boolean) => void }) {
    const [notifOpen, setNotifOpen] = useState(false);
    return (
        <nav className="z-20 flex h-14 items-center justify-between border-b border-slate-200 bg-white px-6">
            <div className="max-w-xl flex-1">
                <div className="relative flex items-center">
                    <Search className="absolute left-3 size-4 text-slate-400" />
                    <input
                        type="text"
                        placeholder="Search records, docs, or actions…"
                        className="w-full rounded-lg border border-transparent bg-slate-100 py-1.5 pl-10 pr-16 text-sm outline-hidden transition-all focus:border-emerald-500 focus:bg-white focus:ring-1 focus:ring-emerald-500/30"
                    />
                    <kbd className="absolute right-3 hidden rounded border border-slate-200 bg-white px-1.5 py-0.5 font-mono text-[10px] text-slate-400 sm:block">
                        ⌘K
                    </kbd>
                </div>
            </div>
            <div className="flex items-center gap-3">
                <button
                    onClick={() => setDevMode(!devMode)}
                    className={
                        "flex items-center gap-1.5 rounded-md px-2.5 py-1 text-[11px] font-bold uppercase tracking-wide transition-colors " +
                        (devMode
                            ? "bg-amber-100 text-amber-700 ring-1 ring-amber-200"
                            : "bg-slate-100 text-slate-500 hover:bg-slate-200")
                    }
                    title="Toggle developer mode"
                >
                    <Code2 className="size-3.5" />
                    Dev Mode
                    <span className={"ml-1 size-1.5 rounded-full " + (devMode ? "bg-amber-500" : "bg-slate-400")} />
                </button>

                {/* Notification tray */}
                <div className="relative">
                    <button
                        onClick={() => setNotifOpen((v) => !v)}
                        className="relative grid size-9 place-items-center rounded-full text-slate-500 transition-colors hover:bg-slate-100"
                    >
                        <Bell className="size-4" />
                        <span className="absolute right-2 top-2 grid size-4 place-items-center rounded-full border-2 border-white bg-red-500 text-[8px] font-bold text-white">
              3
            </span>
                    </button>
                    {notifOpen && (
                        <>
                            <div
                                className="fixed inset-0 z-30"
                                onClick={() => setNotifOpen(false)}
                            />
                            <NotificationTray onClose={() => setNotifOpen(false)} />
                        </>
                    )}
                </div>

                <div className="mx-1 h-8 w-px bg-slate-200" />
                <div className="flex items-center gap-2">
                    <div className="grid size-8 place-items-center rounded-full bg-gradient-to-br from-emerald-500 to-emerald-700 text-xs font-bold text-white">
                        JD
                    </div>
                    <div className="hidden flex-col leading-tight md:flex">
                        <span className="text-xs font-semibold text-slate-700">Julian Drane</span>
                        <span className="text-[10px] text-slate-400">Lead Operator</span>
                    </div>
                </div>
            </div>
        </nav>
    );
}

function NotificationTray({ onClose: _onClose }: { onClose: () => void }) {
    const items = [
        {
            tone: "emerald",
            icon: AtSign,
            title: "Sarah Jenkins mentioned you",
            meta: "Work Order · WO-2026-0042 · 2m ago",
            body: "Could you confirm the seal kit replacement window?",
            unread: true,
        },
        {
            tone: "amber",
            icon: AlertCircle,
            title: "SLA breach risk",
            meta: "Service Request · SR-1102 · 14m ago",
            body: "Response window closes in 30 minutes.",
            unread: true,
        },
        {
            tone: "blue",
            icon: GitCommit,
            title: "Status changed to Completed",
            meta: "Work Order · WO-2026-0040 · 1h ago",
            body: "Aiko Tanaka closed the record after final inspection.",
            unread: true,
        },
        {
            tone: "slate",
            icon: CheckCircle2,
            title: "Invoice approved",
            meta: "Invoice · INV-9821 · yesterday",
            body: "Awaiting payment from Global Logistics Corp.",
            unread: false,
        },
    ];
    const toneRing: Record<string, string> = {
        emerald: "bg-emerald-50 text-emerald-600 ring-emerald-100",
        amber: "bg-amber-50 text-amber-600 ring-amber-100",
        blue: "bg-blue-50 text-blue-600 ring-blue-100",
        slate: "bg-slate-100 text-slate-500 ring-slate-200",
    };
    return (
        <div className="absolute right-0 top-12 z-40 w-96 overflow-hidden rounded-xl border border-slate-200 bg-white shadow-2xl ring-1 ring-slate-900/5">
            <div className="flex items-center justify-between border-b border-slate-100 px-4 py-3">
                <div>
                    <h3 className="text-sm font-bold tracking-tight text-slate-800">Notifications</h3>
                    <p className="text-[10px] uppercase tracking-widest text-slate-400">3 unread</p>
                </div>
                <button className="text-[10px] font-semibold uppercase tracking-wide text-emerald-600 hover:underline">
                    Mark all read
                </button>
            </div>
            <div className="flex border-b border-slate-100 px-2 text-[11px] font-semibold uppercase tracking-wider">
                {["All", "Mentions", "Assigned", "Alerts"].map((t, i) => (
                    <button
                        key={t}
                        className={
                            "px-3 py-2 transition-colors " +
                            (i === 0
                                ? "border-b-2 border-emerald-500 text-emerald-600"
                                : "text-slate-400 hover:text-slate-600")
                        }
                    >
                        {t}
                    </button>
                ))}
            </div>
            <div className="max-h-96 divide-y divide-slate-100 overflow-y-auto">
                {items.map((it, i) => {
                    const Icon = it.icon;
                    return (
                        <button
                            key={i}
                            className="flex w-full items-start gap-3 px-4 py-3 text-left transition-colors hover:bg-slate-50"
                        >
                            <div
                                className={
                                    "mt-0.5 grid size-8 flex-shrink-0 place-items-center rounded-full ring-1 " +
                                    toneRing[it.tone]
                                }
                            >
                                <Icon className="size-4" />
                            </div>
                            <div className="min-w-0 flex-1">
                                <div className="flex items-center gap-2">
                                    <p className="truncate text-sm font-semibold text-slate-800">{it.title}</p>
                                    {it.unread && <span className="size-1.5 flex-shrink-0 rounded-full bg-emerald-500" />}
                                </div>
                                <p className="mt-0.5 truncate text-[10px] font-medium uppercase tracking-wider text-slate-400">
                                    {it.meta}
                                </p>
                                <p className="mt-1 line-clamp-2 text-xs text-slate-500">{it.body}</p>
                            </div>
                        </button>
                    );
                })}
            </div>
            <div className="border-t border-slate-100 bg-slate-50/60 px-4 py-2 text-center">
                <button className="text-xs font-semibold text-emerald-600 hover:underline">
                    View all notifications
                </button>
            </div>
        </div>
    );
}

/* ---------------- Home / Modules Grid ---------------- */

const toneMap: Record<string, { bg: string; text: string; ring: string; soft: string }> = {
    emerald: { bg: "bg-emerald-500", text: "text-emerald-700", ring: "ring-emerald-200", soft: "bg-emerald-50" },
    blue: { bg: "bg-blue-500", text: "text-blue-700", ring: "ring-blue-200", soft: "bg-blue-50" },
    amber: { bg: "bg-amber-500", text: "text-amber-700", ring: "ring-amber-200", soft: "bg-amber-50" },
    violet: { bg: "bg-violet-500", text: "text-violet-700", ring: "ring-violet-200", soft: "bg-violet-50" },
    rose: { bg: "bg-rose-500", text: "text-rose-700", ring: "ring-rose-200", soft: "bg-rose-50" },
    cyan: { bg: "bg-cyan-500", text: "text-cyan-700", ring: "ring-cyan-200", soft: "bg-cyan-50" },
};

function HomeView({ onOpenModule }: { onOpenModule: (i: number) => void }) {
    return (
        <div className="mx-auto max-w-6xl p-8">
            <div className="mb-8 flex items-end justify-between">
                <div>
                    <nav className="mb-1 flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
                        <Home className="size-3" />
                        <span>Workspace</span>
                    </nav>
                    <h1 className="text-2xl font-bold tracking-tight text-slate-900">
                        Good afternoon, Julian
                    </h1>
                    <p className="mt-1 text-sm text-slate-500">
                        Choose a module to get started. {modules.reduce((a, m) => a + (m.count ?? 0), 0)} items need your attention.
                    </p>
                </div>
                <div className="flex items-center gap-2 text-xs text-slate-400">
                    <LayoutGrid className="size-4" />
                    <span>{modules.length} apps installed</span>
                </div>
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
                {modules.map((m, i) => {
                    const Icon = m.icon;
                    const tone = toneMap[m.tone];
                    return (
                        <button
                            key={m.name}
                            onClick={() => onOpenModule(i)}
                            className="group relative flex flex-col items-start overflow-hidden rounded-xl border border-slate-200 bg-white p-5 text-left shadow-xs transition-all hover:-translate-y-0.5 hover:border-emerald-300 hover:shadow-md"
                        >
                            <div className={"mb-4 grid size-11 place-items-center rounded-lg " + tone.soft + " ring-1 " + tone.ring}>
                                <Icon className={"size-5 " + tone.text} />
                            </div>
                            <div className="mb-1 flex w-full items-center justify-between">
                                <h3 className="text-sm font-bold tracking-tight text-slate-800">{m.name}</h3>
                                {m.count != null && (
                                    <span className={"rounded-full px-2 py-0.5 text-[10px] font-bold uppercase tracking-wide " + tone.soft + " " + tone.text}>
                    {m.count} open
                  </span>
                                )}
                            </div>
                            <p className="text-xs text-slate-500">{m.desc}</p>
                            <div className="mt-3 flex items-center gap-1 text-[10px] font-medium text-slate-400">
                                {m.docs.length} document types
                            </div>
                            <div className="mt-3 flex items-center gap-1 text-[10px] font-semibold uppercase tracking-widest text-slate-400 transition-colors group-hover:text-emerald-600">
                                Open module
                                <ChevronRight className="size-3 transition-transform group-hover:translate-x-0.5" />
                            </div>
                        </button>
                    );
                })}
            </div>
        </div>
    );
}

/* ---------------- Documents View (per-module doctypes) ---------------- */

function DocumentsView({
                           module: mod,
                           devMode,
                           onHome,
                           onOpenDoc,
                           onNewDocType,
                       }: {
    module: Module;
    devMode: boolean;
    onHome: () => void;
    onOpenDoc: (name: string) => void;
    onNewDocType: () => void;
}) {
    const tone = toneMap[mod.tone];
    return (
        <div className="mx-auto max-w-6xl p-8">
            <div className="mb-8 flex items-end justify-between">
                <div>
                    <nav className="mb-2 flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
                        <button onClick={onHome} className="hover:text-emerald-600">
                            Workspace
                        </button>
                        <ChevronRight className="size-3" />
                        <span className="text-slate-700">{mod.name}</span>
                    </nav>
                    <div className="flex items-center gap-3">
                        <div className={"grid size-10 place-items-center rounded-lg " + tone.soft + " ring-1 " + tone.ring}>
                            <mod.icon className={"size-5 " + tone.text} />
                        </div>
                        <div>
                            <h1 className="text-2xl font-bold tracking-tight text-slate-900">{mod.name}</h1>
                            <p className="text-sm text-slate-500">{mod.desc}</p>
                        </div>
                    </div>
                </div>
                <div className="flex items-center gap-2 text-xs text-slate-400">
                    <FileText className="size-4" />
                    <span>{mod.docs.length} document types</span>
                </div>
            </div>

            <div className="mb-3 flex items-center justify-between">
                <h2 className="text-[10px] font-bold uppercase tracking-widest text-slate-500">
                    Documents in this module
                </h2>
                {devMode && (
                    <span className="rounded-sm bg-amber-100 px-1.5 py-0.5 font-mono text-[10px] font-bold text-amber-700">
            DEV: schema editing enabled
          </span>
                )}
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
                {mod.docs.map((d) => {
                    const Icon = d.icon;
                    return (
                        <div
                            key={d.name}
                            className="group flex flex-col overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs transition-all hover:-translate-y-0.5 hover:border-emerald-300 hover:shadow-md"
                        >
                            <button
                                onClick={() => onOpenDoc(d.name)}
                                className="flex flex-1 flex-col items-start p-5 text-left"
                            >
                                <div className="mb-3 flex w-full items-start justify-between">
                                    <div className={"grid size-10 place-items-center rounded-lg " + tone.soft + " ring-1 " + tone.ring}>
                                        <Icon className={"size-4 " + tone.text} />
                                    </div>
                                    <span className="rounded-full bg-slate-50 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wide text-slate-500 ring-1 ring-slate-100">
                    {d.count} records
                  </span>
                                </div>
                                <h3 className="text-sm font-bold tracking-tight text-slate-800">{d.name}</h3>
                                <p className="mt-1 text-xs text-slate-500">{d.desc}</p>
                            </button>
                            <div className="flex items-center border-t border-slate-100 bg-slate-50/40">
                                <button
                                    onClick={() => onOpenDoc(d.name)}
                                    className="flex-1 px-4 py-2 text-left text-[11px] font-semibold uppercase tracking-wider text-slate-500 hover:text-emerald-600"
                                >
                                    Browse list
                                </button>
                                <span className="h-5 w-px bg-slate-200" />
                                <button
                                    onClick={() => onOpenDoc(d.name)}
                                    className="flex items-center gap-1 px-4 py-2 text-[11px] font-semibold uppercase tracking-wider text-emerald-600 hover:underline"
                                >
                                    <Plus className="size-3" /> New
                                </button>
                            </div>
                        </div>
                    );
                })}

                {devMode && (
                    <button
                        onClick={onNewDocType}
                        className="group flex flex-col items-start justify-center rounded-xl border-2 border-dashed border-amber-300 bg-amber-50/30 p-5 text-left transition-all hover:-translate-y-0.5 hover:border-amber-400 hover:bg-amber-50"
                    >
                        <div className="mb-3 grid size-10 place-items-center rounded-lg bg-amber-100 ring-1 ring-amber-200">
                            <Hammer className="size-4 text-amber-700" />
                        </div>
                        <h3 className="text-sm font-bold tracking-tight text-amber-800">
                            Add new document type
                        </h3>
                        <p className="mt-1 text-xs text-amber-700/80">
                            Define a new DocType for {mod.name} using the Form Builder.
                        </p>
                        <div className="mt-3 flex items-center gap-1 text-[10px] font-semibold uppercase tracking-widest text-amber-700 transition-colors group-hover:text-amber-900">
                            Open Form Builder
                            <ChevronRight className="size-3 transition-transform group-hover:translate-x-0.5" />
                        </div>
                    </button>
                )}
            </div>
        </div>
    );
}

/* ---------------- List View ---------------- */

const rows = [
    { id: "WO-2026-0042", subject: "Hydraulic Pump Diagnostics", asset: "EXC-990-22", tech: "Sarah Jenkins", status: "In Progress", statusTone: "emerald", updated: "2m ago" },
    { id: "WO-2026-0041", subject: "Brake Fluid Replacement", asset: "TRK-451-09", tech: "Marcus Thorne", status: "Draft", statusTone: "slate", updated: "1h ago" },
    { id: "WO-2026-0040", subject: "Annual Inspection — Compressor C-12", asset: "CMP-C12", tech: "Aiko Tanaka", status: "Completed", statusTone: "blue", updated: "3h ago" },
    { id: "WO-2026-0039", subject: "Emergency Coolant Leak", asset: "RFR-880-01", tech: "Diego Vasquez", status: "Urgent", statusTone: "red", updated: "5h ago" },
    { id: "WO-2026-0038", subject: "Quarterly Firmware Update", asset: "PLC-12-A", tech: "Sarah Jenkins", status: "Pending Review", statusTone: "amber", updated: "yesterday" },
] as const;

function StatusPill({ tone, label }: { tone: string; label: string }) {
    const tones: Record<string, string> = {
        emerald: "bg-emerald-50 text-emerald-700 ring-emerald-200",
        slate: "bg-slate-100 text-slate-600 ring-slate-200",
        blue: "bg-blue-50 text-blue-700 ring-blue-200",
        red: "bg-red-50 text-red-700 ring-red-200",
        amber: "bg-amber-50 text-amber-700 ring-amber-200",
    };
    return (
        <span className={"inline-flex items-center rounded-full px-2 py-0.5 text-[10px] font-bold uppercase tracking-wide ring-1 ring-inset " + (tones[tone] ?? tones.slate)}>
      {label}
    </span>
    );
}

function ListView({
                      module: mod,
                      doc,
                      onNew,
                      onOpen,
                      onHome,
                      onBackToDocs,
                  }: {
    module: Module;
    doc: Doc;
    onNew: () => void;
    onOpen: () => void;
    onHome: () => void;
    onBackToDocs: () => void;
}) {
    return (
        <div className="p-8">
            <div className="mb-6 flex items-end justify-between">
                <div>
                    <nav className="mb-1 flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
                        <button onClick={onHome} className="hover:text-emerald-600">Workspace</button>
                        <ChevronRight className="size-3" />
                        <button onClick={onBackToDocs} className="hover:text-emerald-600">{mod.name}</button>
                        <ChevronRight className="size-3" />
                        <span className="text-slate-700">{doc.name}</span>
                    </nav>
                    <h1 className="text-2xl font-bold tracking-tight text-slate-900">
                        {doc.name} <span className="text-slate-400">— list</span>
                    </h1>
                    <p className="mt-1 text-sm text-slate-500">
                        {doc.count} records · {mod.count ?? 0} open · Last sync 14:32
                    </p>
                </div>
                <div className="flex items-center gap-2">
                    <button
                        onClick={onBackToDocs}
                        className="rounded border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-xs transition-colors hover:bg-slate-50"
                    >
                        <ArrowLeft className="mr-1 inline size-3.5" /> Documents
                    </button>
                    <button className="rounded border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-xs transition-colors hover:bg-slate-50">
                        Export
                    </button>
                    <button
                        onClick={onNew}
                        className="flex items-center gap-1.5 rounded bg-emerald-500 px-3.5 py-1.5 text-sm font-semibold text-white shadow-sm shadow-emerald-500/20 transition-colors hover:bg-emerald-600"
                    >
                        <Plus className="size-4" />
                        Add New {doc.name}
                    </button>
                </div>
            </div>

            <div className="mb-4 flex flex-wrap items-center gap-2 rounded-lg border border-slate-200 bg-white p-2">
                <div className="flex items-center gap-1.5 px-2 text-xs font-semibold uppercase tracking-wide text-slate-400">
                    <Filter className="size-3.5" />
                    Filters
                </div>
                <FilterChip field="Status" value="Open, In Progress" />
                <FilterChip field="Assigned" value="Sarah Jenkins" />
                <FilterChip field="Priority" value="High" />
                <button className="flex items-center gap-1 rounded border border-dashed border-slate-300 px-2 py-1 text-xs font-medium text-slate-500 hover:border-emerald-400 hover:text-emerald-600">
                    <Plus className="size-3" /> Add filter
                </button>
                <div className="ml-auto flex items-center gap-2 text-xs text-slate-500">
                    <span>Sorted by</span>
                    <button className="flex items-center gap-1 rounded border border-slate-200 bg-white px-2 py-1 font-medium text-slate-700">
                        Last Updated <ChevronDown className="size-3" />
                    </button>
                </div>
            </div>

            <div className="overflow-hidden rounded-lg border border-slate-200 bg-white shadow-xs">
                <table className="w-full text-left">
                    <thead>
                    <tr className="border-b border-slate-200 bg-slate-50/70 text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        <th className="w-8 px-4 py-2.5"><input type="checkbox" className="accent-emerald-500" /></th>
                        <th className="px-4 py-2.5">ID</th>
                        <th className="px-4 py-2.5">Subject</th>
                        <th className="px-4 py-2.5">Asset</th>
                        <th className="px-4 py-2.5">Technician</th>
                        <th className="px-4 py-2.5">Status</th>
                        <th className="px-4 py-2.5 text-right">Updated</th>
                        <th className="w-8 px-4 py-2.5" />
                    </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                    {rows.map((r) => (
                        <tr key={r.id} className="cursor-pointer transition-colors hover:bg-slate-50/70">
                            <td className="px-4 py-3"><input type="checkbox" className="accent-emerald-500" /></td>
                            <td className="px-4 py-3">
                                <button onClick={onOpen} className="font-mono text-xs font-bold text-emerald-600 hover:underline">
                                    {r.id}
                                </button>
                            </td>
                            <td className="px-4 py-3 text-sm font-medium text-slate-800">{r.subject}</td>
                            <td className="px-4 py-3 font-mono text-xs text-slate-500">{r.asset}</td>
                            <td className="px-4 py-3 text-sm text-slate-600">{r.tech}</td>
                            <td className="px-4 py-3"><StatusPill tone={r.statusTone} label={r.status} /></td>
                            <td className="px-4 py-3 text-right text-xs text-slate-400">{r.updated}</td>
                            <td className="px-4 py-3 text-slate-400"><MoreHorizontal className="size-4" /></td>
                        </tr>
                    ))}
                    </tbody>
                </table>
                <div className="flex items-center justify-between border-t border-slate-200 bg-slate-50/40 px-4 py-2 text-xs text-slate-500">
                    <span>Showing 1–5 of {doc.count}</span>
                    <div className="flex items-center gap-1">
                        <button className="rounded border border-slate-200 bg-white px-2 py-1">Prev</button>
                        <button className="rounded border border-slate-200 bg-white px-2 py-1">Next</button>
                    </div>
                </div>
            </div>
        </div>
    );
}

function FilterChip({ field, value }: { field: string; value: string }) {
    return (
        <div className="flex items-center gap-1.5 rounded border border-slate-200 bg-slate-50 px-2 py-1 text-xs">
            <span className="text-slate-400">{field}:</span>
            <span className="font-semibold text-slate-700">{value}</span>
            <button className="ml-1 text-slate-300 hover:text-slate-600"><X className="size-3" /></button>
        </div>
    );
}

/* ---------------- Form View ---------------- */

type SideTab = "activity" | "comments";

function FormView({ module: mod, doc, onBack }: { module: Module; doc: Doc; onBack: () => void }) {
    const [sideTab, setSideTab] = useState<SideTab>("activity");
    const [sidePanelOpen, setSidePanelOpen] = useState<boolean>(true);

    return (
        <div className="flex min-h-full flex-col">
            <header className="sticky top-0 z-10 flex items-center justify-between border-b border-slate-200 bg-white/95 px-8 py-3 shadow-xs backdrop-blur-sm">
                <div className="flex items-center gap-4">
                    <button onClick={onBack} className="flex items-center gap-1 rounded p-1 text-slate-500 hover:bg-slate-100 hover:text-slate-700">
                        <ArrowLeft className="size-4" />
                    </button>
                    <nav className="flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
                        <span>{mod.name}</span>
                        <ChevronRight className="size-3" />
                        <button onClick={onBack} className="hover:text-emerald-600">{doc.name}</button>
                        <ChevronRight className="size-3" />
                        <span className="font-mono text-slate-700">WO-2026-0042</span>
                    </nav>
                    <StatusPill tone="emerald" label="In Progress" />
                    <span className="hidden text-xs text-slate-400 md:inline">
            · Last saved 2 min ago by Sarah Jenkins
          </span>
                </div>
                <div className="flex items-center gap-2">
                    {!sidePanelOpen && (
                        <button
                            onClick={() => setSidePanelOpen(true)}
                            className="flex items-center gap-1.5 rounded border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-600 shadow-xs transition-colors hover:bg-slate-50"
                            title="Open activity panel"
                        >
                            <PanelRightOpen className="size-3.5" />
                            Activity
                        </button>
                    )}
                    <button onClick={onBack} className="rounded border border-transparent px-3 py-1.5 text-sm font-medium text-slate-600 transition-colors hover:bg-slate-100">
                        Discard
                    </button>
                    <button className="flex items-center gap-1.5 rounded border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-xs transition-colors hover:bg-slate-50">
                        Actions <ChevronDown className="size-3.5" />
                    </button>
                    <button className="rounded bg-emerald-500 px-5 py-1.5 text-sm font-semibold text-white shadow-sm shadow-emerald-500/20 transition-colors hover:bg-emerald-600">
                        Save Record
                    </button>
                </div>
            </header>

            <div className="flex gap-8 p-8">
                <div className="min-w-0 flex-1 space-y-6">
                    <FormSection title="General Information" subtitle="Customer & service classification">
                        <Field label="Customer Name" value="Global Logistics Corp" />
                        <Field label="Service Type" type="select" options={["Standard Maintenance", "Emergency Repair", "Inspection"]} />
                        <Field label="Priority" type="select" options={["High", "Medium", "Low"]} />
                        <Field label="Scheduled Date" type="date" value="2026-02-14" />
                        <Field
                            full
                            label="Fault Description"
                            type="textarea"
                            value="Intermittent power failure in main cooling unit. Requires immediate diagnostic and potential component replacement of the compressor seal assembly."
                        />
                    </FormSection>

                    <FormSection title="Assignment & Site" subtitle="Where and who">
                        <Field label="Site Location" value="Warehouse 04 — Bay 12" />
                        <Field label="Assigned Technician" type="select" options={["Sarah Jenkins", "Marcus Thorne", "Aiko Tanaka"]} />
                        <Field label="Estimated Hours" value="4.5" />
                        <Field label="Cost Center" type="select" options={["Operations - NA01", "Logistics - NA02"]} />
                    </FormSection>

                    <FormSection title="Attachments & Files" subtitle="Evidence and documentation">
                        <div className="col-span-2">
                            <div className="group flex cursor-pointer flex-col items-center justify-center rounded-lg border-2 border-dashed border-slate-200 bg-slate-50 p-8 transition-colors hover:border-emerald-400/60 hover:bg-emerald-50/30">
                                <div className="mb-3 grid size-10 place-items-center rounded-full bg-slate-200 transition-colors group-hover:bg-emerald-100">
                                    <Upload className="size-4 text-slate-500 group-hover:text-emerald-600" />
                                </div>
                                <p className="text-sm font-medium text-slate-700">Click or drag files to upload</p>
                                <p className="mt-1 text-[10px] uppercase tracking-tighter text-slate-400">
                                    PNG, PDF, XLSX up to 10MB
                                </p>
                            </div>
                            <div className="mt-4 space-y-2">
                                <FileChip name="diagnostic_report_oct.pdf" size="1.4 MB" />
                                <FileChip name="cooling_unit_schematic.png" size="820 KB" />
                            </div>
                        </div>
                    </FormSection>
                </div>

                {/* Collapsible side panel */}
                {sidePanelOpen && (
                    <aside className="w-80 flex-shrink-0">
                        <div className="sticky top-24">
                            <div className="mb-3 flex items-center gap-1 rounded-lg border border-slate-200 bg-white p-1 shadow-xs">
                                <button
                                    onClick={() => setSideTab("activity")}
                                    className={
                                        "flex flex-1 items-center justify-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold transition-colors " +
                                        (sideTab === "activity"
                                            ? "bg-slate-900 text-white"
                                            : "text-slate-500 hover:bg-slate-100")
                                    }
                                >
                                    <Activity className="size-3.5" />
                                    Activity
                                    <span className={"rounded px-1.5 py-0.5 text-[10px] " + (sideTab === "activity" ? "bg-white/15" : "bg-slate-100")}>4</span>
                                </button>
                                <button
                                    onClick={() => setSideTab("comments")}
                                    className={
                                        "flex flex-1 items-center justify-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold transition-colors " +
                                        (sideTab === "comments"
                                            ? "bg-slate-900 text-white"
                                            : "text-slate-500 hover:bg-slate-100")
                                    }
                                >
                                    <MessageSquare className="size-3.5" />
                                    Comments
                                    <span className={"rounded px-1.5 py-0.5 text-[10px] " + (sideTab === "comments" ? "bg-white/15" : "bg-slate-100")}>2</span>
                                </button>
                                <button
                                    onClick={() => setSidePanelOpen(false)}
                                    className="ml-1 grid size-7 place-items-center rounded-md text-slate-400 hover:bg-slate-100 hover:text-slate-700"
                                    title="Collapse panel"
                                >
                                    <PanelRightClose className="size-3.5" />
                                </button>
                            </div>

                            {sideTab === "activity" ? <ActivityPanel /> : <CommentsPanel />}
                        </div>
                    </aside>
                )}
            </div>
        </div>
    );
}

/* ---------------- Activity Panel (audit trail with diffs) ---------------- */

function ActivityPanel() {
    return (
        <div>
            <div className="mb-3 flex items-center justify-between px-1">
                <div>
                    <h3 className="text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Audit Trail
                    </h3>
                    <p className="mt-0.5 text-[10px] text-slate-400">System-generated, immutable</p>
                </div>
                <button className="text-[10px] font-semibold uppercase tracking-wide text-emerald-600 hover:underline">
                    Full log
                </button>
            </div>

            <div className="relative space-y-0 before:absolute before:bottom-2 before:left-3 before:top-2 before:w-px before:bg-slate-200">
                <TimelineItem
                    icon={<Activity className="size-3 text-white" />}
                    dotClass="bg-emerald-500"
                    meta="Status change · 2h ago · Sarah Jenkins"
                >
                    <DiffBlock
                        field="status"
                        from="Draft"
                        to="In Progress"
                        fromTone="slate"
                        toTone="emerald"
                    />
                </TimelineItem>

                <TimelineItem
                    icon={<FileText className="size-3 text-white" />}
                    dotClass="bg-blue-500"
                    meta="Field updated · 6h ago · Julian Drane"
                >
                    <DiffBlock field="priority" from="Medium" to="High" fromTone="slate" toTone="amber" />
                </TimelineItem>

                <TimelineItem
                    icon={<FileText className="size-3 text-white" />}
                    dotClass="bg-blue-500"
                    meta="Field updated · 6h ago · Julian Drane"
                >
                    <DiffBlock
                        field="fault_description"
                        multiline
                        from="Intermittent power failure in main cooling unit."
                        to="Intermittent power failure in main cooling unit. Requires immediate diagnostic and potential component replacement of the compressor seal assembly."
                    />
                </TimelineItem>

                <TimelineItem
                    icon={<Paperclip className="size-3 text-white" />}
                    dotClass="bg-slate-400"
                    meta="Attachment added · 5h ago · Sarah Jenkins"
                >
                    <div className="rounded-md border border-slate-200 bg-white px-2.5 py-1.5 font-mono text-[11px] text-slate-700">
                        + signature.png <span className="text-slate-400">(248 KB)</span>
                    </div>
                </TimelineItem>

                <TimelineItem
                    icon={<Plus className="size-3 text-white" />}
                    dotClass="bg-slate-300"
                    meta="Record created · yesterday · Julian Drane"
                >
                    <div className="text-slate-500">Initial revision committed.</div>
                </TimelineItem>
            </div>
        </div>
    );
}

function DiffBlock({
                       field,
                       from,
                       to,
                       fromTone,
                       toTone,
                       multiline,
                   }: {
    field: string;
    from: string;
    to: string;
    fromTone?: string;
    toTone?: string;
    multiline?: boolean;
}) {
    const pillTones: Record<string, string> = {
        emerald: "bg-emerald-50 text-emerald-700 ring-emerald-200",
        slate: "bg-slate-100 text-slate-600 ring-slate-200",
        amber: "bg-amber-50 text-amber-700 ring-amber-200",
        blue: "bg-blue-50 text-blue-700 ring-blue-200",
        red: "bg-red-50 text-red-700 ring-red-200",
    };
    if (!multiline) {
        return (
            <div className="space-y-1">
                <div className="font-mono text-[10px] uppercase tracking-wider text-slate-400">
                    {field}
                </div>
                <div className="flex items-center gap-2 text-xs">
                    {fromTone ? (
                        <span className={"rounded-full px-2 py-0.5 text-[10px] font-bold uppercase ring-1 ring-inset " + (pillTones[fromTone] ?? pillTones.slate)}>
              {from}
            </span>
                    ) : (
                        <span className="rounded bg-rose-50 px-1.5 py-0.5 font-mono text-[11px] text-rose-700 line-through">
              {from}
            </span>
                    )}
                    <ChevronRight className="size-3 text-slate-300" />
                    {toTone ? (
                        <span className={"rounded-full px-2 py-0.5 text-[10px] font-bold uppercase ring-1 ring-inset " + (pillTones[toTone] ?? pillTones.slate)}>
              {to}
            </span>
                    ) : (
                        <span className="rounded bg-emerald-50 px-1.5 py-0.5 font-mono text-[11px] text-emerald-700">
              {to}
            </span>
                    )}
                </div>
            </div>
        );
    }
    return (
        <div className="space-y-1">
            <div className="font-mono text-[10px] uppercase tracking-wider text-slate-400">{field}</div>
            <div className="overflow-hidden rounded-md border border-slate-200 font-mono text-[11px] leading-relaxed">
                <div className="flex items-start gap-2 border-b border-slate-100 bg-rose-50/60 px-2 py-1 text-rose-700">
                    <span className="font-bold">−</span>
                    <span className="flex-1 break-words">{from}</span>
                </div>
                <div className="flex items-start gap-2 bg-emerald-50/60 px-2 py-1 text-emerald-700">
                    <span className="font-bold">+</span>
                    <span className="flex-1 break-words">{to}</span>
                </div>
            </div>
        </div>
    );
}

/* ---------------- Comments Panel ---------------- */

function CommentsPanel() {
    return (
        <div>
            <div className="mb-3 flex items-center justify-between px-1">
                <div>
                    <h3 className="text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Discussion
                    </h3>
                    <p className="mt-0.5 text-[10px] text-slate-400">User comments and mentions</p>
                </div>
            </div>

            <div className="space-y-3">
                <CommentItem
                    author="Sarah Jenkins"
                    initials="SJ"
                    time="14:32"
                    tone="from-emerald-500 to-emerald-700"
                >
                    Checked the diagnostics on the cooling assembly. Voltage looks stable but
                    compressor vibration is excessive. Will need a follow-up after replacing the
                    seal kit.
                </CommentItem>

                <CommentItem
                    author="Marcus Thorne"
                    initials="MT"
                    time="yesterday"
                    tone="from-blue-500 to-blue-700"
                >
                    @Sarah I've got the spare seal kit in Bay 3 — already pulled from inventory.
                </CommentItem>
            </div>

            <div className="mt-4 rounded-lg border border-slate-200 bg-white p-3 shadow-xs">
        <textarea
            rows={3}
            placeholder="Write a comment… use @ to mention"
            className="w-full resize-none text-sm outline-hidden placeholder:text-slate-400"
        />
                <div className="flex items-center justify-between border-t border-slate-100 pt-2">
                    <div className="flex items-center gap-1">
                        <button className="rounded p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600">
                            <Paperclip className="size-4" />
                        </button>
                        <button className="rounded p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600">
                            <AtSign className="size-4" />
                        </button>
                    </div>
                    <button className="rounded bg-emerald-500 px-3 py-1 text-xs font-semibold text-white hover:bg-emerald-600">
                        Post comment
                    </button>
                </div>
            </div>
        </div>
    );
}

function CommentItem({
                         author,
                         initials,
                         time,
                         tone,
                         children,
                     }: {
    author: string;
    initials: string;
    time: string;
    tone: string;
    children: React.ReactNode;
}) {
    return (
        <div className="flex gap-3">
            <div className={"grid size-8 flex-shrink-0 place-items-center rounded-full bg-gradient-to-br text-[10px] font-bold text-white " + tone}>
                {initials}
            </div>
            <div className="flex-1 rounded-lg border border-slate-200 bg-white p-3 shadow-xs">
                <div className="mb-1 flex items-center justify-between">
                    <span className="text-xs font-semibold text-slate-700">{author}</span>
                    <span className="text-[10px] text-slate-400">{time}</span>
                </div>
                <p className="text-sm leading-relaxed text-slate-600">{children}</p>
            </div>
        </div>
    );
}

/* ---------------- Form Builder (Dev-only) ---------------- */

const paletteFields = [
    { type: "text", label: "Text", icon: Type },
    { type: "textarea", label: "Long Text", icon: AlignLeft },
    { type: "number", label: "Number", icon: Hash },
    { type: "select", label: "Select", icon: ListIcon },
    { type: "date", label: "Date", icon: Calendar },
    { type: "toggle", label: "Toggle", icon: ToggleLeft },
];

type BuilderField = { id: string; type: string; label: string; required: boolean };

function BuilderView({ module: mod, onBack }: { module: Module; onBack: () => void }) {
    const [fields, setFields] = useState<BuilderField[]>([
        { id: "f1", type: "text", label: "Customer Name", required: true },
        { id: "f2", type: "select", label: "Service Type", required: true },
        { id: "f3", type: "date", label: "Scheduled Date", required: false },
        { id: "f4", type: "textarea", label: "Fault Description", required: false },
    ]);
    const [selectedId, setSelectedId] = useState<string>("f2");
    const [docName, setDocName] = useState<string>("New Document");
    const selected = fields.find((f) => f.id === selectedId);

    const addField = (type: string, label: string) => {
        const id = "f" + (fields.length + 1) + Date.now().toString(36).slice(-3);
        setFields([...fields, { id, type, label: label + " Field", required: false }]);
        setSelectedId(id);
    };

    const removeField = (id: string) => {
        setFields(fields.filter((f) => f.id !== id));
    };

    const updateSelected = (patch: Partial<BuilderField>) => {
        if (!selected) return;
        setFields(fields.map((f) => (f.id === selected.id ? { ...f, ...patch } : f)));
    };

    return (
        <div className="flex h-full flex-col">
            <header className="flex items-center justify-between border-b border-slate-200 bg-white px-8 py-3 shadow-xs">
                <div className="flex items-center gap-4">
                    <button onClick={onBack} className="flex items-center gap-1 rounded p-1 text-slate-500 hover:bg-slate-100 hover:text-slate-700">
                        <ArrowLeft className="size-4" />
                    </button>
                    <nav className="flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
                        <span className="rounded-sm bg-amber-100 px-1.5 py-0.5 font-mono text-amber-700">DEV</span>
                        <span>{mod.name}</span>
                        <ChevronRight className="size-3" />
                        <span>Form Builder</span>
                        <ChevronRight className="size-3" />
                        <input
                            value={docName}
                            onChange={(e) => setDocName(e.target.value)}
                            className="rounded border border-transparent bg-transparent px-1 text-slate-700 outline-hidden hover:bg-slate-100 focus:border-amber-300 focus:bg-white"
                        />
                    </nav>
                    <span className="rounded bg-slate-100 px-2 py-0.5 font-mono text-[10px] text-slate-600">
            doctype: {docName.toLowerCase().replace(/\s+/g, "_")}.json
          </span>
                </div>
                <div className="flex items-center gap-2">
                    <button className="rounded border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50">
                        Preview
                    </button>
                    <button className="flex items-center gap-1.5 rounded bg-amber-500 px-3.5 py-1.5 text-sm font-semibold text-white shadow-sm shadow-amber-500/20 hover:bg-amber-600">
                        <Save className="size-4" />
                        Save Schema
                    </button>
                </div>
            </header>

            <div className="grid flex-1 grid-cols-[240px_1fr_280px] gap-0 overflow-hidden">
                <div className="overflow-y-auto border-r border-slate-200 bg-white p-4">
                    <h3 className="mb-3 text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Field Palette
                    </h3>
                    <div className="space-y-1.5">
                        {paletteFields.map((p) => {
                            const Icon = p.icon;
                            return (
                                <button
                                    key={p.type}
                                    onClick={() => addField(p.type, p.label)}
                                    className="group flex w-full items-center gap-2 rounded-md border border-slate-200 bg-white px-3 py-2 text-left text-sm transition-colors hover:border-amber-300 hover:bg-amber-50"
                                >
                                    <Icon className="size-4 text-slate-500 group-hover:text-amber-600" />
                                    <span className="font-medium text-slate-700">{p.label}</span>
                                    <Plus className="ml-auto size-3.5 text-slate-300 group-hover:text-amber-500" />
                                </button>
                            );
                        })}
                    </div>

                    <div className="mt-6 rounded-lg border border-dashed border-slate-200 bg-slate-50 p-3 text-[10px] text-slate-500">
                        <p className="font-semibold uppercase tracking-widest text-slate-400">Tip</p>
                        <p className="mt-1 leading-relaxed">
                            Click a palette field to add. Click a row on the canvas to edit its properties.
                        </p>
                    </div>
                </div>

                <div className="overflow-y-auto bg-[#f8fafc] p-6">
                    <div className="mx-auto max-w-2xl">
                        <div className="mb-4 flex items-center justify-between">
                            <h2 className="text-sm font-bold uppercase tracking-widest text-slate-500">
                                Canvas — {docName}
                            </h2>
                            <span className="text-[10px] text-slate-400">{fields.length} fields</span>
                        </div>

                        <div className="space-y-2 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                            {fields.map((f) => {
                                const isSel = f.id === selectedId;
                                const icon = paletteFields.find((p) => p.type === f.type)?.icon ?? Type;
                                const Icon = icon;
                                return (
                                    <button
                                        key={f.id}
                                        onClick={() => setSelectedId(f.id)}
                                        className={
                                            "group flex w-full items-center gap-3 rounded-lg border px-3 py-2.5 text-left transition-colors " +
                                            (isSel
                                                ? "border-amber-400 bg-amber-50/50 ring-1 ring-amber-300"
                                                : "border-slate-200 bg-white hover:bg-slate-50")
                                        }
                                    >
                                        <GripVertical className="size-4 text-slate-300" />
                                        <Icon className="size-4 text-slate-500" />
                                        <div className="flex-1">
                                            <div className="text-sm font-medium text-slate-800">
                                                {f.label}
                                                {f.required && <span className="ml-1 text-rose-500">*</span>}
                                            </div>
                                            <div className="font-mono text-[10px] uppercase tracking-wider text-slate-400">
                                                {f.type} · {f.id}
                                            </div>
                                        </div>
                                        <button
                                            onClick={(e) => { e.stopPropagation(); removeField(f.id); }}
                                            className="opacity-0 transition-opacity hover:text-rose-600 group-hover:opacity-100"
                                        >
                                            <Trash2 className="size-4" />
                                        </button>
                                    </button>
                                );
                            })}

                            {fields.length === 0 && (
                                <div className="rounded-lg border-2 border-dashed border-slate-200 p-8 text-center text-xs text-slate-400">
                                    Add a field from the palette to begin.
                                </div>
                            )}
                        </div>
                    </div>
                </div>

                <div className="overflow-y-auto border-l border-slate-200 bg-white p-4">
                    <h3 className="mb-3 text-[10px] font-bold uppercase tracking-widest text-slate-500">
                        Properties
                    </h3>
                    {selected ? (
                        <div className="space-y-4">
                            <div>
                                <label className="text-[11px] font-bold uppercase tracking-wider text-slate-500">Label</label>
                                <input
                                    value={selected.label}
                                    onChange={(e) => updateSelected({ label: e.target.value })}
                                    className="mt-1 w-full rounded-md border border-slate-200 bg-slate-50 px-3 py-1.5 text-sm outline-hidden focus:border-amber-500 focus:bg-white focus:ring-1 focus:ring-amber-500/20"
                                />
                            </div>
                            <div>
                                <label className="text-[11px] font-bold uppercase tracking-wider text-slate-500">Type</label>
                                <select
                                    value={selected.type}
                                    onChange={(e) => updateSelected({ type: e.target.value })}
                                    className="mt-1 w-full rounded-md border border-slate-200 bg-slate-50 px-3 py-1.5 text-sm outline-hidden focus:border-amber-500 focus:bg-white focus:ring-1 focus:ring-amber-500/20"
                                >
                                    {paletteFields.map((p) => <option key={p.type} value={p.type}>{p.label}</option>)}
                                </select>
                            </div>
                            <div>
                                <label className="text-[11px] font-bold uppercase tracking-wider text-slate-500">Field Key</label>
                                <input
                                    defaultValue={selected.id}
                                    className="mt-1 w-full rounded-md border border-slate-200 bg-slate-50 px-3 py-1.5 font-mono text-xs outline-hidden focus:border-amber-500 focus:bg-white"
                                />
                            </div>
                            <label className="flex cursor-pointer items-center justify-between rounded-md border border-slate-200 bg-slate-50 px-3 py-2">
                                <span className="text-xs font-semibold text-slate-700">Required</span>
                                <input
                                    type="checkbox"
                                    checked={selected.required}
                                    onChange={(e) => updateSelected({ required: e.target.checked })}
                                    className="accent-amber-500"
                                />
                            </label>

                            <div className="rounded-md border border-slate-200 bg-slate-900 p-3">
                                <div className="mb-1 text-[10px] font-bold uppercase tracking-widest text-slate-400">JSON</div>
                                <pre className="overflow-x-auto font-mono text-[10px] leading-relaxed text-emerald-300">
{JSON.stringify(selected, null, 2)}
                </pre>
                            </div>
                        </div>
                    ) : (
                        <p className="text-xs text-slate-400">Select a field on the canvas to edit its properties.</p>
                    )}
                </div>
            </div>
        </div>
    );
}

/* ---------------- Shared form bits ---------------- */

function FormSection({
                         title,
                         subtitle,
                         children,
                     }: {
    title: string;
    subtitle?: string;
    children: React.ReactNode;
}) {
    return (
        <section className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
            <div className="flex items-center justify-between border-b border-slate-100 bg-slate-50/50 px-6 py-3.5">
                <div>
                    <h3 className="text-sm font-bold tracking-tight text-slate-800">{title}</h3>
                    {subtitle && <p className="mt-0.5 text-[11px] text-slate-400">{subtitle}</p>}
                </div>
                <button className="text-slate-400 hover:text-slate-600">
                    <MoreHorizontal className="size-4" />
                </button>
            </div>
            <div className="grid grid-cols-2 gap-x-8 gap-y-5 p-6">{children}</div>
        </section>
    );
}

function Field({
                   label,
                   value,
                   type = "text",
                   options,
                   full,
               }: {
    label: string;
    value?: string;
    type?: "text" | "select" | "textarea" | "date";
    options?: string[];
    full?: boolean;
}) {
    const baseInput =
        "w-full rounded-md border border-slate-200 bg-slate-50 px-3 py-2 text-sm outline-hidden transition-colors focus:border-emerald-500 focus:bg-white focus:ring-1 focus:ring-emerald-500/20";
    return (
        <div className={"space-y-1.5 " + (full ? "col-span-2" : "")}>
            <label className="text-[11px] font-bold uppercase tracking-wider text-slate-500">{label}</label>
            {type === "select" ? (
                <select className={baseInput} defaultValue={options?.[0]}>
                    {options?.map((o) => <option key={o}>{o}</option>)}
                </select>
            ) : type === "textarea" ? (
                <textarea rows={3} className={baseInput} defaultValue={value} />
            ) : (
                <input type={type} className={baseInput} defaultValue={value} />
            )}
        </div>
    );
}

function FileChip({ name, size }: { name: string; size: string }) {
    return (
        <div className="flex items-center rounded-md border border-slate-200 bg-white p-2">
            <div className="mr-3 grid size-8 place-items-center rounded bg-slate-100">
                <FileText className="size-4 text-slate-500" />
            </div>
            <div className="flex-1">
                <div className="text-xs font-medium text-slate-700">{name}</div>
                <div className="text-[10px] uppercase tracking-tighter text-slate-400">{size}</div>
            </div>
            <button className="text-slate-300 hover:text-slate-600"><X className="size-4" /></button>
        </div>
    );
}

function TimelineItem({
                          icon,
                          dotClass,
                          meta,
                          children,
                      }: {
    icon: React.ReactNode;
    dotClass: string;
    meta: string;
    children: React.ReactNode;
}) {
    return (
        <div className="relative pb-6 pl-10">
            <div className={"absolute left-0 top-0.5 grid size-6 place-items-center rounded-full ring-4 ring-[#f8fafc] " + dotClass}>
                {icon}
            </div>
            <div className="flex flex-col">
                <span className="text-[10px] font-semibold uppercase tracking-tight text-slate-400">{meta}</span>
                <div className="mt-1.5 text-sm text-slate-600">{children}</div>
            </div>
        </div>
    );
}
