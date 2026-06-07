package com.baobab.core.persistence;

public record SaveOptions(boolean appendOnly, boolean runDeltaEngine, boolean flushRelatedDocuments) {

    public static SaveOptions defaultSave() {
        return new SaveOptions(false, true, true);
    }

    public static SaveOptions appendOnlyInsert() {
        return new SaveOptions(true, false, false);
    }
}
