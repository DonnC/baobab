package com.baobab.core.domain;

import com.baobab.core.document.OrgDocument;
import lombok.NoArgsConstructor;

/**
 * Transitional compatibility shim for the earlier BResource-centric runtime API.
 *
 * <p>Baobab is standardizing on the document vocabulary, so new generated and
 * developer-owned models should extend {@link OrgDocument}. This class remains
 * in place to avoid breaking the existing kernel while that migration is still
 * in progress.</p>
 */
@NoArgsConstructor
@Deprecated(forRemoval = false)
public class BaseBResource extends OrgDocument {
}
