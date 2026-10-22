package ${basePackage}.service;

import ${basePackage}.document.${className};
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for ${name}.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class ${className}Service extends DocumentService<${className}> {

    public ${className}Service(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ${className}.class);
    }
}
