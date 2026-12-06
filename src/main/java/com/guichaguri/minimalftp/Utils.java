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

import com.guichaguri.minimalftp.api.IFileSystem;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.UnknownHostException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import javax.net.ssl.SSLContext;

/**
 * @author Guilherme Chaguri
 */
public class Utils {

    // Permission Categories
    public static final int CAT_OWNER = 6;
    public static final int CAT_GROUP = 3;
    public static final int CAT_PUBLIC = 0;

    // Permission Types
    public static final int TYPE_READ = 2;
    public static final int TYPE_WRITE = 1;
    public static final int TYPE_EXECUTE = 0;

    // Time
    private static final SimpleDateFormat mdtmFormat = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ENGLISH);
    private static final SimpleDateFormat hourFormat = new SimpleDateFormat("MMM dd HH:mm", Locale.ENGLISH);
    private static final SimpleDateFormat yearFormat = new SimpleDateFormat("MMM dd yyyy", Locale.ENGLISH);
    private static final long sixMonths = 183L * 24L * 60L * 60L * 1000L;

    public static String toListTimestamp(long time) {
        // Intended Format
        // May 26 21:50
        // Feb 12 2015

        Date date = new Date(time);

        if(System.currentTimeMillis() - time > sixMonths) {
            return yearFormat.format(date);
        }
        return hourFormat.format(date);
    }

    public static String toMdtmTimestamp(long time) {
        return mdtmFormat.format(new Date(time));
    }

    public static long fromMdtmTimestamp(String time) throws ParseException {
        return mdtmFormat.parse(time).getTime();
    }

    public static <F> String format(IFileSystem<F> fs, F file) {
        // Intended Format
        // -rw-rw-rw-   1 owner   group    7045120 Aug 08  5:24 video.mp4
        // -rw-rw-rw-   1 owner   group        380 May 26 21:50 data.txt
        // drwxrwxrwx   3 owner   group          0 Oct 12  8:21 directory

        return String.format("%s %3d %-8s %-8s %8d %s %s\r\n",
                getPermission(fs, file),
                fs.getHardLinks(file),
                fs.getOwner(file),
                fs.getGroup(file),
                fs.getSize(file),
                toListTimestamp(fs.getLastModified(file)),
                fs.getName(file));
    }

    public static <F> String getPermission(IFileSystem<F> fs, F file) {
        // Intended Format
        // -rw-rw-rw-
        // -rwxrwxrwx
        // drwxrwxrwx

        String perm = "";
        int perms = fs.getPermissions(file);

        perm += fs.isDirectory(file) ? 'd' : '-';

        perm += hasPermission(perms, CAT_OWNER + TYPE_READ) ? 'r' : '-';
        perm += hasPermission(perms, CAT_OWNER + TYPE_WRITE) ? 'w' : '-';
        perm += hasPermission(perms, CAT_OWNER + TYPE_EXECUTE) ? 'x' : '-';

        perm += hasPermission(perms, CAT_GROUP + TYPE_READ) ? 'r' : '-';
        perm += hasPermission(perms, CAT_GROUP + TYPE_WRITE) ? 'w' : '-';
        perm += hasPermission(perms, CAT_GROUP + TYPE_EXECUTE) ? 'x' : '-';

        perm += hasPermission(perms, CAT_PUBLIC + TYPE_READ) ? 'r' : '-';
        perm += hasPermission(perms, CAT_PUBLIC + TYPE_WRITE) ? 'w' : '-';
        perm += hasPermission(perms, CAT_PUBLIC + TYPE_EXECUTE) ? 'x' : '-';

        return perm;
    }

    public static <F> String getFacts(IFileSystem<F> fs, F file, String[] options) {
        // Intended Format
        // modify=20170808052431;size=7045120;type=file;perm=rfadw; video.mp4
        // modify=20170526215012;size=380;type=file;perm=rfadw; data.txt
        // modify=20171012082146;size=0;type=dir;perm=elfpcm; directory

        String facts = "";
        boolean dir = fs.isDirectory(file);

        for(String opt : options) {
            opt = opt.toLowerCase();

            if(opt.equals("modify")) {
                facts += "modify=" + Utils.toMdtmTimestamp(fs.getLastModified(file)) + ";";
            } else if(opt.equals("size")) {
                facts += "size=" + fs.getSize(file) + ";";
            } else if(opt.equals("type")) {
                facts += "type=" + (dir ? "dir" : "file") + ";";
            } else if(opt.equals("perm")) {
                int perms = fs.getPermissions(file);
                String perm = "";

                if(hasPermission(perms, CAT_OWNER + TYPE_READ)) {
                    perm += dir ? "el" : "r";
                }
                if(hasPermission(perms, CAT_OWNER + TYPE_WRITE)) {
                    perm += "f";
                    perm += dir ? "pcm" : "adw";
                }

                facts += "perm=" + perm + ";";
            }
        }

        facts += " " + fs.getName(file) + "\r\n";
        return facts;
    }

    public static void write(OutputStream out, byte[] bytes, int len, boolean ascii) throws IOException {
        if(ascii) {
            // ASCII - Add \r before \n when necessary
            byte lastByte = 0;
            for(int i = 0; i < len; i++) {
                byte b = bytes[i];

                if(b == '\n' && lastByte != '\r') {
                    out.write('\r');
                }

                out.write(b);
                lastByte = b;
            }
        } else {
            // Binary - Keep all \r\n as is
            out.write(bytes, 0, len);
        }
    }

    public static <F> InputStream readFileSystem(IFileSystem<F> fs, F file, long start, boolean ascii) throws IOException {
        if(ascii && start > 0) {
            InputStream in = new BufferedInputStream(fs.readFile(file, 0));
            long offset = 0;

            // Count \n as two bytes for skipping
            while(start >= offset++) {
                int c = in.read();
                if(c == -1) {
                    throw new IOException("Couldn't skip this file. End of the file was reached");
                } else if(c == '\n') {
                    offset++;
                }
            }

            return in;
        } else {
            return fs.readFile(file, start);
        }
    }

    public static boolean hasPermission(int perms, int perm) {
        return (perms >> perm & 1) == 1;
    }

    public static int setPermission(int perms, int perm, boolean hasPermission) {
        perm = 1 << perm;
        return hasPermission ? perms | perm : perms & ~perm;
    }

    public static int fromOctal(String perm) {
        return Integer.parseInt(perm, 8);
    }

    public static ServerSocket createServer(int port, int backlog, InetAddress address, SSLContext context, boolean ssl) throws IOException {
        if(ssl) {
            if(context == null) throw new NullPointerException("The SSL context is null");
            return context.getServerSocketFactory().createServerSocket(port, backlog, address);
        }
        return new ServerSocket(port, backlog, address);
    }

    public static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch(IOException e) {}
    }

    /**
     * Checks whether two addresses are the same, treating IPv4-mapped IPv6 addresses
     * ({@code ::ffff:a.b.c.d}) as their IPv4 equivalent.
     *
     * @param a The first address
     * @param b The second address
     * @return {@code true} if both addresses are non-null and equal
     */
    public static boolean isSameAddress(InetAddress a, InetAddress b) {
        if(a == null || b == null) return false;
        try {
            // Normalizes IPv4-mapped IPv6 addresses into IPv4 addresses
            a = InetAddress.getByAddress(a.getAddress());
            b = InetAddress.getByAddress(b.getAddress());
        } catch(UnknownHostException ex) {
            return false;
        }
        return a.equals(b);
    }

    /**
     * Parses a decimal number between 0 and 255, as used in FTP address arguments.
     *
     * @param value The number, with up to 3 digits and no sign
     * @return The parsed number
     * @throws IllegalArgumentException If the value is not a number between 0 and 255
     */
    public static int parseUnsignedByte(String value) {
        value = value.trim();
        if(value.isEmpty() || value.length() > 3) throw new IllegalArgumentException("Invalid number: " + value);
        for(int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if(c < '0' || c > '9') throw new IllegalArgumentException("Invalid number: " + value);
        }

        int num = Integer.parseInt(value);
        if(num > 255) throw new IllegalArgumentException("Number out of range: " + value);
        return num;
    }

    /**
     * Parses a dotted-decimal IPv4 address literal ({@code a.b.c.d}) without any DNS lookup.
     *
     * @param host The IPv4 address
     * @return The parsed address
     * @throws IllegalArgumentException If the value is not a valid IPv4 literal
     */
    public static InetAddress parseIPv4(String host) {
        String[] parts = host.split("\\.", -1);
        if(parts.length != 4) throw new IllegalArgumentException("Invalid IPv4 address: " + host);

        byte[] addr = new byte[4];
        for(int i = 0; i < 4; i++) {
            addr[i] = (byte)parseUnsignedByte(parts[i]);
        }

        try {
            return InetAddress.getByAddress(addr);
        } catch(UnknownHostException ex) {
            throw new IllegalArgumentException("Invalid IPv4 address: " + host, ex);
        }
    }

    /**
     * Parses an IPv6 address literal without any DNS lookup.
     * Zone indexes ({@code %eth0}) and brackets are not accepted.
     *
     * @param host The IPv6 address
     * @return The parsed address
     * @throws IllegalArgumentException If the value is not a valid IPv6 literal
     */
    public static InetAddress parseIPv6(String host) {
        if(host.indexOf(':') == -1 || !host.matches("[0-9a-fA-F:.]+")) {
            throw new IllegalArgumentException("Invalid IPv6 address: " + host);
        }

        try {
            // The brackets force Java to parse it as a literal instead of resolving it
            return InetAddress.getByName("[" + host + "]");
        } catch(UnknownHostException ex) {
            throw new IllegalArgumentException("Invalid IPv6 address: " + host, ex);
        }
    }

}
