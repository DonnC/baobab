package com.baobab.core.backup;

/** Where a backup or restore says what it is doing: the terminal for the CLI, the server log for scheduled runs. */
public interface BackupLog {

    void say(String message);

    default void warn(String message) {
        say(message);
    }

    BackupLog SILENT = message -> { };
}
