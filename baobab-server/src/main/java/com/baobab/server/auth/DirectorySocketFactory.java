package com.baobab.server.auth;

import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;

/**
 * The socket factory directory connections use (named in the LDAP environment), so they trust what
 * {@link DirectoryTrust} holds without changing trust for the rest of the server.
 */
public final class DirectorySocketFactory extends SocketFactory {
    private static volatile SSLSocketFactory current;

    static void use(SSLContext context) { current = context.getSocketFactory(); }

    /** Called by the LDAP client. */
    public static SocketFactory getDefault() { return new DirectorySocketFactory(); }

    private static SSLSocketFactory delegate() {
        SSLSocketFactory factory = current;
        return factory != null ? factory : (SSLSocketFactory) SSLSocketFactory.getDefault();
    }
    @Override public Socket createSocket() throws IOException { return delegate().createSocket(); }
    @Override public Socket createSocket(String host, int port) throws IOException { return delegate().createSocket(host, port); }
    @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException { return delegate().createSocket(host, port, local, localPort); }
    @Override public Socket createSocket(InetAddress host, int port) throws IOException { return delegate().createSocket(host, port); }
    @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException { return delegate().createSocket(host, port, local, localPort); }
}
