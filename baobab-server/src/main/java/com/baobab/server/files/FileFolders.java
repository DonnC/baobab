package com.baobab.server.files;

import com.baobab.core.Baobab;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.utils.BaobabConstants.FileFields;
import com.baobab.core.utils.BaobabConstants.Resources;
import com.baobab.core.utils.BaobabTimeUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Reads one folder for a file browser: the folders directly in it and a page of its files, counted in the database and
 * limited to files the caller may read. Folders are not records; a folder exists while a file (or the marker file Desk
 * makes for an empty folder) has its path.
 */
@Component
class FileFolders {
    /** The file Desk keeps in a folder made empty, so the folder shows. Never listed as a file. */
    static final String MARKER = ".baobab-folder";

    BaobabFiles.Folder folder(String path, BaobabFiles.Browse browse) {
        String folder = BaobabFiles.folderPath(path);
        int size = Math.max(1, Math.min(browse.size() <= 0 ? 50 : browse.size(), 200));
        int page = Math.max(1, browse.page());

        // Subfolders: the distinct paths under this one, read in the database, at most FOLDER_SCAN of them.
        BaobabQuery paths = Baobab.query(Resources.FILE).select(FileFields.FOLDER_PATH).groupBy(FileFields.FOLDER_PATH)
                .limit(BaobabFiles.FOLDER_SCAN + 1);
        if (folder.isEmpty()) paths.where(FileFields.FOLDER_PATH, "!=", null);
        else paths.where(FilterCriterion.anyOf(
                List.of(new FilterCriterion(FileFields.FOLDER_PATH, SqlFilterOperator.LIKE, escaped(folder) + "/%")),
                List.of(new FilterCriterion(FileFields.FOLDER_PATH, SqlFilterOperator.LIKE, "/" + escaped(folder) + "/%"))));
        List<Map<String, Object>> found = paths.rows();
        TreeSet<String> children = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Map<String, Object> row : found.subList(0, Math.min(found.size(), BaobabFiles.FOLDER_SCAN))) {
            String child = childOf(folder, BaobabFiles.folderPath(String.valueOf(row.get(FileFields.FOLDER_PATH))));
            if (child != null) children.add(child);
        }

        BaobabQuery files = Baobab.query(Resources.FILE)
                .select("name", FileFields.FILE_NAME, FileFields.CONTENT_TYPE, FileFields.FILE_SIZE, FileFields.IS_PRIVATE,
                        "owner", "modified_at", FileFields.FILE_URL, FileFields.ATTACHED_TO_TYPE, FileFields.ATTACHED_TO_ID)
                .where(FileFields.FILE_NAME, "!=", MARKER);
        if (folder.isEmpty()) files.where(FilterCriterion.anyOf(
                List.of(new FilterCriterion(FileFields.FOLDER_PATH, SqlFilterOperator.EQ, null)),
                List.of(new FilterCriterion(FileFields.FOLDER_PATH, SqlFilterOperator.IN, List.of("", "/")))));
        else files.where(FileFields.FOLDER_PATH, "in", List.of(folder, "/" + folder, folder + "/", "/" + folder + "/"));
        if (browse.search() != null && !browse.search().isBlank())
            files.where(FileFields.FILE_NAME, "like", "%" + escaped(browse.search().trim()) + "%");
        long total = files.total();
        if (browse.byName()) files.orderBy(FileFields.FILE_NAME, false);
        else files.orderBy("modified_at", true);
        List<BaobabFiles.Entry> entries = new ArrayList<>();
        for (Map<String, Object> row : files.page(page, size).rows()) entries.add(entry(row));
        return new BaobabFiles.Folder(folder, List.copyOf(children), found.size() > BaobabFiles.FOLDER_SCAN, entries, total, page, size);
    }

    /** The name of the folder directly under {@code parent} that leads to {@code path}, or null when it is not under it. */
    static String childOf(String parent, String path) {
        if (path.isEmpty()) return null;
        String rest;
        if (parent.isEmpty()) rest = path;
        else if (path.startsWith(parent + "/")) rest = path.substring(parent.length() + 1);
        else return null;
        int slash = rest.indexOf('/');
        String child = slash < 0 ? rest : rest.substring(0, slash);
        return child.isEmpty() ? null : child;
    }

    private static String escaped(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static BaobabFiles.Entry entry(Map<String, Object> row) {
        Object size = row.get(FileFields.FILE_SIZE);
        Object privateFile = row.get(FileFields.IS_PRIVATE);
        Object modified = row.get("modified_at");
        return new BaobabFiles.Entry(String.valueOf(row.get("id")), String.valueOf(row.get("name")),
                String.valueOf(row.get(FileFields.FILE_NAME)), text(row.get(FileFields.CONTENT_TYPE)),
                size instanceof Number number ? number.longValue() : 0L,
                !(privateFile instanceof Boolean value) || value || "true".equalsIgnoreCase(String.valueOf(privateFile)),
                text(row.get("owner")), modified == null ? null : BaobabTimeUtils.toInstant(modified),
                text(row.get(FileFields.FILE_URL)), text(row.get(FileFields.ATTACHED_TO_TYPE)), text(row.get(FileFields.ATTACHED_TO_ID)));
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
