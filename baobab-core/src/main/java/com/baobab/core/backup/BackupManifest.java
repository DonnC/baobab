package com.baobab.core.backup;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a backup archive holds, written as its first entry ({@code manifest.json}) and, once the archive is stored, as
 * a small file beside it so listing backups never opens an archive. It holds no secrets: key ids, never keys.
 *
 * @param name           the archive's name without extension, such as {@code baobab-20261230-010000}
 * @param needs          older archives holding files this one only lists: a restore needs them beside it
 * @param filesFull      every file is inside this archive
 */
public record BackupManifest(String name, Instant createdAt, String database, int postgresVersion, long databaseBytes,
                             boolean filesIncluded, boolean filesFull, long filesTotal, long filesInArchive, long filesBytes,
                             List<String> needs, boolean encrypted, String secretKeyId, List<String> keys, String trigger,
                             long archiveBytes) {

    public static final String SCOPE = "baobab-backup";
    public static final int FORMAT = 2;
    public static final String ENTRY = "manifest.json";
    public static final String ARCHIVE = ".tar.zst";
    public static final String SIDECAR = ".json";

    public BackupManifest {
        needs = needs == null ? List.of() : List.copyOf(needs);
        keys = keys == null ? List.of() : List.copyOf(keys);
    }

    public String archive() {
        return name + ARCHIVE;
    }

    public BackupManifest withArchiveBytes(long bytes) {
        return new BackupManifest(name, createdAt, database, postgresVersion, databaseBytes, filesIncluded, filesFull, filesTotal,
                filesInArchive, filesBytes, needs, encrypted, secretKeyId, keys, trigger, bytes);
    }

    public String toJson() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("scope", SCOPE);
        map.put("format", FORMAT);
        map.put("name", name);
        map.put("created_at", createdAt.toString());
        map.put("database", database);
        if (postgresVersion > 0) map.put("postgres_version", postgresVersion);
        map.put("database_bytes", databaseBytes);
        map.put("files_included", filesIncluded);
        map.put("files_full", filesFull);
        map.put("files_total", filesTotal);
        map.put("files_in_archive", filesInArchive);
        map.put("files_bytes", filesBytes);
        map.put("needs", needs);
        map.put("encrypted", encrypted);
        if (secretKeyId != null) map.put("secret_key_id", secretKeyId);
        map.put("keys", keys);
        if (trigger != null) map.put("trigger", trigger);
        if (archiveBytes > 0) map.put("archive_bytes", archiveBytes);
        return BaobabJsonUtils.toPrettyJson(map) + "\n";
    }

    /** Reads a manifest; refuses anything that is not a backup this version can restore. */
    public static BackupManifest parse(String json, String source) {
        Map<String, Object> map;
        try {
            map = BaobabJsonUtils.toMap(json);
        } catch (RuntimeException unreadable) {
            throw new BaobabValidationException(source + " has an unreadable manifest.");
        }
        if (map == null || !SCOPE.equals(map.get("scope")) || !(map.get("format") instanceof Number format) || format.intValue() != FORMAT) {
            throw new BaobabValidationException(source + " is not a backup this version of Baobab can restore.");
        }
        return new BackupManifest(text(map, "name"), Instant.parse(text(map, "created_at")), text(map, "database"),
                number(map, "postgres_version").intValue(), number(map, "database_bytes").longValue(), flag(map, "files_included"),
                flag(map, "files_full"), number(map, "files_total").longValue(), number(map, "files_in_archive").longValue(),
                number(map, "files_bytes").longValue(), strings(map.get("needs")), flag(map, "encrypted"),
                (String) map.get("secret_key_id"), strings(map.get("keys")), (String) map.get("trigger"), number(map, "archive_bytes").longValue());
    }

    private static String text(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) throw new BaobabValidationException("The backup's manifest has no " + key + ".");
        return value.toString();
    }

    private static Number number(Map<String, Object> map, String key) {
        return map.get(key) instanceof Number number ? number : 0;
    }

    private static boolean flag(Map<String, Object> map, String key) {
        return Boolean.TRUE.equals(map.get(key));
    }

    private static List<String> strings(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }
}
