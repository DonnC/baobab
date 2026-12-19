package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link AiSettings}: one record per workspace, edited by administrators. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _AiSettings extends BaobabDocument {

    private Boolean enabled;
    private String provider;
    private String model;
    private String baseUrl;
    /** Sealed Secret value; read the plain value with {@code Baobab.secret(this, "api_key")} and never return, log or store it. */
    @ToString.Exclude
    private String apiKey;
    private String effort;
    private Integer maxToolCalls;
    private Integer userDailyTokens;
    private Integer tenantMonthlyTokens;

    /** {@code Document.field} lines the assistant must never see. */
    public String getHiddenFields() { Object value = getData().get("hidden_fields"); return value == null ? null : value.toString(); }
    public void setHiddenFields(String value) { putDataValue("hidden_fields", value); }
    public String getOrganizationInstructions() { Object value = getData().get("organization_instructions"); return value == null ? null : value.toString(); }
    public void setOrganizationInstructions(String value) { putDataValue("organization_instructions", value); }
}
