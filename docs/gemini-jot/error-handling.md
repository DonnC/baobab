
##  Framework Exception Handling

To provide clear feedback to the UI, Baobab defines a hierarchy of specific runtime exceptions, all mapping to a standardized API error response.

### A. Core Framework Exceptions

```java
// com/baobab/core/exceptions/FrameworkExceptions.java (Core Feature)
package com.baobab.core.exceptions;

import org.springframework.http.HttpStatus;

public abstract class BaobabException extends RuntimeException {
    public abstract HttpStatus getHttpStatus();
    public abstract String getErrorCode();

    protected BaobabException(String message) { super(message); }
}

// 1. User/Data Input Errors (HTTP 400)
public class ValidationException extends BaobabException {
    public ValidationException(String message) { super(message); }
    @Override public HttpStatus getHttpStatus() { return HttpStatus.BAD_REQUEST; }
    @Override public String getErrorCode() { return "ERR-VAL-001"; }
}

// 2. Permission Errors (HTTP 403)
public class PermissionDeniedException extends BaobabException {
    public PermissionDeniedException(String message) { super(message); }
    @Override public HttpStatus getHttpStatus() { return HttpStatus.FORBIDDEN; }
    @Override public String getErrorCode() { return "ERR-AUTH-002"; }
}

// 3. Document/Metadata Not Found Errors (HTTP 404)
public class DocumentNotFoundException extends BaobabException {
    public DocumentNotFoundException(String name, String type) { super(String.format("%s %s not found.", type, name)); }
    @Override public HttpStatus getHttpStatus() { return HttpStatus.NOT_FOUND; }
    @Override public String getErrorCode() { return "ERR-RES-003"; }
}

// 4. Hook/Business Logic Failure (HTTP 500)
public class BusinessLogicException extends BaobabException {
    public BusinessLogicException(String message) { super(message); }
    @Override public HttpStatus getHttpStatus() { return HttpStatus.INTERNAL_SERVER_ERROR; }
    @Override public String getErrorCode() { return "ERR-BUS-004"; }
}

```

### B. Standardized Error Response Format

We define a DTO for consistent API error responses.

```java
// com/baobab/core/api/ErrorResponse.java
package com.baobab.core.api;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data @Builder
public class ErrorResponse {
    private String timestamp = LocalDateTime.now().toString();
    private int status;
    private String error; // The HTTP status name (e.g., BAD_REQUEST)
    private String message;
    private String path;
    private String code; // Custom Baobab Error Code (e.g., ERR-VAL-001)
}

```

### C. Global Exception Handler

This component ensures all unhandled framework exceptions are converted into the standard `ErrorResponse` DTO.

```java
// com/baobab/core/config/BaobabGlobalExceptionHandler.java (Core Feature)
package com.baobab.core.config;

import com.baobab.core.api.ErrorResponse;
import com.baobab.core.exceptions.BaobabException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.WebRequest;

@ControllerAdvice
public class BaobabGlobalExceptionHandler {

    @ExceptionHandler(BaobabException.class)
    public ResponseEntity<ErrorResponse> handleBaobabExceptions(BaobabException ex, WebRequest request) {
        
        ErrorResponse errorResponse = ErrorResponse.builder()
            .status(ex.getHttpStatus().value())
            .error(ex.getHttpStatus().getReasonPhrase())
            .message(ex.getMessage())
            .path(request.getDescription(false).replace("uri=", ""))
            .code(ex.getErrorCode())
            .build();
            
        return new ResponseEntity<>(errorResponse, ex.getHttpStatus());
    }

    // Fallback handler for all other unexpected exceptions (e.g., NullPointer)
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleAllExceptions(Exception ex, WebRequest request) {
        // Log the exception fully here (ex.printStackTrace())
        
        ErrorResponse errorResponse = ErrorResponse.builder()
            .status(HttpStatus.INTERNAL_SERVER_ERROR.value())
            .error(HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase())
            .message("An unexpected server error occurred. Please check logs.")
            .path(request.getDescription(false).replace("uri=", ""))
            .code("ERR-SYS-999")
            .build();
            
        return new ResponseEntity<>(errorResponse, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}

```

## 3. Example API Error Response

If a user tries to create an `Account` with a negative balance, the `Account.validate()` method throws a `ValidationException`. This is caught by the `BaobabGlobalExceptionHandler`, resulting in the following clean, structured response:

| Action | API Request | API Response (JSON) |
| --- | --- | --- |
| **POST** `/api/v1/account/document` | `{"balance": -100.00, ...}` | `json{ "timestamp": "2025-12-11T...", "status": 400, "error": "Bad Request", "message": "Account balance cannot be negative.", "path": "/api/v1/account/document", "code": "ERR-VAL-001"}` |
