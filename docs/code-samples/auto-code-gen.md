For a Java Spring solution that dynamically generates a class from a JSON input using a template, **FreeMarker** is an excellent choice. It’s a powerful templating engine that can generate any text-based output, including `.java` source files, which can then be compiled and integrated into your application.

Here is a step-by-step Spring Boot solution using FreeMarker to achieve your goal.

---

### 1. Project Setup 🏗️

First, you'll need a Spring Boot project. If you're starting from scratch, you can use the Spring Initializr to generate a project with the necessary dependencies:

* **Spring Web**: For creating a REST endpoint to receive the JSON.
* **FreeMarker**: The templating engine for code generation.
* **Spring Boot DevTools**: For automatic application restarts during development, which is crucial for this use case.

Your `pom.xml` should include these dependencies:

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-freemarker</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-devtools</artifactId>
        <scope>runtime</scope>
        <optional>true</optional>
    </dependency>
</dependencies>

```

---

### 2. The FreeMarker Template (`Loan.ftl`) 📄

Create a FreeMarker template file that defines the structure of your Java class. Save this file as `Loan.ftl` in your `src/main/resources/templates` directory. FreeMarker templates use placeholders and directives to inject dynamic content.

```freemarker
<#-- Loan.ftl -->
package com.example.demo;

import java.math.BigDecimal;
import java.time.ZonedDateTime;

public class Loan {

<#list fields as field>
    private ${field.type} ${field.name};
</#list>

    // Constructors, Getters, and Setters can be added below.
    // They can also be generated dynamically with a more complex template.
}

```

* **`<#list fields as field>`**: This is a FreeMarker directive that iterates over a list of `fields` that you will provide from your Java code.
* **`${field.type}` and `${field.name}**`: These are FreeMarker expressions that will be replaced with the actual values from each field object.

---

### 3. The Backend Logic (Java Service) 💻

Create a Spring service or component that will handle the FreeMarker processing. This service will:

1. Receive the JSON payload.
2. Parse the JSON to extract the field information.
3. Prepare a data model for FreeMarker.
4. Use the FreeMarker configuration to load and process the template.
5. Write the generated code to a `.java` file.

Here is a sample service class:

```java
import com.fasterxml.jackson.databind.JsonNode;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class DynamicClassGeneratorService {

    @Autowired
    private Configuration freemarkerConfig;

    private final Map<String, String> typeMapping = Map.of(
        "Currency", "BigDecimal",
        "Int", "int",
        "Select", "String",
        "DateTime", "ZonedDateTime"
    );

    public void generateClass(JsonNode jsonPayload) throws IOException, TemplateException {
        // Extract class name
        String className = jsonPayload.at("/name").asText();
        
        // Extract and map fields
        List<Map<String, String>> fields = new ArrayList<>();
        JsonNode fieldsNode = jsonPayload.at("/metadata/fields");
        for (JsonNode field : fieldsNode) {
            Map<String, String> fieldData = new HashMap<>();
            String fieldName = field.at("/fieldname").asText();
            String jsonType = field.at("/type").asText();
            String javaType = typeMapping.getOrDefault(jsonType, "Object");
            
            fieldData.put("name", fieldName);
            fieldData.put("type", javaType);
            fields.add(fieldData);
        }
        
        // Prepare data model for the template
        Map<String, Object> dataModel = new HashMap<>();
        dataModel.put("className", className);
        dataModel.put("fields", fields);
        
        // Load the template and process it
        Template template = freemarkerConfig.getTemplate("Loan.ftl");
        
        // Define the output path for the generated file
        Path outputPath = Path.of("src", "main", "java", "com", "example", "demo", className + ".java");

        try (Writer fileWriter = new FileWriter(outputPath.toFile())) {
            template.process(dataModel, fileWriter);
            System.out.println("Generated " + outputPath.toAbsolutePath());
        }
    }
}

```

* **`@Autowired private Configuration freemarkerConfig;`**: Spring Boot automatically configures FreeMarker and injects the `Configuration` object, making it easy to access.
* **`typeMapping`**: This map is your helper to translate JSON types to Java data types.
* **`generateClass()`**: This method takes a `JsonNode` (from Jackson, a popular JSON library for Java), builds a data model, and then merges the data with the template, writing the output to a `.java` file.

