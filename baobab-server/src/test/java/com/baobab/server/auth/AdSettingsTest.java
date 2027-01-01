package com.baobab.server.auth;

import com.baobab.core.exception.BaobabValidationException;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class AdSettingsTest {
    @TempDir Path root;
    private Map<String,String> valid() {
        return new HashMap<>(Map.of("enabled","true","url","ldaps://directory.example.org:636","base","DC=example,DC=org",
                "bind-user","reader@example.org","bind-password","test:secret=é\\value\nline","tenant","default","source","ad","user-filter","(mail=*)"));
    }
    @Test void secretNeverReturnsAndFileChangesApplyOnlyAfterRestart() throws Exception {
        Path file=root.resolve(AdSettings.FILE);var service=new AdSettings(new MockEnvironment(),file);
        var saved=service.save(valid());
        assertThat(saved).containsEntry("hasBindPassword",true).containsEntry("restartRequired",true).doesNotContainKey("bind-password");
        assertThat(service.environment().getProperty(AdSettings.PREFIX+"enabled",Boolean.class,false)).isFalse();
        var restarted=new AdSettings(new MockEnvironment(),file);
        assertThat(restarted.environment().getProperty(AdSettings.PREFIX+"bind-password")).isEqualTo(valid().get("bind-password"));
        assertThat(restarted.view()).containsEntry("restartRequired",false);
        restarted.save(Map.of("bind-password","","search-base","OU=People"));
        assertThat(new AdSettings(new MockEnvironment(),file).environment().getProperty(AdSettings.PREFIX+"bind-password")).isEqualTo(valid().get("bind-password"));
        if(Files.getFileAttributeView(file,PosixFileAttributeView.class)!=null)
            assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
    }
    @Test void reloadingPutsSavedSettingsIntoUseWithoutARestart() throws Exception {
        Path file=root.resolve(AdSettings.FILE);var service=new AdSettings(new MockEnvironment(),file);
        service.save(valid());
        assertThat(service.environment().getProperty(AdSettings.PREFIX+"enabled",Boolean.class,false)).isFalse();
        service.reload();
        assertThat(service.environment().getProperty(AdSettings.PREFIX+"enabled",Boolean.class,false)).isTrue();
        assertThat(service.view()).containsEntry("restartRequired",false).containsEntry("activeEnabled",true);
    }

    @Test void invalidSettingsDoNotReplaceWorkingFile() throws Exception {
        Path file=root.resolve(AdSettings.FILE);var service=new AdSettings(new MockEnvironment(),file);service.save(valid());
        byte[] previous=Files.readAllBytes(file);
        for(String url:List.of("ldap://directory.example.org","ldaps://user:secret@directory.example.org","ldaps://directory.example.org/path"))
            assertThatThrownBy(()->service.save(Map.of("url",url))).isInstanceOf(BaobabValidationException.class);
        assertThat(Files.readAllBytes(file)).isEqualTo(previous);
        assertThatThrownBy(()->service.save(Map.of("unknown","value"))).isInstanceOf(BaobabValidationException.class);
    }
    @Test void deploymentOverridesWinAndManagementIsExplicit() {
        Path file=root.resolve(AdSettings.FILE);new AdSettings(new MockEnvironment(),file).save(valid());
        var env=new MockEnvironment().withProperty(AdSettings.PREFIX+"url","ldaps://managed.example.org");
        var service=new AdSettings(env,file);
        assertThat(service.environment().getProperty(AdSettings.PREFIX+"url")).isEqualTo("ldaps://managed.example.org");
        assertThat(((List<?>)service.view().get("overriddenFields")).contains("url")).isTrue();
        assertThat(service.manageable()).isFalse();
    }
}
