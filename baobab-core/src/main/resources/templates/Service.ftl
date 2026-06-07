package ${basePackage}.service;

import com.baobab.core.service.BaseDocumentService;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Primary;

/**
 * Developer-owned service extension for ${className}.
 * Add custom business logic, validation, and hooks here.
 */
@Service
@Primary
public class ${className}Service extends _${className}Service {

    public ${className}Service(BaseDocumentService baseService) {
        super(baseService);
    }

    // Add your custom methods here
}
