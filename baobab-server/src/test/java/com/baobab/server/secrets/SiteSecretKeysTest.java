package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.server.shared.TestSiteBus;
import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SiteSecretKeysTest {
    @TempDir Path folder;

    @Test
    void theFirstStartCreatesAnOwnerOnlyKeyThatLaterStartsReuse() throws Exception {
        Path keys = folder.resolve("keys");
        SiteSecretKeys first = keys(keys, null);
        assertThat(first.current()).isEmpty();
        BaobabSecretKeys.Key created = first.provision().orElseThrow();

        assertThat(first.current()).contains(created);
        assertThat(keys(keys, null).current()).contains(created);
        assertThat(first.provision()).contains(created);
        if (posix()) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(keys.resolve("site.key")))).isEqualTo("rw-------");
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(keys))).isEqualTo("rwx------");
        }
    }

    @Test
    void earlierKeysInTheFolderStillOpenWhatTheyEncrypted() throws Exception {
        Path keys = folder.resolve("keys");
        BaobabSecretKeys.Key older = write(keys, "0123456789abcdef.key", 7);
        BaobabSecretKeys.Key current = write(keys, "site.key", 9);
        SiteSecretKeys site = keys(keys, null);

        assertThat(site.current()).contains(current);
        assertThat(site.find(older.id())).contains(older);
        assertThat(site.find("ffffffffffffffff")).isEmpty();
    }

    @Test
    void theEnvironmentKeyIsCurrentAndTheFolderStillOpensOlderValues() throws Exception {
        Path keys = folder.resolve("keys");
        BaobabSecretKeys.Key file = write(keys, "site.key", 3);
        byte[] material = new byte[32];
        Arrays.fill(material, (byte) 5);
        SiteSecretKeys site = keys(keys, Base64.getEncoder().encodeToString(material));

        assertThat(site.current().orElseThrow().id()).isEqualTo(BaobabSecretKeys.Key.of(material).id());
        assertThat(site.find(file.id())).contains(file);
        assertThat(site.describe()).isEqualTo(SiteSecretKeys.ENVIRONMENT_VARIABLE);
    }

    @Test
    void rotatingKeepsTheOldKeyAndOtherServersPickUpTheNewOne() throws Exception {
        Path keys = folder.resolve("keys");
        SiteSecretKeys site = keys(keys, null);
        BaobabSecretKeys.Key first = site.provision().orElseThrow();
        SiteSecretKeys other = keys(keys, null);
        assertThat(other.current()).contains(first);

        BaobabSecretKeys.Key second = site.rotate();
        assertThat(second).isNotEqualTo(first);
        assertThat(site.current()).contains(second);
        assertThat(site.find(first.id())).contains(first);
        assertThat(Files.exists(keys.resolve(first.id() + ".key"))).isTrue();
        // Another server sees the new key through find() at once, and as current within its reload interval.
        assertThat(other.find(second.id())).contains(second);
        assertThat(other.current()).contains(second);
        if (posix()) assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(keys.resolve("site.key")))).isEqualTo("rw-------");

        assertThat(site.retire(List.of(first.id(), second.id()))).containsExactly(first.id());
        assertThat(Files.exists(keys.resolve("retired").resolve(first.id() + ".key"))).isTrue();
        assertThat(keys(keys, null).find(first.id())).isEmpty();
    }

    @Test
    void withSiteEventsTheOtherServersUseTheNewKeyAtOnce() throws Exception {
        Path keys = folder.resolve("shared-keys");
        TestSiteBus bus = new TestSiteBus();
        SiteSecretKeys site = keys(keys, null);
        BaobabSecretKeys.Key first = site.provision().orElseThrow();
        SiteSecretKeys other = keys(keys, null);
        site.siteEvents(bus.server());
        BaobabSiteEvents otherEvents = bus.server();
        other.siteEvents(otherEvents);
        otherEvents.subscribe(SiteSecretKeys.TOPIC, other::rotatedElsewhere);
        assertThat(other.current()).contains(first);   // read now, so its 30-second wait starts

        BaobabSecretKeys.Key second = site.rotate();

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> other.current().filter(second::equals).isPresent());
    }

    @Test
    void anEnvironmentKeyIsRotatedByTheDeployment() throws Exception {
        SiteSecretKeys site = keys(folder.resolve("keys"), Base64.getEncoder().encodeToString(new byte[32]));
        assertThat(site.rotatable()).isFalse();
        assertThatThrownBy(site::rotate).isInstanceOf(BaobabConfigurationException.class);
    }

    @Test
    void aKeyOthersCanReadIsRefused() throws Exception {
        assumeTrue(posix());
        Path keys = folder.resolve("keys");
        write(keys, "site.key", 1);
        Files.setPosixFilePermissions(keys.resolve("site.key"), PosixFilePermissions.fromString("rw-r--r--"));
        assertThatThrownBy(() -> keys(keys, null)).isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("chmod 600");
    }

    private SiteSecretKeys keys(Path directory, String inline) {
        MockEnvironment environment = new MockEnvironment().withProperty(SiteSecretKeys.DIRECTORY_PROPERTY, directory.toString());
        if (inline != null) environment.setProperty(SiteSecretKeys.ENVIRONMENT_VARIABLE, inline);
        return new SiteSecretKeys(environment, null);
    }

    private BaobabSecretKeys.Key write(Path directory, String name, int fill) throws Exception {
        Files.createDirectories(directory);
        byte[] material = new byte[32];
        Arrays.fill(material, (byte) fill);
        Path file = directory.resolve(name);
        Files.writeString(file, Base64.getEncoder().encodeToString(material));
        if (posix()) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return BaobabSecretKeys.Key.of(material);
    }

    private boolean posix() throws Exception {
        return Files.getFileStore(folder).supportsFileAttributeView("posix");
    }
}
