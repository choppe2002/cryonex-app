// AuroraApp/app/src/main/java/com/main/RootDnsProxy.java
package com.main;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local Root-mode UDP/53 DNS filter proxy on a per-session randomized loopback port
 * (127.0.0.1:LISTEN_PORT) fed via iptables nat REDIRECT for ONLY the target game UID. Eliminates xt_string and read-only /system/etc/hosts limits
 * with zero VPN TUN overhead on gameplay traffic:
 *  - Blocked ACE / telemetry domains receive instant NXDOMAIN (RCODE=3)
 *  - AAAA (QTYPE=28) queries receive empty NOERROR when IPv6 Leak Guard is enabled
 *  - Allowed queries forward upstream (1.1.1.1 / 8.8.8.8) and cache resolved A records
 */
public final class RootDnsProxy {
    // Ephemeral per-process port; firewall rules read this same value so both sides agree.
    public static final int LISTEN_PORT = pickListenPort();
    private static int pickListenPort() {
        java.security.SecureRandom rng = new java.security.SecureRandom();
        return 30000 + rng.nextInt(25000);
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final Object LIFECYCLE_LOCK = new Object();

    private static volatile DatagramSocket serverSocket = null;
    private static volatile Thread acceptThread = null;
    private static volatile ExecutorService workers = null;
    private static volatile List<String> activeBlockedDomains = Collections.emptyList();
    private static volatile boolean activeBlockIpv6 = false;

    private static final class CachedDnsEntry {
        final byte[] response;
        final long expiresAtMs;
        CachedDnsEntry(byte[] response, long expiresAtMs) {
            this.response = response;
            this.expiresAtMs = expiresAtMs;
        }
    }
    private static final ConcurrentHashMap<String, CachedDnsEntry> POSITIVE_CACHE = new ConcurrentHashMap<>();
    private static final long CACHE_TTL_MS = 120_000L;
    private static final int MAX_CACHE_ENTRIES = 512;

    private RootDnsProxy() {}

    public static boolean isRunning() {
        return RUNNING.get() && serverSocket != null && !serverSocket.isClosed();
    }

    public static void updateConfig(List<String> blockedDomains, boolean blockIpv6) {
        activeBlockedDomains = (blockedDomains != null) ? blockedDomains : Collections.emptyList();
        activeBlockIpv6 = blockIpv6;
    }

    public static boolean start(List<String> blockedDomains, boolean blockIpv6) {
        updateConfig(blockedDomains, blockIpv6);
        synchronized (LIFECYCLE_LOCK) {
            if (isRunning()) return true;
            stopInternal();
            try {
                DatagramSocket sock = new DatagramSocket(null);
                sock.setReuseAddress(true);
                sock.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), LISTEN_PORT));
                serverSocket = sock;
                workers = Executors.newFixedThreadPool(4, r -> {
                    Thread wt = new Thread(r, "hud-dns-w");
                    wt.setDaemon(true);
                    wt.setPriority(Thread.MIN_PRIORITY);
                    return wt;
                });
                RUNNING.set(true);
                Thread t = new Thread(() -> runLoop(sock), "hud-dns-proxy");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                acceptThread = t;
                t.start();
                return true;
            } catch (Throwable ignored) {
                stopInternal();
                return false;
            }
        }
    }

    public static void stop() {
        synchronized (LIFECYCLE_LOCK) {
            stopInternal();
        }
    }

    private static void stopInternal() {
        RUNNING.set(false);
        DatagramSocket s = serverSocket;
        serverSocket = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        Thread t = acceptThread;
        acceptThread = null;
        if (t != null) t.interrupt();
        ExecutorService pool = workers;
        workers = null;
        if (pool != null) pool.shutdownNow();
        POSITIVE_CACHE.clear();
    }

    private static void runLoop(DatagramSocket sock) {
        byte[] buf = new byte[1500];
        while (RUNNING.get() && !sock.isClosed()) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                sock.receive(pkt);
                int len = pkt.getLength();
                if (len < 17) continue;
                byte[] copy = new byte[len];
                System.arraycopy(pkt.getData(), pkt.getOffset(), copy, 0, len);
                SocketAddress clientAddr = pkt.getSocketAddress();
                ExecutorService pool = workers;
                if (pool != null && !pool.isShutdown()) {
                    pool.submit(() -> handleQuery(sock, clientAddr, copy, len));
                }
            } catch (Throwable t) {
                if (!RUNNING.get() || sock.isClosed()) break;
            }
        }
    }

    private static void handleQuery(DatagramSocket sock, SocketAddress clientAddr, byte[] query, int len) {
        try {
            String qname = ShieldRulesStore.extractDnsQueryName(query, 0, len);
            int qtype = extractDnsQtype(query, 0, len);
            if (qname != null) {
                if (ShieldRulesStore.isDomainBlocked(activeBlockedDomains, qname)) {
                    RootIptablesFirewall.recordDnsBlocked(qname);
                    byte[] resp = buildMinimalDnsResponse(query, len, (byte) 0x83); // NXDOMAIN
                    sock.send(new DatagramPacket(resp, resp.length, clientAddr));
                    return;
                }
                if (activeBlockIpv6 && qtype == 28) {
                    byte[] resp = buildMinimalDnsResponse(query, len, (byte) 0x80); // Empty NOERROR for AAAA
                    sock.send(new DatagramPacket(resp, resp.length, clientAddr));
                    return;
                }
                String cacheKey = qname + "#" + qtype;
                CachedDnsEntry hit = POSITIVE_CACHE.get(cacheKey);
                if (hit != null && System.currentTimeMillis() < hit.expiresAtMs && hit.response.length >= 12) {
                    byte[] cloned = hit.response.clone();
                    cloned[0] = query[0];
                    cloned[1] = query[1];
                    sock.send(new DatagramPacket(cloned, cloned.length, clientAddr));
                    return;
                }
            }

            byte[] upstreamResp = forwardUpstream(query, len, "1.1.1.1");
            if (upstreamResp == null) {
                upstreamResp = forwardUpstream(query, len, "8.8.8.8");
            }
            if (upstreamResp != null) {
                if (qname != null) {
                    cacheAnswerIps(upstreamResp, upstreamResp.length, qname);
                    if (POSITIVE_CACHE.size() >= MAX_CACHE_ENTRIES) {
                        POSITIVE_CACHE.clear();
                    }
                    POSITIVE_CACHE.put(qname + "#" + qtype,
                            new CachedDnsEntry(upstreamResp, System.currentTimeMillis() + CACHE_TTL_MS));
                }
                sock.send(new DatagramPacket(upstreamResp, upstreamResp.length, clientAddr));
            } else {
                byte[] fail = buildMinimalDnsResponse(query, len, (byte) 0x82); // SERVFAIL
                sock.send(new DatagramPacket(fail, fail.length, clientAddr));
            }
        } catch (Throwable ignored) {}
    }

    private static byte[] buildMinimalDnsResponse(byte[] query, int len, byte flagsLo) {
        byte[] resp = new byte[len];
        System.arraycopy(query, 0, resp, 0, len);
        resp[2] = (byte) (0x80 | (resp[2] & 0x01));
        resp[3] = flagsLo;
        resp[6] = 0; resp[7] = 0;
        resp[8] = 0; resp[9] = 0;
        resp[10] = 0; resp[11] = 0;
        return resp;
    }

    private static byte[] forwardUpstream(byte[] query, int len, String dnsIp) {
        try (DatagramSocket up = new DatagramSocket()) {
            up.setSoTimeout(650);
            DatagramPacket outPkt = new DatagramPacket(query, len, InetAddress.getByName(dnsIp), 53);
            up.send(outPkt);
            byte[] respBuf = new byte[1500];
            DatagramPacket inPkt = new DatagramPacket(respBuf, respBuf.length);
            up.receive(inPkt);
            int rlen = inPkt.getLength();
            if (rlen < 12) return null;
            byte[] exact = new byte[rlen];
            System.arraycopy(inPkt.getData(), inPkt.getOffset(), exact, 0, rlen);
            return exact;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int extractDnsQtype(byte[] pkt, int offset, int len) {
        if (pkt == null || len < 17 || offset < 0 || offset + len > pkt.length) return -1;
        int pos = offset + 12;
        int end = offset + len;
        int safety = 0;
        while (pos < end && safety++ < 64) {
            int labelLen = pkt[pos++] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0) {
                pos++;
                break;
            }
            pos += labelLen;
        }
        if (pos + 2 > end) return -1;
        return ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
    }

    private static void cacheAnswerIps(byte[] pkt, int len, String qname) {
        if (pkt == null || len < 17) return;
        int qdCount = ((pkt[4] & 0xFF) << 8) | (pkt[5] & 0xFF);
        int anCount = ((pkt[6] & 0xFF) << 8) | (pkt[7] & 0xFF);
        if (anCount <= 0 || anCount > 32) return;
        int pos = 12;
        for (int q = 0; q < qdCount && pos < len; q++) {
            pos = skipDnsName(pkt, pos, len);
            if (pos < 0 || pos + 4 > len) return;
            pos += 4;
        }
        for (int a = 0; a < anCount && pos < len; a++) {
            pos = skipDnsName(pkt, pos, len);
            if (pos < 0 || pos + 10 > len) return;
            int rtype = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
            int rclass = ((pkt[pos + 2] & 0xFF) << 8) | (pkt[pos + 3] & 0xFF);
            int rdlen = ((pkt[pos + 8] & 0xFF) << 8) | (pkt[pos + 9] & 0xFF);
            pos += 10;
            if (pos + rdlen > len) return;
            if (rtype == 1 && rclass == 1 && rdlen == 4) {
                String ip = (pkt[pos] & 0xFF) + "." + (pkt[pos + 1] & 0xFF) + "."
                        + (pkt[pos + 2] & 0xFF) + "." + (pkt[pos + 3] & 0xFF);
                ShieldRulesStore.rememberIpDomain(ip, qname);
            }
            pos += rdlen;
        }
    }

    private static int skipDnsName(byte[] pkt, int pos, int len) {
        int safety = 0;
        while (pos < len && safety++ < 64) {
            int l = pkt[pos++] & 0xFF;
            if (l == 0) return pos;
            if ((l & 0xC0) == 0xC0) return (pos < len) ? (pos + 1) : -1;
            if ((l & 0xC0) != 0) return -1;
            pos += l;
        }
        return -1;
    }
}
