package com.baobab.server.auth;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.server.config.BaobabWorkspaceLocator;
import java.net.Socket;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import javax.naming.InvalidNameException;
import javax.naming.NamingException;
import javax.naming.ldap.LdapName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Hashtable;
import java.util.List;
import java.util.Optional;

/**
 * The certificates Baobab trusts for directory connections only, on top of the ones Java already trusts. They are kept
 * in the workspace's {@code .baobab/directory-trust.pem}, never in Java's own trust store, so an administrator can
 * connect to a company directory without running a certificate command on the server.
 */
@Component
public class DirectoryTrust {
    public static final String FILE = "directory-trust.pem";
    private static final int TIMEOUT_MILLIS = 5000;
    private final Path path;

    @Autowired
    public DirectoryTrust(BaobabWorkspaceLocator locator) {
        this(locator.workspaceRoot().resolve(".baobab").resolve(FILE));
    }

    DirectoryTrust(Path path) {
        this.path = path;
    }

    /** What a directory presents, read before anything about it is trusted. */
    public record Probe(String host, int port, String certificateName, List<String> names, String subject, String issuer,
                        String fingerprint, Instant expires, boolean trusted, boolean issuerSent, boolean nameReachesSameServer,
                        String suggestedUrl) {}

    /** Connects to an {@code ldaps://} address and reports the certificate it presents, trusted or not. */
    public Probe probe(String url) {
        Endpoint endpoint = endpoint(url);
        List<X509Certificate> chain = presented(endpoint);
        X509Certificate leaf = chain.getFirst();
        List<String> names = dnsNames(leaf);
        String name = names.isEmpty() ? commonName(leaf) : names.getFirst();
        boolean sameServer = name != null && reachesSame(name, endpoint.host());
        String suggested = name != null && !name.equalsIgnoreCase(endpoint.host()) && sameServer ? "ldaps://" + name + ":" + endpoint.port() : null;
        return new Probe(endpoint.host(), endpoint.port(), name, names, leaf.getSubjectX500Principal().getName(),
                leaf.getIssuerX500Principal().getName(), fingerprint(leaf), leaf.getNotAfter().toInstant(),
                trusted(chain, endpoint.host()), chain.size() > 1, sameServer, suggested);
    }

    /**
     * Trusts what the directory at {@code url} presents, after checking it is still the certificate the administrator
     * saw ({@code fingerprint}). The issuer is trusted when the directory sends it, or when it can be read from the
     * directory's own certificate authority entry with the lookup account; otherwise the server's certificate itself.
     * Returns what is now trusted.
     */
    public synchronized String trust(String url, String fingerprint, String base, String bindUser, String bindPassword) {
        Endpoint endpoint = endpoint(url);
        List<X509Certificate> chain = presented(endpoint);
        X509Certificate leaf = chain.getFirst();
        if (fingerprint == null || !fingerprint(leaf).equalsIgnoreCase(fingerprint.trim()))
            throw new BaobabValidationException("The directory now presents a different certificate. Check the connection again.");
        // Only an issuer that really signed this certificate is trusted.
        Optional<X509Certificate> issuer = chain.size() > 1 && signs(chain.get(1), leaf) ? Optional.of(chain.get(1)) : Optional.empty();
        if (issuer.isEmpty()) {
            add(leaf);
            issuer = issuerFromDirectory(endpoint, leaf, base, bindUser, bindPassword);
            issuer.ifPresent(found -> remove(leaf));
        }
        issuer.ifPresent(this::add);
        return issuer.map(found -> "the issuer " + found.getSubjectX500Principal().getName())
                .orElse("the directory's own certificate (it sent no issuer; check again when it is renewed)");
    }

    /** Certificates trusted for directory connections, as saved. */
    public synchronized List<X509Certificate> saved() {
        if (!Files.exists(path)) return List.of();
        try {
            Collection<? extends Certificate> read = CertificateFactory.getInstance("X.509")
                    .generateCertificates(new ByteArrayInputStream(Files.readAllBytes(path)));
            return read.stream().map(X509Certificate.class::cast).toList();
        } catch (IOException | CertificateException error) {
            throw new BaobabConfigurationException("Could not read the directory trust file", error);
        }
    }

    /** Java's trusted certificates plus the saved ones, checked against {@code pinnedName} when one is given. */
    synchronized SSLContext context() { return context(null); }