---

### 4. The REST Controller 🌐

Create a Spring REST controller to expose an endpoint that will trigger the code generation. This is where your UI or another service will send the JSON payload.

```java
import com.example.demo.DynamicClassGeneratorService;
import com.fasterxml.jackson.databind.JsonNode;
import freemarker.template.TemplateException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
public class DynamicGenerationController {

    @Autowired
    private DynamicClassGeneratorService classGeneratorService;

    @PostMapping("/generate-class")
    public ResponseEntity<String> generateClass(@RequestBody JsonNode jsonPayload) {
        try {
            classGeneratorService.generateClass(jsonPayload);
            return ResponseEntity.ok("Java class generated successfully. Please restart the application to load changes.");
        } catch (IOException | TemplateException e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError().body("Error generating class: " + e.getMessage());
        }
    }
}

```

* **`@PostMapping("/generate-class")`**: This endpoint will listen for POST requests containing the JSON payload.
* **`@RequestBody JsonNode jsonPayload`**: Spring automatically converts the incoming JSON into a `JsonNode` object.

---

### 5. Handling Dynamic Updates 🔄

Once the `generateClass()` method writes the new `Loan.java` file, you need to make the running Spring application aware of the change.

* **Manual Restart**: The most robust way is to manually restart the application. For a developer, this is a quick action and guarantees a clean state.
* **Spring Boot DevTools**: As mentioned in the previous response, this is your best bet for an automated workflow. When DevTools is enabled and a source file changes, it will automatically trigger a **fast restart** of the application. This process reloads the new class definitions, so the developer sees the changes almost instantly without a full JVM startup. This is the **standard and recommended** way to handle this in a development environment.

---
Using naming conventions like `Loan.java` and `_Loan.java` is a very clean and widely accepted strategy in code generation. This approach eliminates the need for annotations by relying on a strict file-naming convention. Here's how to implement this process and the benefits of using this convention.

### The Naming Convention 📁

You'll create two files for each dynamic document:

