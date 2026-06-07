package com.baobab.task.controller;

import com.baobab.core.document.MissingResourceException;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.service.DocumentService;
import com.baobab.core.document.BaobabDocument;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

@Component
public class TimesheetValidationHook implements InitializingBean {

    private final HookManager hookManager;
    private final DocumentService<BaobabDocument> documentService;

    public TimesheetValidationHook(HookManager hookManager, DocumentService<BaobabDocument> documentService) {
        this.hookManager = hookManager;
        this.documentService = documentService;
    }

    @Override
    public void afterPropertiesSet() {
        hookManager.register("Timesheet", HookEvent.BEFORE_SAVE, (doc, ctx) -> {
            Map<String, Object> data = doc.getData();
            if (data == null)
                return;

            String projectId = (String) data.get("project");
            String logDateStr = (String) data.get("log_date");

            if (projectId != null && logDateStr != null) {
                LocalDate logDate = LocalDate.parse(logDateStr);

                Optional<BaobabDocument> projectOpt = documentService.getDocument("Project", projectId);
                if (projectOpt.isPresent()) {
                    BaobabDocument project = projectOpt.get();
                    String startDateStr = (String) project.getData().get("start_date");
                    String endDateStr = (String) project.getData().get("end_date");

                    if (startDateStr != null) {
                        LocalDate startDate = LocalDate.parse(startDateStr);
                        if (logDate.isBefore(startDate)) {
                            throw new RuntimeException(
                                    "Validation Error: Timesheet date cannot be before Project start date (" + startDate
                                            + ")");
                        }
                    }

                    if (endDateStr != null) {
                        LocalDate endDate = LocalDate.parse(endDateStr);
                        if (logDate.isAfter(endDate)) {
                            throw new RuntimeException(
                                    "Validation Error: Timesheet date cannot be after Project end date (" + endDate
                                            + ")");
                        }
                    }
                }
            }
        });
    }
}
