/*
 * Copyright 2017 Guilherme Chaguri
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.guichaguri.minimalftp;

import com.guichaguri.minimalftp.api.IFTPListener;
import com.guichaguri.minimalftp.api.IUserAuthenticator;
import com.guichaguri.minimalftp.impl.NoOpAuthenticator;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.net.ssl.SSLContext;

/**
 * FTP Server
 * @author Guilherme Chaguri
 */
public class FTPServer implements Closeable {

    protected final List<FTPConnection> connections = Collections.synchronizedList(new ArrayList<FTPConnection>());
    protected final List<IFTPListener> listeners = Collections.synchronizedList(new ArrayList<IFTPListener>());

    protected IUserAuthenticator auth = null;
    protected int idleTimeout = 5 * 60 * 1000; // 5 minutes
    protected int bufferSize = 1024;
    protected SSLContext ssl = null;
    protected boolean explicitSecurity = true;
    protected boolean passiveModeEnabled = true;
    protected boolean activeBounceAllowed = false;

    protected ServerSocket socket = null;
    protected ServerThread serverThread = null;

    /**
     * Creates a new server
     */
    public FTPServer() {

    }

    /**
     * Creates a new server
     * @param auth An authenticator
     */
    public FTPServer(IUserAuthenticator auth) {
        setAuthenticator(auth);
    }

    /**
     * Gets the server address
     * @return The server address or {@code null} if the server is not running
     */
    public InetAddress getAddress() {
        return socket != null ? socket.getInetAddress() : null;
    }

    /**
     * Gets the server port
     * @return The server port or {@code -1} if the server is not running
     */
    public int getPort() {
        return socket != null ? socket.getLocalPort() : -1;
    }

    /**
     * Gets the current authenticator instance.
     * @return The authenticator
     */
    public IUserAuthenticator getAuthenticator() {
        return auth;
    }

    /**
     * Sets the authenticator instance.
     *
     * Not only you can have your own user database, but you can also
     * provide a different file system depending on the user.
     *
     * @param auth The authenticator
     * @see NoOpAuthenticator
     */
    public void setAuthenticator(IUserAuthenticator auth) {
        if(auth == null) throw new NullPointerException("The Authenticator is null");
        this.auth = auth;
    }

    /**
     * Gets the SSL context
     * @return The context
     */
    public SSLContext getSSLContext() {
        return ssl;
    }

    /**
     * Sets the SSL context for secure connections.
     *
     * This is required for supporting TLS/SLL.
     *
     * @param ssl The context
     */
    public void setSSLContext(SSLContext ssl) {
        this.ssl = ssl;
    }

    /**
     * Gets whether the security will be explicit.
     *
     * @return {@code true} supports both secure and insecure connections, {@code false} only supports secure connections
     */
    public boolean getExplicitSSL() {
        return explicitSecurity;
    }

    /**
     * Sets whether the security will be explicit or implicit.
     *
     * A server in explicit mode will support both secure and insecure connections.
     * A server in implicit mode will only support secure connections.
     *
     * In order to support SSL, a context must be given with {@link #setSSLContext(SSLContext)}
     *
     * @param explicit {@code true} to support all connections, {@code false} otherwise
     */
    public void setExplicitSSL(boolean explicit) {
        this.explicitSecurity = explicit;
    }

    /**
     * Gets whether the passive mode is available for clients.
     *
     * @return {@code true} supports both passive and active modes, {@code false} only supports the active mode
     */
    public boolean getPassiveModeEnabled() {
        return passiveModeEnabled;
    }

    /**
     * Sets whether the passive mode is available.
     *
     * The passive mode creates a data server in the ephemeral port range for connections.
     * Although this mode allocates more ports, this is the most common FTP connection flow.
     *
     * Disabling this option only allows the "active mode", which requires the client to create the data server.
     *
     * Changing this option only affects new connections.
     *
     * @param available {@code true} to support both the active and passive modes, {@code false} to support only the active mode
     */
    public void setPassiveModeEnabled(boolean available) {
        this.passiveModeEnabled = available;
    }

    /**
     * Gets whether active mode data connections may target an address other than the client's.
     *
     * @return {@code true} if any address is accepted, {@code false} if only the client's address is accepted
     */
    public boolean getActiveBounceAllowed() {
        return activeBounceAllowed;
    }

    /**
     * Sets whether active mode data connections (PORT, EPRT and LPRT) may target an address
     * other than the one the client is connected from.
     *
     * This is disabled by default, as allowing it makes the server vulnerable to FTP bounce attacks
     * (RFC 2577), letting clients use it as a proxy to reach other hosts.
     * Only enable it if you need server-to-server transfers (FXP) and trust every user.
     *
     * Ports below 1024 are always rejected, regardless of this option.
     *
     * @param allowed {@code true} to accept any address, {@code false} to only accept the client's address
     */
    public void setActiveBounceAllowed(boolean allowed) {
        this.activeBounceAllowed = allowed;
    }

