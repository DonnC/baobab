package com.baobab.server.auth;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;

/**
 * Trust for directory connections: Java's own trusted certificates, then the ones an administrator trusted in Desk.
 * The server's certificate must carry the connection's host name, or the saved certificate name when the directory is
 * reached by IP address. Never installed for the whole server.
 */
final class DirectoryTrustManager extends X509ExtendedTrustManager {
    private final X509TrustManager java;
    private final X509TrustManager extra;
    private final String pinnedName;

    DirectoryTrustManager(List<X509Certificate> saved, String pinnedName) {
        try {
            java = manager(null);
            if (saved.isEmpty()) extra = null;
            else {
                KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
                store.load(null, null);
                for (int i = 0; i < saved.size(); i++) store.setCertificateEntry("directory-" + i, saved.get(i));
                extra = manager(store);
            }
        } catch (Exception error) {
            throw new IllegalStateException("Could not prepare directory trust", error);
        }
        this.pinnedName = pinnedName == null || pinnedName.isBlank() ? null : pinnedName.trim();
    }

    void checkChain(X509Certificate[] chain, String auth) throws CertificateException {
        try { java.checkServerTrusted(chain, auth); }
        catch (CertificateException notJava) {
            if (extra == null) throw notJava;
            extra.checkServerTrusted(chain, auth);
        }
    }

    private void checkName(X509Certificate leaf, String host) throws CertificateException {
        String expected = pinnedName != null ? pinnedName : host;
        if (expected == null || !DirectoryTrust.namesMatch(leaf, expected))
            throw new CertificateException("The directory's certificate is for " + DirectoryTrust.commonName(leaf)
                    + ", not " + expected + ". Run Check connection in the directory settings.");
    }

    @Override public void checkServerTrusted(X509Certificate[] chain, String auth, Socket socket) throws CertificateException {
        checkChain(chain, auth);
        String host = socket instanceof SSLSocket ssl && ssl.getHandshakeSession() != null ? ssl.getHandshakeSession().getPeerHost() : null;
        checkName(chain[0], host);
    }
    @Override public void checkServerTrusted(X509Certificate[] chain, String auth, SSLEngine engine) throws CertificateException {
        checkChain(chain, auth);
        checkName(chain[0], engine == null ? null : engine.getPeerHost());
    }
    @Override public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
        checkChain(chain, auth);
        if (pinnedName != null) checkName(chain[0], null);
    }
    @Override public void checkClientTrusted(X509Certificate[] chain, String auth, Socket socket) throws CertificateException { throw new CertificateException("Not a server"); }
    @Override public void checkClientTrusted(X509Certificate[] chain, String auth, SSLEngine engine) throws CertificateException { throw new CertificateException("Not a server"); }
    @Override public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException { throw new CertificateException("Not a server"); }
    @Override public X509Certificate[] getAcceptedIssuers() { return java.getAcceptedIssuers(); }

    private static X509TrustManager manager(KeyStore store) throws Exception {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        for (TrustManager manager : factory.getTrustManagers()) if (manager instanceof X509TrustManager x509) return x509;
        throw new IllegalStateException("No X.509 trust manager");
    }
}
