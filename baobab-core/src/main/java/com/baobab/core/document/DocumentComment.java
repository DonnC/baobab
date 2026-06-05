package com.baobab.core.document;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@NoArgsConstructor
public class DocumentComment {
    private String id;
    private String user;
    private String content;
    private Instant timestamp;
    private String parentId;
}