* **`_Loan.java` (The Generated Class):** This file is completely managed by your script. It will be overwritten with every change to the `meta.json`. It contains the dynamic fields and any shared logic. The leading underscore clearly signals that this file is not for manual editing.
* **`Loan.java` (The Developer's Class):** This is the main class that the developer works on. It extends `_Loan.java`. The developer can add custom methods, constructors, and fields here without fear of them being overwritten.

This setup provides a clear contract: anything in `_Loan.java` is generated, anything in `Loan.java` is custom.

---

### New Document Creation Process 🆕

1. **Read `meta.json`:** Your script reads the JSON file, which defines the `Loan` document and its fields.
```json
{
  "name": "Loan",
  "metadata": {
    "fields": [
      { "fieldname": "amount", "type": "Currency" },
      { "fieldname": "term", "type": "Int" }
    ]
  }
}

```


2. **Generate `_Loan.java`:** The script uses a FreeMarker template to generate the `_Loan.java` file. This is the **base class** that holds all dynamic fields. The script creates this file from scratch, so it doesn't need markers.
```java
// _Loan.java
package com.example.demo;

import java.math.BigDecimal;

public abstract class _Loan {
    private BigDecimal amount;
    private int term;
}

```


3. **Create `Loan.java`:** The script also checks if `Loan.java` already exists. If not, it creates a template file for the developer. This is a one-time process for each new document.
```java
// Loan.java
package com.example.demo;

import lombok.Data;

@Data
public class Loan extends _Loan {
    // Devs can add custom fields and methods here.
}

```


This `Loan.java` file will never be touched by the script again.

### Document Update Process 🔄

This is where the convention really shines.

1. **Update `meta.json`:** A new field is added.
```json
{
  "name": "Loan",
  "metadata": {
    "fields": [
      { "fieldname": "amount", "type": "Currency" },
      { "fieldname": "term", "type": "Int" },
      { "fieldname": "status", "type": "Select" }
    ]
  }
}

```


2. **Regenerate `_Loan.java`:** Your script runs again. It reads the updated JSON and **overwrites** the entire `_Loan.java` file. It's a simple process of delete-and-write. The script does not need to worry about markers or existing code within this file.
```java
// _Loan.java (Regenerated)
package com.example.demo;

import java.math.BigDecimal;

public abstract class _Loan {
    private BigDecimal amount;
    private int term;
    private String status; // New field is added here.
}

```


3. **Compile and Run:** When Spring Boot DevTools detects the change to `_Loan.java`, it recompiles the file. Since `Loan.java` extends `_Loan.java`, it automatically inherits the new `status` field. The developer's code is not affected at all. This approach is highly reliable and is a best practice in many code-generation frameworks.
---

In Java, you can dynamically find the required imports for your generated fields by using a simple mapping strategy. You will need a `Map` that associates a given Java data type with its corresponding import statement.

### 1. The Import Mapping 🗺️

Create a `Map` to store the necessary import statements for each specific data type that requires one. Primitive types like `int` and `boolean` do not need an import, so they are not included in the map.

```java
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

public class ImportManager {
    private static final Map<String, String> typeToImportMap = new HashMap<>();

    static {
        typeToImportMap.put("BigDecimal", "import java.math.BigDecimal;");
        typeToImportMap.put("ZonedDateTime", "import java.time.ZonedDateTime;");
        // Add other Java library types as needed
        typeToImportMap.put("MyCustomEnum", "import com.example.enums.MyCustomEnum;");
    }

    public static Set<String> getImportsForTypes(Set<String> javaTypes) {
        Set<String> imports = new HashSet<>();
        for (String type : javaTypes) {
            String importStatement = typeToImportMap.get(type);
            if (importStatement != null) {
                imports.add(importStatement);
            }
        }
        return imports;
    }
}

```

* **`typeToImportMap`**: This map is your single source of truth for imports. It maps a Java type name (`BigDecimal`) to its full import statement (`import java.math.BigDecimal;`).
* **`getImportsForTypes()`**: This method takes a set of Java type names (e.g., `{"BigDecimal", "int", "ZonedDateTime"}`) and returns a set of the required import statements, filtering out types that don't need imports.

---

### 2. Integration with Code Generation ⚙️

Now, integrate this `ImportManager` into your code generation logic.

1. **Collect Field Types**: As you parse the JSON and determine the Java type for each field, collect all of the unique Java type names into a `Set`.
2. **Get the Imports**: Pass this set of types to the `ImportManager.getImportsForTypes()` method to get all the required import statements.
3. **Add Imports to Template**: Pass the returned `Set` of import strings to your FreeMarker template.

**Example Code Snippet:**

```java
public void generateClass(JsonNode jsonPayload) throws IOException, TemplateException {
    Set<String> uniqueJavaTypes = new HashSet<>();
    List<Map<String, String>> fields = new ArrayList<>();
    
    JsonNode fieldsNode = jsonPayload.at("/metadata/fields");
    for (JsonNode field : fieldsNode) {
        String jsonType = field.at("/type").asText();
        String javaType = typeMapping.getOrDefault(jsonType, "Object");
        uniqueJavaTypes.add(javaType); // Collect the type
        
        Map<String, String> fieldData = new HashMap<>();
        fieldData.put("name", field.at("/fieldname").asText());
        fieldData.put("type", javaType);
        fields.add(fieldData);
    }
    
    // Get the needed import statements
    Set<String> imports = ImportManager.getImportsForTypes(uniqueJavaTypes);
    
    // Prepare data model for the template
    Map<String, Object> dataModel = new HashMap<>();
    dataModel.put("className", jsonPayload.at("/name").asText());
    dataModel.put("fields", fields);
    dataModel.put("imports", imports); // Pass imports to the template
    
    // Process the template
    // ...
}

```

### 3. Updating the FreeMarker Template 📄

Finally, update your FreeMarker template to iterate through the list of imports and print them at the top of the file.

```freemarker
<#-- _Loan.ftl -->
package com.example.demo;

<#list imports as import>
${import}
</#list>

public abstract class _Loan {
<#list fields as field>
    private ${field.type} ${field.name};
</#list>
}

```

This process is dynamic and scalable. Whenever you add a new custom field type (like an `enum`), you just need to add its mapping to the `ImportManager` class, and the code generator will automatically handle the imports.