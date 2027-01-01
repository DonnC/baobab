package com.baobab.cli;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.exception.BaobabValidationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** An app update keeps every document type the installed version has, since a type cannot be renamed. */
class AppUpdateNamesTest {
    @TempDir Path dir;

    @Test
    void anUpdateThatLosesADocumentTypeIsRefused() throws IOException {
        Path installed = app("installed", "Supplier", "Invoice");
        assertThatCode(() -> AppPackage.requireSameDocumentTypes(installed, app("same", "Supplier", "Invoice", "Receipt")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> AppPackage.requireSameDocumentTypes(installed, app("renamed", "Vendor", "Invoice")))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessage("Update refused: Supplier is missing from this version. A document type cannot be renamed.");
    }

    private Path app(String folder, String... types) throws IOException {
        Path metadata = Files.createDirectories(dir.resolve(folder).resolve("src/main/resources/baobab/metadata"));
        for (String type : types) {
            Files.writeString(metadata.resolve(type + ".bresource.json"), "{\"resource_name\": \"" + type + "\", \"fields\": []}");
        }
        return dir.resolve(folder);
    }
}
