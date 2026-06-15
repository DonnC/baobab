package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.UUID;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _RolePermission extends BaobabDocument {

    private UUID role;
    private Role roleDoc;
    private String documentType;
    private Boolean hasRead;
    private Boolean hasWrite;
    private Boolean hasCreate;
    private Boolean hasDelete;
}