    synchronized SSLContext context(String pinnedName) {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{new DirectoryTrustManager(saved(), pinnedName)}, null);
            return context;
        } catch (GeneralSecurityException error) {
            throw new BaobabConfigurationException("Could not prepare directory trust", error);
        }
    }

    /** Puts the saved certificates and the certificate name into use for directory connections. */
    public void apply(String pinnedName) { DirectorySocketFactory.use(context(pinnedName)); }

    // ---------------------------------------------------------------- internals

    private record Endpoint(String host, int port) {}

    private static Endpoint endpoint(String url) {
        try {
            URI uri = URI.create(url == null ? "" : url.trim());
            if (!"ldaps".equals(uri.getScheme()) || uri.getHost() == null)
                throw new BaobabValidationException("Use an ldaps:// address, such as ldaps://192.168.0.10:636.");
            return new Endpoint(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : 636);
        } catch (IllegalArgumentException error) {
            throw new BaobabValidationException("Use an ldaps:// address, such as ldaps://192.168.0.10:636.", error);
        }
    }

    /** The chain the server sends, read with nothing trusted yet; only for showing and pinning, never for a bind. */
    private static List<X509Certificate> presented(Endpoint endpoint) {
        List<X509Certificate> seen = new ArrayList<>();
        X509TrustManager reader = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String auth) { }
            public void checkServerTrusted(X509Certificate[] chain, String auth) { seen.addAll(List.of(chain)); }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{reader}, null);
            try (var plain = new Socket()) {
                plain.connect(new InetSocketAddress(endpoint.host(), endpoint.port()), TIMEOUT_MILLIS);
                plain.setSoTimeout(TIMEOUT_MILLIS);
                try (SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket(plain, endpoint.host(), endpoint.port(), false)) {
                    socket.startHandshake();
                }
            }
        } catch (IOException | GeneralSecurityException error) {
            throw new BaobabValidationException("Could not reach a secure directory at " + endpoint.host() + ":" + endpoint.port()
                    + ". Check the address and that port " + endpoint.port() + " is open from this server.", error);
        }
        if (seen.isEmpty()) throw new BaobabValidationException("The directory presented no certificate.");
        return seen;
    }

    private boolean trusted(List<X509Certificate> chain, String host) {
        try {
            new DirectoryTrustManager(saved(), null).checkChain(chain.toArray(X509Certificate[]::new), "RSA");
            return true;
        } catch (CertificateException notTrusted) {
            return false;
        }
    }

    static boolean namesMatch(X509Certificate leaf, String host) {
        for (String name : dnsNames(leaf)) if (name.equalsIgnoreCase(host)) return true;
        return host.equalsIgnoreCase(commonName(leaf));
    }

    /** Reads the issuing authority's certificate from the directory, over the connection that now trusts its server. */
    private Optional<X509Certificate> issuerFromDirectory(Endpoint endpoint, X509Certificate leaf, String base, String bindUser, String bindPassword) {
        String authority = commonNameOf(leaf.getIssuerX500Principal().getName());
        if (authority == null || base == null || base.isBlank() || bindUser == null || bindUser.isBlank() || bindPassword == null || bindPassword.isBlank())
            return Optional.empty();
        // Connect to the same address, checking the certificate against its own name; the caller re-applies the settings after.
        String name = dnsNames(leaf).isEmpty() ? commonName(leaf) : dnsNames(leaf).getFirst();
        DirectorySocketFactory.use(context(name));
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, "ldaps://" + endpoint.host() + ":" + endpoint.port());
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        env.put(Context.SECURITY_PRINCIPAL, bindUser);
        env.put(Context.SECURITY_CREDENTIALS, bindPassword);
        env.put("java.naming.ldap.factory.socket", DirectorySocketFactory.class.getName());
        env.put("java.naming.ldap.attributes.binary", "cACertificate");
        env.put("com.sun.jndi.ldap.connect.timeout", String.valueOf(TIMEOUT_MILLIS));
        env.put("com.sun.jndi.ldap.read.timeout", String.valueOf(TIMEOUT_MILLIS * 2));
        InitialDirContext directory = null;
        try {
            directory = new InitialDirContext(env);
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.ONELEVEL_SCOPE);
            controls.setReturningAttributes(new String[]{"cACertificate"});
            controls.setCountLimit(5);
            var results = directory.search("CN=AIA,CN=Public Key Services,CN=Services,CN=Configuration," + rootOf(base),
                    "(&(objectClass=certificationAuthority)(cn={0}))", new Object[]{authority}, controls);
            CertificateFactory certificates = CertificateFactory.getInstance("X.509");
            while (results.hasMore()) {
                var attribute = results.next().getAttributes().get("cACertificate");
                if (attribute == null) continue;
                for (int i = 0; i < attribute.size(); i++) {
                    if (!(attribute.get(i) instanceof byte[] bytes)) continue;
                    X509Certificate candidate = (X509Certificate) certificates.generateCertificate(new ByteArrayInputStream(bytes));
                    try {
                        leaf.verify(candidate.getPublicKey());
                        return Optional.of(candidate);
                    } catch (GeneralSecurityException notThisOne) { }
                }
            }
            return Optional.empty();
        } catch (Exception unreadable) {
            return Optional.empty();
        } finally {
            if (directory != null) try { directory.close(); } catch (NamingException ignored) { }
        }
    }

    private static boolean signs(X509Certificate issuer, X509Certificate leaf) {
        try { leaf.verify(issuer.getPublicKey()); return true; }
        catch (GeneralSecurityException notTheIssuer) { return false; }
    }

    /** The host of an ldaps:// address, or null. */
    public static String hostOf(String url) {
        try { return URI.create(url == null ? "" : url.trim()).getHost(); } catch (IllegalArgumentException bad) { return null; }
    }

    /** The domain part of a base such as {@code ou=Staff,dc=example,dc=org}: {@code dc=example,dc=org}. */
    static String rootOf(String base) {
        List<String> parts = new ArrayList<>();
        for (String part : base.split(",")) if (part.trim().toLowerCase().startsWith("dc=")) parts.add(part.trim());
        return parts.isEmpty() ? base : String.join(",", parts);
    }

    private void add(X509Certificate certificate) {
        List<X509Certificate> all = new ArrayList<>(saved());
        if (all.stream().anyMatch(existing -> existing.equals(certificate))) return;
        all.add(certificate);
        write(all);
    }

    private void remove(X509Certificate certificate) {
        List<X509Certificate> all = new ArrayList<>(saved());
        if (all.removeIf(existing -> existing.equals(certificate))) write(all);
    }

    private void write(List<X509Certificate> certificates) {
        StringBuilder pem = new StringBuilder();
        try {
            for (X509Certificate certificate : certificates) {
                pem.append("# ").append(certificate.getSubjectX500Principal().getName()).append('\n')
                        .append("-----BEGIN CERTIFICATE-----\n")
                        .append(Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(certificate.getEncoded()))
                        .append("\n-----END CERTIFICATE-----\n");
            }
            Files.createDirectories(path.getParent());
            Path temporary = Files.createTempFile(path.getParent(), ".directory-trust-", ".tmp");
            try {
                Files.writeString(temporary, pem.toString());
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | CertificateEncodingException error) {
            throw new BaobabConfigurationException("Could not save the directory trust file", error);
        }
    }

    static String fingerprint(X509Certificate certificate) {
        try {
            return HexFormat.ofDelimiter(":").withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    static List<String> dnsNames(X509Certificate certificate) {
        List<String> names = new ArrayList<>();
        try {
            Collection<List<?>> all = certificate.getSubjectAlternativeNames();
            if (all != null) for (List<?> entry : all) if (Integer.valueOf(2).equals(entry.get(0))) names.add(String.valueOf(entry.get(1)));
        } catch (CertificateParsingException unreadable) { }
        return names;
    }

    static String commonName(X509Certificate certificate) {
        return commonNameOf(certificate.getSubjectX500Principal().getName());
    }

    private static String commonNameOf(String distinguishedName) {
        try {
            for (var rdn : new LdapName(distinguishedName).getRdns())
                if ("CN".equalsIgnoreCase(rdn.getType())) return String.valueOf(rdn.getValue());
        } catch (InvalidNameException unreadable) { }
        return null;
    }

    private static boolean reachesSame(String name, String host) {
        try {
            InetAddress[] byName = InetAddress.getAllByName(name);
            InetAddress[] byHost = InetAddress.getAllByName(host);
            for (InetAddress a : byName) for (InetAddress b : byHost) if (a.equals(b)) return true;
            return false;
        } catch (IOException unresolved) {
            return false;
        }
    }
}
