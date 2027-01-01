package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link IntegrationRequest}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _IntegrationRequest extends BaobabDocument {

    private String serviceName;
    private String action;
    private String direction;
    private String status;
    private Integer httpStatus;
    private String externalId;
    private String endpoint;
    private String parentRequest;
    private String referenceType;
    private String referenceId;
    private Boolean truncated;

    public String getError() {
        return readDataValue("error", String.class);
    }

    public void setError(String error) {
        putDataValue("error", error);
    }

    public String getRequest() {
        return readDataValue("request", String.class);
    }

    public void setRequest(String request) {
        putDataValue("request", request);
    }

    public String getResponse() {
        return readDataValue("response", String.class);
    }

    public void setResponse(String response) {
        putDataValue("response", response);
    }
}