    /**
     * Sets the idle timeout in milliseconds
     *
     * Connections that are idle (no commands or transfers) for the specified time will be disconnected.
     *
     * The default and recommended time is 5 minutes.
     *
     * @param idleTimeout The time in milliseconds
     */
    public void setTimeout(int idleTimeout) {
        this.idleTimeout = idleTimeout;
    }

    /**
     * Sets the default buffer size in bytes
     *
     * The default value is 1024 bytes
     *
     * @param bufferSize The buffer size in bytes
     */
    public void setBufferSize(int bufferSize) {
        this.bufferSize = bufferSize;
    }

    /**
     * Adds an {@link IFTPListener} to the server
     * @param listener The listener instance
     */
    public void addListener(IFTPListener listener) {
        synchronized(listeners) {
            listeners.add(listener);
        }
    }

    /**
     * Removes an {@link IFTPListener} to the server
     * @param listener The listener instance
     */
    public void removeListener(IFTPListener listener) {
        synchronized(listeners) {
            listeners.remove(listener);
        }
    }

    /**
     * Starts the FTP server asynchronously.
     *
     * @param port The server port
     * @throws IOException When an error occurs while starting the server
     */
    public void listen(int port) throws IOException {
        listen(null, port);
    }

    /**
     * Starts the FTP server asynchronously.
     *
     * @param address The server address or {@code null} for a local address
     * @param port The server port or {@code 0} to automatically allocate the port
     * @throws IOException When an error occurs while starting the server
     */
    public void listen(InetAddress address, int port) throws IOException {
        if(auth == null) throw new NullPointerException("The Authenticator is null");
        if(socket != null) throw new IOException("Server already started");

        socket = Utils.createServer(port, 50, address, ssl, !explicitSecurity);

        serverThread = new ServerThread();
        serverThread.setDaemon(true);
        serverThread.start();
    }

    /**
     * Starts the FTP server synchronously, blocking the current thread.
     *
     * Connections to the server will still create new threads.
     *
     * @param port The server port
     * @throws IOException When an error occurs while starting the server
     */
    public void listenSync(int port) throws IOException {
        listenSync(null, port);
    }

    /**
     * Starts the FTP server synchronously, blocking the current thread.
     *
     * Connections to the server will still create new threads.
     *
     * @param address The server address or {@code null} for a local address
     * @param port The server port or {@code 0} to automatically allocate the port
     * @throws IOException When an error occurs while starting the server
     */
    public void listenSync(InetAddress address, int port) throws IOException {
        if(auth == null) throw new NullPointerException("The Authenticator is null");
        if(socket != null) throw new IOException("Server already started");

        socket = Utils.createServer(port, 50, address, ssl, !explicitSecurity);

        while(!socket.isClosed()) {
            update();
        }
    }

    /**
     * Updates the server
     */
    protected void update() {
        try {
            addConnection(socket.accept());
        } catch(IOException ex) {
            // The server was probably closed
        }
    }

    /**
     * Creates a {@link FTPConnection} instance.
     *
     * Feel free to override this method with your own custom implementation
     *
     * @param socket The connection socket
     * @return The {@link FTPConnection} instance
     * @throws IOException When an error occurs
     */
    protected FTPConnection createConnection(Socket socket) throws IOException {
        return new FTPConnection(this, socket, idleTimeout, bufferSize);
    }

    /**
     * Called when a connection is created.
     *
     * @param socket The connection socket
     * @throws IOException When an error occurs
     */
    protected void addConnection(Socket socket) throws IOException {
        FTPConnection con = createConnection(socket);

        synchronized(listeners) {
            for(IFTPListener l : listeners) {
                l.onConnected(con);
            }
        }
        synchronized(connections) {
            connections.add(con);
        }
    }

    /**
     * Called when a connection is terminated
     * @param con The FTP connection
     * @throws IOException When an error occurs
     */
    protected void removeConnection(FTPConnection con) throws IOException {
        synchronized(listeners) {
            for(IFTPListener l : listeners) {
                l.onDisconnected(con);
            }
        }
        synchronized(connections) {
            connections.remove(con);
        }
    }

    /**
     * Starts disposing server resources.
     *
     * For a complete cleanup, use {@link #close()} instead
     */
    protected void dispose() {
        // Terminates the server thread
        if(serverThread != null) {
            serverThread.interrupt();
            serverThread = null;
        }

        // Stops each connection and clears them
        synchronized(connections) {
            for(FTPConnection con : connections) {
                try {
                    con.stop(true);
                } catch(Exception ex) {
                    ex.printStackTrace();
                }
            }
            connections.clear();
        }
    }

    /**
     * Stops the server and dispose its resources.
     * @throws IOException When an I/O error occurs
     */
    @Override
    public void close() throws IOException {
        dispose();

        if(socket != null) {
            socket.close();
            socket = null;
        }
    }

    /**
     * Thread that processes this server when listening asynchronously
     */
    private class ServerThread extends Thread {
        @Override
        public void run() {
            while(socket != null && !socket.isClosed()) {
                update();
            }
        }
    }

}
