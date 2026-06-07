package com.baobab.task.controller;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.service.DocumentService;
import com.baobab.core.context.BaobabLocal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TimesheetValidationHookTest {

    private HookManager hookManager;
    private DocumentService<BaobabDocument> documentService;
    private TimesheetValidationHook hook;
    private BiConsumer<BaobabDocument, BaobabLocal.Context> registeredHandler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        hookManager = mock(HookManager.class);
        documentService = mock(DocumentService.class);
        hook = new TimesheetValidationHook(hookManager, documentService);

        hook.afterPropertiesSet();

        ArgumentCaptor<BiConsumer<BaobabDocument, BaobabLocal.Context>> captor = ArgumentCaptor
                .forClass(BiConsumer.class);
        verify(hookManager).register(eq("Timesheet"), eq(HookEvent.BEFORE_SAVE), captor.capture());
        registeredHandler = captor.getValue();
    }

    @Test
    void shouldThrowExceptionWhenTimesheetDateIsBeforeProjectStart() {
        BaobabDocument project = new com.baobab.task.document.Project();
        project.setData(Map.of("start_date", "2026-05-01", "end_date", "2026-05-31"));
        when(documentService.getDocument("Project", "P01")).thenReturn(Optional.of(project));

        BaobabDocument timesheet = new com.baobab.task.document.Timesheet();
        timesheet.setData(Map.of("project", "P01", "log_date", "2026-04-15"));

        Exception ex = assertThrows(RuntimeException.class, () -> registeredHandler.accept(timesheet, null));
        assertThat(ex.getMessage()).contains("Timesheet date cannot be before Project start date");
    }

    @Test
    void shouldThrowExceptionWhenTimesheetDateIsAfterProjectEnd() {
        BaobabDocument project = new com.baobab.task.document.Project();
        project.setData(Map.of("start_date", "2026-05-01", "end_date", "2026-05-31"));
        when(documentService.getDocument("Project", "P01")).thenReturn(Optional.of(project));

        BaobabDocument timesheet = new com.baobab.task.document.Timesheet();
        timesheet.setData(Map.of("project", "P01", "log_date", "2026-06-01"));

        Exception ex = assertThrows(RuntimeException.class, () -> registeredHandler.accept(timesheet, null));
        assertThat(ex.getMessage()).contains("Timesheet date cannot be after Project end date");
    }

    @Test
    void shouldPassWhenTimesheetDateIsWithinProjectDates() {
        BaobabDocument project = new com.baobab.task.document.Project();
        project.setData(Map.of("start_date", "2026-05-01", "end_date", "2026-05-31"));
        when(documentService.getDocument("Project", "P01")).thenReturn(Optional.of(project));

        BaobabDocument timesheet = new com.baobab.task.document.Timesheet();
        timesheet.setData(Map.of("project", "P01", "log_date", "2026-05-15"));

        // Should not throw
        registeredHandler.accept(timesheet, null);
    }
}
