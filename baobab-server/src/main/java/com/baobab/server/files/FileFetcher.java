package com.baobab.server.files;

import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.utils.BaobabAddresses;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads one file for {@link BaobabFiles#fetch}: http or https only, no private-network address unless allowed,
 * every redirect checked again, streamed to a temporary file so a file of any size never fills memory. A size limit
 * applies only when the caller sets one.
 */
final class FileFetcher {
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern DISPOSITION_NAME = Pattern.compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", Pattern.CASE_INSENSITIVE);

    record Download(Path file, String name, String contentType) {
    }

    private FileFetcher() {
    }

    static Download download(BaobabFiles.Fetch fetch) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(fetch.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        URI url = fetch.url();
        try {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                check(url, fetch);
                HttpRequest request = HttpRequest.newBuilder(url).timeout(fetch.timeout()).GET().build();
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    try (InputStream ignored = response.body()) {
                        String location = response.headers().firstValue("Location")
                                .orElseThrow(() -> new BaobabValidationException(fetch.url() + " redirected without saying where."));
                        url = url.resolve(location);
                    }
                    continue;
                }
                try (InputStream body = response.body()) {
                    if (status != 200)
                        throw new BaobabValidationException(fetch.url() + " answered " + status + ", so nothing was stored.");
                    long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                    if (capped(fetch) && declared > fetch.maxBytes()) throw tooBig(fetch);
                    Path file = Files.createTempFile("baobab-fetch-", ".part");
                    try {
                        copyCapped(body, file, fetch);
                    } catch (RuntimeException | IOException failed) {
                        Files.deleteIfExists(file);
                        throw failed;
                    }
                    String type = response.headers().firstValue("Content-Type").map(value -> value.split(";")[0].strip()).orElse(null);
                    return new Download(file, name(fetch, url, response), type);
                }
            }
            throw new BaobabValidationException(fetch.url() + " redirected more than " + MAX_REDIRECTS + " times.");
        } catch (IOException failed) {
            throw new BaobabPersistenceException("Could not download " + fetch.url() + ": " + failed.getMessage(), failed);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabPersistenceException("The download of " + fetch.url() + " was interrupted.", interrupted);
        }
    }

    private static void check(URI url, BaobabFiles.Fetch fetch) {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https"))
            throw new BaobabValidationException("Only http and https addresses can be fetched, not " + url + ".");
        if (!fetch.privateNetwork()) BaobabAddresses.requirePublic(url);
    }

    private static void copyCapped(InputStream body, Path file, BaobabFiles.Fetch fetch) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        try (OutputStream out = Files.newOutputStream(file)) {
            int read;
            while ((read = body.read(buffer)) != -1) {
                total += read;
                if (capped(fetch) && total > fetch.maxBytes()) throw tooBig(fetch);
                out.write(buffer, 0, read);
            }
        }
    }

    /** Only a limit the caller set applies; by default any size is downloaded. */
    private static boolean capped(BaobabFiles.Fetch fetch) {
        return fetch.maxBytes() > 0;
    }

    private static BaobabValidationException tooBig(BaobabFiles.Fetch fetch) {
        return new BaobabValidationException(fetch.url() + " is larger than " + fetch.maxBytes() + " bytes, so nothing was stored.");
    }

    /** The name given, else the one the answer suggests, else the last part of the address, else "download". */
    private static String name(BaobabFiles.Fetch fetch, URI url, HttpResponse<?> response) {
        if (fetch.fileName() != null && !fetch.fileName().isBlank()) return fetch.fileName().strip();
        Optional<String> suggested = response.headers().firstValue("Content-Disposition").map(DISPOSITION_NAME::matcher)
                .filter(Matcher::find).map(found -> found.group(1).strip());
        String name = suggested.orElseGet(() -> {
            String path = url.getPath() == null ? "" : url.getPath();
            return path.substring(path.lastIndexOf('/') + 1);
        });
        name = Path.of(name.isBlank() ? "download" : name).getFileName().toString();
        return name.isBlank() ? "download" : name;
    }
}
