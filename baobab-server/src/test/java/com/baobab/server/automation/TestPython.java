package com.baobab.server.automation;

/** The Python that runs the SDK worker in tests: BAOBAB_TEST_PYTHON, else python3 (python on Windows). The SDK needs only the standard library. */
final class TestPython {
    private TestPython() {
    }

    static String command() {
        String configured = System.getenv("BAOBAB_TEST_PYTHON");
        if (configured != null && !configured.isBlank()) return configured;
        return System.getProperty("os.name").startsWith("Windows") ? "python" : "python3";
    }
}
