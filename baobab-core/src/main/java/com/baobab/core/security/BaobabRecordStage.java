package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;

import java.util.Optional;

/**
 * The stage a record is at, for relation rules that differ by stage. The framework answers from the record's
 * workflow; a document without one has no stage, and its relations follow their {@code can} list.
 */
public interface BaobabRecordStage {
    /** The record's workflow state and that state's kind (draft, review, corrections, final), or empty. */
    Optional<Stage> stage(String documentType, BaobabDocument record);

    record Stage(String state, String kind) {}
}
