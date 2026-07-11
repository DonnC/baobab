package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
@Order(260)
@Slf4j
public class WebPageBootstrapper implements ApplicationRunner {

    private static final String TASK_PAGE_ROUTE = "/task/operations-overview";

    private final DocumentService<BaobabDocument> documentService;

    public WebPageBootstrapper(DocumentService<BaobabDocument> documentService) {
        this.documentService = documentService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String tenantId : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            seedTaskOverviewPage(tenantId);
        }
    }

    private void seedTaskOverviewPage(String tenantId) {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true));
        try {
            Optional<BaobabDocument> existing = documentService.getList(
                    BaobabConstants.Resources.WEB_PAGE,
                    List.of(new FilterCriterion("route_path", SqlFilterOperator.EQ, TASK_PAGE_ROUTE)),
                    1,
                    0).stream().findFirst();
            GenericDocument page = new GenericDocument();
            page.setResourceType(BaobabConstants.Resources.WEB_PAGE);
            existing.ifPresent(current -> {
                page.setId(current.getId());
                page.setName(current.getName());
            });
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("title", "Task Operations Overview");
            payload.put("module", "task");
            payload.put("route_path", TASK_PAGE_ROUTE);
            payload.put("page_type", "Dashboard");
            payload.put("enabled", true);
            payload.put("is_public", false);
            payload.put("icon", "blocks");
            payload.put("component_name", "TaskOperationsOverview");
            payload.put("template", """
                    <section class="space-y-6">
                      <header class="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
                        <p class="text-xs uppercase tracking-[0.28em] text-slate-400">Task app</p>
                        <h1 class="mt-2 text-3xl font-semibold text-slate-900">Operations overview</h1>
                        <p class="mt-2 max-w-2xl text-sm text-slate-500">
                          Monitor active work, late tasks, and the most recent projects without leaving the Baobab desk shell.
                        </p>
                      </header>
                      <section id="task-overview-cards" class="grid gap-4 md:grid-cols-3"></section>
                      <section class="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm">
                        <div class="flex items-center justify-between">
                          <div>
                            <p class="text-xs uppercase tracking-[0.28em] text-slate-400">Late tasks</p>
                            <h2 class="mt-2 text-xl font-semibold text-slate-900">Needs attention</h2>
                          </div>
                          <button data-action="open-tasks" class="inline-flex h-10 items-center rounded-xl border border-slate-200 px-4 text-sm font-medium text-slate-700 transition hover:border-slate-300 hover:text-slate-900">
                            Open Task list
                          </button>
                        </div>
                        <div id="task-overview-list" class="mt-5 space-y-3"></div>
                      </section>
                    </section>
                    """);
            payload.put("styles", """
                    .task-overview-card {
                      border-radius: 1rem;
                      border: 1px solid rgb(226 232 240);
                      background: white;
                      padding: 1.25rem;
                      box-shadow: 0 6px 20px rgba(15, 23, 42, 0.05);
                    }
                    .task-overview-value {
                      margin-top: 0.5rem;
                      font-size: 2rem;
                      font-weight: 600;
                      color: rgb(15 23 42);
                    }
                    .task-overview-item {
                      display: flex;
                      justify-content: space-between;
                      gap: 1rem;
                      border-radius: 0.85rem;
                      border: 1px solid rgb(226 232 240);
                      padding: 0.9rem 1rem;
                    }
                    .task-overview-pill {
                      display: inline-flex;
                      align-items: center;
                      border-radius: 999px;
                      padding: 0.18rem 0.65rem;
                      font-size: 0.75rem;
                      font-weight: 600;
                      background: rgb(239 246 255);
                      color: rgb(30 64 175);
                    }
                    """);
            payload.put("script", """
                    const [projects, tasks] = await Promise.all([
                      baobab.list('Project', { limit: 50, offset: 0 }),
                      baobab.list('Task', { limit: 50, offset: 0 })
                    ]);

                    const lateTasks = tasks
                      .filter(task => Boolean(task.due_date) && /open|pending|review/i.test(String(task.status ?? '')))
                      .slice(0, 6);

                    const cards = [
                      { label: 'Projects', value: projects.length, hint: 'All loaded project records' },
                      { label: 'Tasks', value: tasks.length, hint: 'All loaded task records' },
                      { label: 'Late focus', value: lateTasks.length, hint: 'Open tasks with due dates set' }
                    ];

                    const cardHost = page.query('#task-overview-cards');
                    cardHost.innerHTML = cards.map(card => `
                      <article class="task-overview-card">
                        <p class="text-xs uppercase tracking-[0.28em] text-slate-400">${card.label}</p>
                        <div class="task-overview-value">${card.value}</div>
                        <p class="mt-2 text-sm text-slate-500">${card.hint}</p>
                      </article>
                    `).join('');

                    const listHost = page.query('#task-overview-list');
                    if (lateTasks.length === 0) {
                      listHost.innerHTML = '<div class="rounded-2xl border border-dashed border-slate-200 px-4 py-6 text-sm text-slate-500">No late tasks right now.</div>';
                    } else {
                      listHost.innerHTML = lateTasks.map(task => `
                        <article class="task-overview-item">
                          <div>
                            <p class="text-sm font-semibold text-slate-900">${task.subject ?? task.name}</p>
                            <p class="mt-1 text-xs text-slate-500">${task.description ?? 'No description'}</p>
                          </div>
                          <div class="text-right">
                            <span class="task-overview-pill">${task.status ?? 'Open'}</span>
                            <p class="mt-2 text-xs text-slate-500">${task.due_date ?? 'No due date'}</p>
                          </div>
                        </article>
                      `).join('');
                    }

                    page.query('[data-action="open-tasks"]')?.addEventListener('click', () => {
                      baobab.navigate('/desk/app/Task');
                    });
                    """);
            documentService.hydrateDocument(BaobabConstants.Resources.WEB_PAGE, page, payload);
            if (existing.isPresent()) {
                documentService.save(page);
            } else {
                documentService.insert(BaobabConstants.Resources.WEB_PAGE, page);
            }
            log.debug("Ensured task overview WebPage for tenant {}", tenantId);
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }
}
