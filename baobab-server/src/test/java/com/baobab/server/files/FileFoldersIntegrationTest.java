package com.baobab.server.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** A folder read gives the folders directly in a folder and a page of its files, counted in the database. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FileFoldersIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mvc;
    @Autowired private BaobabSecurityService security;

    @Test
    void aFolderShowsItsSubfoldersAndAPageOfItsFiles() throws Exception {
        String top = "folders-" + UUID.randomUUID().toString().substring(0, 6);
        store("brief.pdf", "/" + top + "/");                 // slashes are trimmed when stored
        store("a.csv", top + "/2026");
        store("b.csv", top + "/2026/12");
        store("c.csv", top + "/archive");
        for (int i = 0; i < 3; i++) store("note-" + i + ".txt", top);

        BaobabFiles.Folder folder = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder(top, new BaobabFiles.Browse(null, true, 1, 2)));
        assertThat(folder.path()).isEqualTo(top);
        assertThat(folder.folders()).containsExactly("2026", "archive");
        assertThat(folder.total()).isEqualTo(4);
        assertThat(folder.files()).extracting(BaobabFiles.Entry::fileName).containsExactly("brief.pdf", "note-0.txt");
        assertThat(folder.files().get(0).size()).isPositive();

        BaobabFiles.Folder page2 = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder(top, new BaobabFiles.Browse(null, true, 2, 2)));
        assertThat(page2.files()).extracting(BaobabFiles.Entry::fileName).containsExactly("note-1.txt", "note-2.txt");

        BaobabFiles.Folder year = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder(top + "/2026", BaobabFiles.Browse.first()));
        assertThat(year.folders()).containsExactly("12");
        assertThat(year.files()).extracting(BaobabFiles.Entry::fileName).containsExactly("a.csv");

        BaobabFiles.Folder found = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder(top, BaobabFiles.Browse.first().search("NOTE-1")));
        assertThat(found.files()).extracting(BaobabFiles.Entry::fileName).containsExactly("note-1.txt");

        BaobabFiles.Folder root = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder("", BaobabFiles.Browse.first()));
        assertThat(root.folders()).contains(top);
        assertThat(root.files()).noneMatch(file -> file.fileName().equals("a.csv"));

        mvc.perform(get("/api/core/files/folder").param("path", top).param("sort", "name").param("size", "1")
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.folders[0]").value("2026"))
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.files[0].fileName").value("brief.pdf"))
                .andExpect(jsonPath("$.files[0].storagePath").doesNotExist());
    }

    @Test
    void folderNamesAreUnaffectedByOthersThatStartTheSame() throws Exception {
        String top = "prefix-" + UUID.randomUUID().toString().substring(0, 6);
        store("x.txt", top + "/a_b");
        store("y.txt", top + "/aXb");
        BaobabFiles.Folder folder = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().folder(top + "/a_b", BaobabFiles.Browse.first()));
        assertThat(folder.files()).extracting(BaobabFiles.Entry::fileName).containsExactly("x.txt");
        assertThat(FileFolders.childOf("", "a/b/c")).isEqualTo("a");
        assertThat(FileFolders.childOf("a", "a/b/c")).isEqualTo("b");
        assertThat(FileFolders.childOf("a", "ab/c")).isNull();
    }

    private void store(String name, String folder) {
        security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store(name,
                new ByteArrayInputStream(("content of " + name).getBytes(StandardCharsets.UTF_8)), BaobabFiles.Options.in(folder)));
    }
}
