package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A definition file keeps only what a person chose, and reads back as the same definition. */
class BResourceFilesTest {
    private final ObjectMapper mapper = JsonMapper.shared();

    @Test
    void everyShippedDefinitionReadsBackTheSameWithoutWhatBaobabWorksOut() throws IOException {
        List<Path> files = shippedDefinitions();
        assertThat(files).hasSizeGreaterThan(50);
        for (Path file : files) {
            BResourceDefinition read = mapper.readValue(file.toFile(), BResourceDefinition.class);
            ObjectNode content = BResourceFiles.content(read, mapper);
            assertThat(mapper.treeToValue(content, BResourceDefinition.class)).as(file.toString()).usingRecursiveComparison().isEqualTo(read);
            assertThat(content.has("table_name")).as(file.toString()).isFalse();
            assertThat(content.has("core_document")).isFalse();
        }
    }

    @Test
    void baobabNamesTheTableAndTheLabel() {
        ObjectNode file = mapper.createObjectNode().put("resource_name", "SupplierPayment").put("module", "task");
        file.putArray("fields");
        BResourceDefinition definition = mapper.treeToValue(file, BResourceDefinition.class);
        assertThat(definition.tableName()).isEqualTo("tabSupplierPayment");
        assertThat(definition.resourceLabel()).isEqualTo("Supplier Payment");

        file.put("table_name", "tabSomethingElse");
        assertThatThrownBy(() -> mapper.treeToValue(file, BResourceDefinition.class))
                .rootCause().isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("table_name is chosen by Baobab");
    }

    @Test
    void aDocumentTypeIsNamedFromWhatPeopleCallIt() {
        assertThat(BResourceDefinition.nameFor("Supplier payment")).isEqualTo("SupplierPayment");
        assertThat(BResourceDefinition.nameFor("HR policy")).isEqualTo("HrPolicy");
        assertThat(BResourceDefinition.nameFor("RegBranch")).isEqualTo("RegBranch");
        assertThat(BResourceDefinition.nameFor("  stock-transfer (new) ")).isEqualTo("StockTransferNew");
        assertThat(BResourceDefinition.tableFor(BResourceDefinition.nameFor("Supplier payment"))).isEqualTo("tabSupplierPayment");
    }

    @Test
    void aFileNamedAfterAnotherTypeIsARenameAndIsRefused() {
        ObjectNode file = mapper.createObjectNode().put("resource_name", "Vendor").put("module", "task");
        file.putArray("fields");
        BResourceDefinition definition = mapper.treeToValue(file, BResourceDefinition.class);
        assertThat(BResourceFiles.requireFileName(definition, "Vendor.bresource.json")).isSameAs(definition);
        assertThatThrownBy(() -> BResourceFiles.requireFileName(definition, "Supplier.bresource.json"))
                .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("cannot be renamed");
    }

    /** Definition files tracked in this repository: the framework's and the shipped apps'. */
    static List<Path> shippedDefinitions() throws IOException {
        Path root = Path.of("").toAbsolutePath().getParent();
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(".bresource.json"))
                    .filter(path -> path.toString().contains("/src/main/resources/"))
                    .filter(path -> !path.toString().contains("/node_modules/") && !path.toString().contains("/target/"))
                    .filter(path -> Stream.of(root.relativize(path).toString().split("/")).noneMatch(part -> part.startsWith(".")))
                    .sorted().toList();
        }
    }
}
