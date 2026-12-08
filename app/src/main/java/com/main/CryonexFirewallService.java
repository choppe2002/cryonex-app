package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import com.cryonex.app.R;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cryonex Local No-Root TCP/UDP Firewall (Android VpnService).
 * Routes only selected game packages (and virtual container traffic when enabled)
 * through a local TUN interface, enforcing pre-loaded WiFi + Mobile TCP port rules
 * (ALLOW: 17500, 430, 1999, 0 | DENY: 600, 8085, 8086, 9999, 0) while forwarding
 * allowed TCP/UDP flows via protect()-ed NIO sockets.
 */
public class CryonexFirewallService extends VpnService {
    public static final String ACTION_START        = "com.cryonex.fw.START";
    public static final String ACTION_STOP         = "com.cryonex.fw.STOP";
    public static final String ACTION_RELOAD_RULES = "com.cryonex.fw.RELOAD";
    public static final String EXTRA_INCLUDE_SELF  = "include_self";

    private static final String CHANNEL_ID = "cryonex_fw_channel";
    private static final int NOTIF_ID = 4107;
    private static final int MTU = 1500;
    private static final int TCP_MSS = 1360;
    private static final long TCP_IDLE_TIMEOUT_MS = 90_000L;
    private static final long UDP_IDLE_TIMEOUT_MS = 45_000L;

    private static final int FLAG_FIN = 0x01;
    private static final int FLAG_SYN = 0x02;
    private static final int FLAG_RST = 0x04;
    private static final int FLAG_PSH = 0x08;
    private static final int FLAG_ACK = 0x10;

    public static volatile boolean isRunning = false;
    public static final AtomicLong blockedPackets = new AtomicLong(0);
    public static final AtomicLong allowedPackets = new AtomicLong(0);
    public static final ConcurrentHashMap<String, AtomicLong> blockedRuleCounts = new ConcurrentHashMap<>();
    private static final java.util.ArrayDeque<String> recentBlockedLog = new java.util.ArrayDeque<>(64);

    public static List<String> getBlockedPortSummary() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, AtomicLong> e : blockedRuleCounts.entrySet()) {
            long c = e.getValue().get();
            if (c > 0) {
                out.add(e.getKey() + "  (" + c + " blocked)");
            }
        }
        return out;
    }

    public static List<String> getRecentBlockedEvents() {
        synchronized (recentBlockedLog) {
            return new ArrayList<>(recentBlockedLog);
        }
    }

    private static String formatIpv4(int ip) {
        return ((ip >>> 24) & 0xFF) + "." + ((ip >>> 16) & 0xFF) + "."
                + ((ip >>> 8) & 0xFF) + "." + (ip & 0xFF);
    }

    private static void recordBlockedEvent(String categoryKey, String detail) {
        blockedPackets.incrementAndGet();
        AtomicLong counter = blockedRuleCounts.get(categoryKey);
        if (counter == null) {
            counter = new AtomicLong(0);
            AtomicLong prev = blockedRuleCounts.putIfAbsent(categoryKey, counter);
            if (prev != null) counter = prev;
        }
        counter.incrementAndGet();
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        synchronized (recentBlockedLog) {
            if (recentBlockedLog.size() >= 45) recentBlockedLog.removeLast();
            recentBlockedLog.addFirst("[" + ts + "] " + detail);
        }
    }

    private volatile boolean stopping = false;
    private volatile boolean blockDotQuic = false;
    private volatile boolean ipv6GuardActive = false;
    private volatile boolean lastIncludeSelf = false;
    private volatile List<FirewallRuleStore.PortRule> activeRules = new ArrayList<>();
    private volatile List<ShieldRulesStore.CidrRule> activeBlockedIps = new ArrayList<>();
    private volatile List<String> activeBlockedDomains = new ArrayList<>();
    private ParcelFileDescriptor vpnInterface;
    private FileOutputStream tunOut;
    private final Object tunWriteLock = new Object();
    private Selector selector;
    private Thread tunReaderThread;
    private Thread nioLoopThread;
    private final Random random = new Random();

    private final ConcurrentHashMap<String, TcpSession> tcpSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UdpSession> udpSessions = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Runnable> pendingRegistrations = new ConcurrentLinkedQueue<>();

    private void enqueueNioTask(Selector sel, Runnable task) {
        if (sel == null || !sel.isOpen() || task == null) return;
        pendingRegistrations.offer(task);
        sel.wakeup();
    }

    private static final class TcpSession {
        final String key;
        final int clientIp;
        final int clientPort;
        final int remoteIp;
        final int remotePort;
        SocketChannel channel;
        long mySeq;
        long clientNextSeq;
        volatile boolean connected = false;
        volatile boolean closed = false;
        volatile long lastActiveMs = System.currentTimeMillis();
        final List<byte[]> pendingWrites = new ArrayList<>();

        TcpSession(String key, int clientIp, int clientPort, int remoteIp, int remotePort, long initSeq, long clientNextSeq) {
            this.key = key;
            this.clientIp = clientIp;
            this.clientPort = clientPort;
            this.remoteIp = remoteIp;
            this.remotePort = remotePort;
            this.mySeq = initSeq;
            this.clientNextSeq = clientNextSeq;
        }
    }

    private static final class UdpSession {
        final String key;
        final int clientIp;
        final int clientPort;
        final int remoteIp;
        final int remotePort;
        DatagramChannel channel;
        volatile long lastActiveMs = System.currentTimeMillis();

        UdpSession(String key, int clientIp, int clientPort, int remoteIp, int remotePort, DatagramChannel ch) {
            this.key = key;
            this.clientIp = clientIp;
            this.clientPort = clientPort;
            this.remoteIp = remoteIp;
            this.remotePort = remotePort;
            this.channel = ch;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null && intent.getAction() != null) ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            shutdownVpn();
            stopSelf();
            return START_NOT_STICKY;
        }
        activeRules = FirewallRuleStore.loadRules(this);
        activeBlockedIps = ShieldRulesStore.compileIpv4Cidrs(ShieldRulesStore.loadBlockedIps(this));
        activeBlockedDomains = ShieldRulesStore.loadBlockedDomains(this);
        CryonexConfig.load(this);
        blockDotQuic = CryonexConfig.shieldBlockDotQuic
                || CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_STRICT;
        boolean wantIpv6Guard = CryonexConfig.shieldBlockIpv6Leak
                || CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_STRICT;
        if (ACTION_RELOAD_RULES.equals(action) && isRunning) {
            if (wantIpv6Guard != ipv6GuardActive) {
                startVpn(lastIncludeSelf);
            } else {
                updateNotification();
            }
            return START_STICKY;
        }
        boolean includeSelf = intent != null && intent.getBooleanExtra(EXTRA_INCLUDE_SELF, false);
        lastIncludeSelf = includeSelf;
        startForegroundCompat();
        startVpn(includeSelf);
        return START_STICKY;
    }

    @Override
    public void onRevoke() {
        shutdownVpn();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        shutdownVpn();
        try { stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Cryonex TCP Firewall", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        startForeground(NOTIF_ID, buildNotification());
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("Cryonex Firewall Active")
                .setContentText(FirewallRuleStore.summarizeRules(activeRules))
                .setSmallIcon(R.drawable.cx_logo)
                .setOngoing(true)
                .build();
    }

    private void startVpn(boolean includeSelfContainer) {
        shutdownVpn();
        stopping = false;
        blockedPackets.set(0);
        allowedPackets.set(0);
        blockedRuleCounts.clear();
        synchronized (recentBlockedLog) {
            recentBlockedLog.clear();
        }

        try {
            Builder builder = new Builder();
            builder.setSession("Cryonex TCP Firewall");
            builder.setMtu(MTU);
            builder.addAddress("10.215.173.1", 32);
            builder.addRoute("0.0.0.0", 0);
            boolean wantIpv6Guard = CryonexConfig.shieldBlockIpv6Leak
                    || CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_STRICT;
            if (wantIpv6Guard) {
                try {
                    builder.addAddress("fd00:1:fd00::1", 128);
                    builder.addRoute("::", 0);
                    ipv6GuardActive = true;
                } catch (Throwable ignored) {
                    ipv6GuardActive = false;
                }
            } else {
                ipv6GuardActive = false;
            }
            builder.addDnsServer("1.1.1.1");
            builder.addDnsServer("8.8.8.8");

            // Scope TUN strictly to supported game packages (and Cryonex container when Non-Root mode is active)
            int addedCount = 0;
            for (String pkg : VirtualSpaceManager.SUPPORTED_PACKAGES) {
                try {
                    builder.addAllowedApplication(pkg);
                    addedCount++;
                } catch (PackageManager.NameNotFoundException ignored) {}
            }
            if (includeSelfContainer || addedCount == 0) {
                try {
                    builder.addAllowedApplication(getPackageName());
                } catch (PackageManager.NameNotFoundException ignored) {}
            }

            vpnInterface = builder.establish();
            if (vpnInterface == null) {
                isRunning = false;
                stopSelf();
                return;
            }

            tunOut = new FileOutputStream(vpnInterface.getFileDescriptor());
            selector = Selector.open();
            isRunning = true;

            nioLoopThread = new Thread(this::runNioLoop, "CryonexFw-NIO");
            nioLoopThread.start();

            tunReaderThread = new Thread(this::runTunReader, "CryonexFw-TUN");
            tunReaderThread.start();
        } catch (Throwable t) {
            shutdownVpn();
            stopSelf();
        }
    }

    private void shutdownVpn() {
        stopping = true;
        isRunning = false;

        if (selector != null) {
            try { selector.wakeup(); } catch (Throwable ignored) {}
            try { selector.close(); } catch (Throwable ignored) {}
            selector = null;
        }
        for (TcpSession s : tcpSessions.values()) {
            closeTcpSession(s);
        }
        tcpSessions.clear();
        for (UdpSession u : udpSessions.values()) {
            closeUdpSession(u);
        }
        udpSessions.clear();
        pendingRegistrations.clear();

        if (vpnInterface != null) {
            try { vpnInterface.close(); } catch (Throwable ignored) {}
            vpnInterface = null;
        }
        tunOut = null;

        if (tunReaderThread != null) {
            tunReaderThread.interrupt();
            tunReaderThread = null;
        }
        if (nioLoopThread != null) {
            nioLoopThread.interrupt();
            nioLoopThread = null;
        }
    }

    private boolean isWifiActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null) {
                        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private void runTunReader() {
        if (vpnInterface == null) return;
        FileInputStream in = new FileInputStream(vpnInterface.getFileDescriptor());
        byte[] packet = new byte[MTU + 64];

        while (!stopping && vpnInterface != null) {
            try {
                int len = in.read(packet);
                if (len <= 0) {
                    Thread.sleep(5);
                    continue;
                }
                handleIpPacket(packet, len);
            } catch (InterruptedException e) {
                break;
            } catch (IOException e) {
                if (stopping) break;
            } catch (Throwable ignored) {}
        }
    }

    private void handleIpPacket(byte[] buf, int len) {
        if (len < 20) return;
        int version = (buf[0] >> 4) & 0x0F;
        if (version == 6) {
            if (ipv6GuardActive) {
                recordBlockedEvent("[L3 IPv6] Leak Blocked", "[L3 IPv6] Dropped IPv6 bypass packet (" + len + "B)");
            }
            return;
        }
        if (version != 4) return; // IPv4 only
        int ihl = (buf[0] & 0x0F) * 4;
        if (ihl < 20 || len < ihl) return;

        int totalLen = ((buf[2] & 0xFF) << 8) | (buf[3] & 0xFF);
        if (totalLen > len) totalLen = len;
        int proto = buf[9] & 0xFF;
        int srcIp = readInt(buf, 12);
        int dstIp = readInt(buf, 16);

        if (proto == 6) {
            handleTcpPacket(buf, ihl, totalLen, srcIp, dstIp);
        } else if (proto == 17) {
            handleUdpPacket(buf, ihl, totalLen, srcIp, dstIp);
        }
    }

    private void handleTcpPacket(byte[] buf, int ihl, int totalLen, int srcIp, int dstIp) {
        if (totalLen < ihl + 20) return;
        int srcPort = ((buf[ihl] & 0xFF) << 8) | (buf[ihl + 1] & 0xFF);
        int dstPort = ((buf[ihl + 2] & 0xFF) << 8) | (buf[ihl + 3] & 0xFF);
        long seq = readUInt32(buf, ihl + 4);
        int dataOffset = ((buf[ihl + 12] >> 4) & 0x0F) * 4;
        if (dataOffset < 20 || totalLen < ihl + dataOffset) return;
        int flags = buf[ihl + 13] & 0x3F;
        int payloadOffset = ihl + dataOffset;
        int payloadLen = totalLen - payloadOffset;

        String key = sessionKey(srcIp, srcPort, dstIp, dstPort);

        if ((flags & FLAG_RST) != 0) {
            TcpSession s = tcpSessions.remove(key);
            if (s != null) closeTcpSession(s);
            return;
        }

        if ((flags & FLAG_SYN) != 0 && (flags & FLAG_ACK) == 0) {
            // Layer 3: IP / CIDR block check
            if (ShieldRulesStore.isIpv4Blocked(activeBlockedIps, dstIp)) {
                String ipStr = formatIpv4(dstIp);
                String domTag = ShieldRulesStore.lookupDomainForIp(ipStr);
                String label = domTag.isEmpty() ? ipStr : (ipStr + " (" + domTag + ")");
                recordBlockedEvent("[L3 IP] " + label, "[L3 IP] " + label + ":" + dstPort);
                sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) & 0xFFFFFFFFL,
                        FLAG_RST | FLAG_ACK, null, 0, 0);
                return;
            }
            // Layer 7: Optional Private DNS (DoT TCP/853) guard
            if (blockDotQuic && dstPort == 853) {
                recordBlockedEvent("[L7 DoT] TCP:853 (Private DNS)", "[L7 DoT] TCP:853 -> " + formatIpv4(dstIp));
                sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) & 0xFFFFFFFFL,
                        FLAG_RST | FLAG_ACK, null, 0, 0);
                return;
            }
            // Layer 4: TCP port check
            boolean allowed = FirewallRuleStore.isPortAllowed(activeRules, "tcp", dstPort, isWifiActive());
            if (!allowed) {
                String ipStr = formatIpv4(dstIp);
                String domTag = ShieldRulesStore.lookupDomainForIp(ipStr);
                String dstLbl = domTag.isEmpty() ? ipStr : (ipStr + " (" + domTag + ")");
                recordBlockedEvent("[L4 TCP] :" + dstPort, "[L4 TCP] :" + dstPort + " -> " + dstLbl);
                sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) & 0xFFFFFFFFL,
                        FLAG_RST | FLAG_ACK, null, 0, 0);
                return;
            }
            allowedPackets.incrementAndGet();
            TcpSession existing = tcpSessions.remove(key);
            if (existing != null) closeTcpSession(existing);

            long initSeq = (random.nextInt() & 0x7FFFFFFFL) + 1000L;
            TcpSession session = new TcpSession(key, srcIp, srcPort, dstIp, dstPort,
                    initSeq, (seq + 1L) & 0xFFFFFFFFL);
            try {
                SocketChannel ch = SocketChannel.open();
                ch.configureBlocking(false);
                ch.socket().setTcpNoDelay(true);
                if (!protect(ch.socket())) {
                    ch.close();
                    sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) & 0xFFFFFFFFL,
                            FLAG_RST | FLAG_ACK, null, 0, 0);
                    return;
                }
                session.channel = ch;
                InetAddress dstAddr = intToInetAddress(dstIp);
                boolean immediate = ch.connect(new InetSocketAddress(dstAddr, dstPort));
                tcpSessions.put(key, session);
                Selector sel = selector;
                if (sel != null && sel.isOpen()) {
                    if (immediate) {
                        session.connected = true;
                        sendTcpPacket(dstIp, dstPort, srcIp, srcPort, session.mySeq, session.clientNextSeq,
                                FLAG_SYN | FLAG_ACK, null, 0, 0);
                        session.mySeq = (session.mySeq + 1L) & 0xFFFFFFFFL;
                        final TcpSession regSession = session;
                        enqueueNioTask(sel, () -> {
                            try {
                                if (ch.isOpen() && sel.isOpen() && !regSession.closed) {
                                    ch.register(sel, SelectionKey.OP_READ, regSession);
                                }
                            } catch (Throwable ignored) {}
                        });
                    } else {
                        final TcpSession regSession = session;
                        enqueueNioTask(sel, () -> {
                            try {
                                if (ch.isOpen() && sel.isOpen() && !regSession.closed) {
                                    ch.register(sel, SelectionKey.OP_CONNECT, regSession);
                                }
                            } catch (Throwable ignored) {}
                        });
                    }
                }
            } catch (Throwable t) {
                tcpSessions.remove(key);
                closeTcpSession(session);
                sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + 1L) & 0xFFFFFFFFL,
                        FLAG_RST | FLAG_ACK, null, 0, 0);
            }
            return;
        }

        TcpSession session = tcpSessions.get(key);
        if (session == null || session.closed) {
            if ((flags & FLAG_FIN) == 0 && (flags & FLAG_RST) == 0) {
                sendTcpPacket(dstIp, dstPort, srcIp, srcPort, 0L, (seq + Math.max(1, payloadLen)) & 0xFFFFFFFFL,
                        FLAG_RST | FLAG_ACK, null, 0, 0);
            }
            return;
        }

        session.lastActiveMs = System.currentTimeMillis();

        if (payloadLen > 0) {
            // Layer 6: TLS ClientHello SNI inspection (blocks telemetry HTTPS domains without decrypting)
            if (dstPort == 443 || dstPort == 8443) {
                String sni = ShieldRulesStore.extractTlsSni(buf, payloadOffset, payloadLen);
                if (sni != null) {
                    String ipStr = formatIpv4(dstIp);
                    ShieldRulesStore.rememberIpDomain(ipStr, sni);
                    if (ShieldRulesStore.isDomainBlocked(activeBlockedDomains, sni)) {
                        recordBlockedEvent("[L6 SNI] " + sni, "[L6 SNI] " + sni + " (" + ipStr + ")");
                        sendTcpPacket(dstIp, dstPort, srcIp, srcPort, session.mySeq, (seq + payloadLen) & 0xFFFFFFFFL,
                                FLAG_RST | FLAG_ACK, null, 0, 0);
                        tcpSessions.remove(key);
                        closeTcpSession(session);
                        return;
                    }
                }
            }

            byte[] payload = new byte[payloadLen];
            System.arraycopy(buf, payloadOffset, payload, 0, payloadLen);
            session.clientNextSeq = (seq + payloadLen) & 0xFFFFFFFFL;

            // Immediately ACK client payload so TCP window stays open
            sendTcpPacket(dstIp, dstPort, srcIp, srcPort, session.mySeq, session.clientNextSeq,
                    FLAG_ACK, null, 0, 0);

            synchronized (session.pendingWrites) {
                session.pendingWrites.add(payload);
            }
            enableWriteInterest(session);
        }

        if ((flags & FLAG_FIN) != 0) {
            session.clientNextSeq = (session.clientNextSeq + 1L) & 0xFFFFFFFFL;
            sendTcpPacket(dstIp, dstPort, srcIp, srcPort, session.mySeq, session.clientNextSeq,
                    FLAG_FIN | FLAG_ACK, null, 0, 0);
            session.mySeq = (session.mySeq + 1L) & 0xFFFFFFFFL;
            tcpSessions.remove(key);
            closeTcpSession(session);
        }
    }

    private void enableWriteInterest(TcpSession session) {
        try {
            Selector sel = selector;
            if (sel == null || !sel.isOpen() || session.channel == null || !session.channel.isOpen()) return;
            SelectionKey sk = session.channel.keyFor(sel);
            if (sk != null && sk.isValid() && session.connected) {
                sk.interestOps(sk.interestOps() | SelectionKey.OP_WRITE);
                sel.wakeup();
            }
        } catch (Throwable ignored) {}
    }

    private void handleUdpPacket(byte[] buf, int ihl, int totalLen, int srcIp, int dstIp) {
        if (totalLen < ihl + 8) return;
        int srcPort = ((buf[ihl] & 0xFF) << 8) | (buf[ihl + 1] & 0xFF);
        int dstPort = ((buf[ihl + 2] & 0xFF) << 8) | (buf[ihl + 3] & 0xFF);
        int payloadOffset = ihl + 8;
        int payloadLen = totalLen - payloadOffset;
        if (payloadLen < 0) return;

        // Layer 3: IP / CIDR block check
        if (ShieldRulesStore.isIpv4Blocked(activeBlockedIps, dstIp)) {
            String ipStr = formatIpv4(dstIp);
            String domTag = ShieldRulesStore.lookupDomainForIp(ipStr);
            String label = domTag.isEmpty() ? ipStr : (ipStr + " (" + domTag + ")");
            recordBlockedEvent("[L3 IP] " + label, "[L3 UDP] " + label + ":" + dstPort);
            return;
        }
        // Layer 6: Optional QUIC (UDP/443) guard — forces fallback to TCP/443 for SNI inspection
        if (blockDotQuic && dstPort == 443) {
            String ipStr = formatIpv4(dstIp);
            String domTag = ShieldRulesStore.lookupDomainForIp(ipStr);
            String dstLbl = domTag.isEmpty() ? ipStr : (ipStr + " (" + domTag + ")");
            recordBlockedEvent("[L6 QUIC] UDP:443 (HTTP/3)", "[L6 QUIC] UDP:443 -> " + dstLbl);
            return;
        }
        // Layer 4: UDP port rule check
        if (!FirewallRuleStore.isPortAllowed(activeRules, "udp", dstPort, isWifiActive())) {
            String ipStr = formatIpv4(dstIp);
            String domTag = ShieldRulesStore.lookupDomainForIp(ipStr);
            String dstLbl = domTag.isEmpty() ? ipStr : (ipStr + " (" + domTag + ")");
            recordBlockedEvent("[L4 UDP] :" + dstPort, "[L4 UDP] :" + dstPort + " -> " + dstLbl);
            return;
        }
        // Layer 7: DNS query domain check (UDP/53) — return immediate NXDOMAIN to prevent client retry stalls
        if (dstPort == 53 && payloadLen >= 17) {
            String qname = ShieldRulesStore.extractDnsQueryName(buf, payloadOffset, payloadLen);
            if (qname != null && ShieldRulesStore.isDomainBlocked(activeBlockedDomains, qname)) {
                recordBlockedEvent("[L7 DNS] " + qname, "[L7 DNS] NXDOMAIN " + qname);
                byte[] resp = new byte[payloadLen];
                System.arraycopy(buf, payloadOffset, resp, 0, payloadLen);
                // Set QR=1 (response), preserve RD, clear AA/TC, set RA=1 and RCODE=3 (NXDOMAIN)
                resp[2] = (byte) (0x80 | (resp[2] & 0x01));
                resp[3] = (byte) 0x83;
                // Zero ANCOUNT, NSCOUNT, ARCOUNT
                resp[6] = 0; resp[7] = 0;
                resp[8] = 0; resp[9] = 0;
                resp[10] = 0; resp[11] = 0;
                sendUdpPacket(dstIp, dstPort, srcIp, srcPort, resp, 0, resp.length);
                return;
            }
        }

        allowedPackets.incrementAndGet();
        String key = sessionKey(srcIp, srcPort, dstIp, dstPort);
        UdpSession session = udpSessions.get(key);
        try {
            if (session == null || session.channel == null || !session.channel.isOpen()) {
                DatagramChannel dc = DatagramChannel.open();
                dc.configureBlocking(false);
                if (!protect(dc.socket())) {
                    dc.close();
                    return;
                }
                dc.connect(new InetSocketAddress(intToInetAddress(dstIp), dstPort));
                session = new UdpSession(key, srcIp, srcPort, dstIp, dstPort, dc);
                udpSessions.put(key, session);
                Selector sel = selector;
                if (sel != null && sel.isOpen()) {
                    final UdpSession regSession = session;
                    enqueueNioTask(sel, () -> {
                        try {
                            if (dc.isOpen() && sel.isOpen()) {
                                dc.register(sel, SelectionKey.OP_READ, regSession);
                            }
                        } catch (Throwable ignored) {}
                    });
                }
            }
            session.lastActiveMs = System.currentTimeMillis();
            ByteBuffer bb = ByteBuffer.wrap(buf, payloadOffset, payloadLen);
            session.channel.write(bb);
        } catch (Throwable t) {
            if (session != null) {
                udpSessions.remove(key);
                closeUdpSession(session);
            }
        }
    }

    private void runNioLoop() {
        ByteBuffer readBuf = ByteBuffer.allocate(TCP_MSS);
        ByteBuffer udpReadBuf = ByteBuffer.allocate(4096);
        long lastSweep = System.currentTimeMillis();

        while (!stopping) {
            Selector sel = selector;
            if (sel == null || !sel.isOpen()) break;
            try {
                Runnable task;
                while ((task = pendingRegistrations.poll()) != null) {
                    task.run();
                }
                int ready = sel.select(250);
                if (ready > 0) {
                    Iterator<SelectionKey> it = sel.selectedKeys().iterator();
                    while (it.hasNext()) {
                        SelectionKey sk = it.next();
                        it.remove();
                        if (!sk.isValid()) continue;
                        Object att = sk.attachment();
                        if (att instanceof TcpSession) {
                            processTcpKey(sk, (TcpSession) att, readBuf);
                        } else if (att instanceof UdpSession) {
                            processUdpKey(sk, (UdpSession) att, udpReadBuf);
                        }
                    }
                }
                long now = System.currentTimeMillis();
                if (now - lastSweep >= 10_000L) {
                    lastSweep = now;
                    sweepIdleSessions(now);
                }
            } catch (Throwable t) {
                if (stopping) break;
            }
        }
    }

    private void processTcpKey(SelectionKey sk, TcpSession s, ByteBuffer readBuf) {
        try {
            if (sk.isConnectable()) {
                if (s.channel.finishConnect()) {
                    s.connected = true;
                    s.lastActiveMs = System.currentTimeMillis();
                    sendTcpPacket(s.remoteIp, s.remotePort, s.clientIp, s.clientPort,
                            s.mySeq, s.clientNextSeq, FLAG_SYN | FLAG_ACK, null, 0, 0);
                    s.mySeq = (s.mySeq + 1L) & 0xFFFFFFFFL;
                    int ops = SelectionKey.OP_READ;
                    synchronized (s.pendingWrites) {
                        if (!s.pendingWrites.isEmpty()) ops |= SelectionKey.OP_WRITE;
                    }
                    sk.interestOps(ops);
                }
            }
            if (sk.isValid() && sk.isWritable()) {
                synchronized (s.pendingWrites) {
                    while (!s.pendingWrites.isEmpty()) {
                        byte[] chunk = s.pendingWrites.get(0);
                        ByteBuffer bb = ByteBuffer.wrap(chunk);
                        int written = s.channel.write(bb);
                        if (written < chunk.length) {
                            if (written > 0) {
                                byte[] rem = new byte[chunk.length - written];
                                System.arraycopy(chunk, written, rem, 0, rem.length);
                                s.pendingWrites.set(0, rem);
                            }
                            break;
                        }
                        s.pendingWrites.remove(0);
                    }
                    if (s.pendingWrites.isEmpty()) {
                        sk.interestOps(sk.interestOps() & ~SelectionKey.OP_WRITE);
                    }
                }
            }
            if (sk.isValid() && sk.isReadable()) {
                readBuf.clear();
                int n = s.channel.read(readBuf);
                if (n > 0) {
                    s.lastActiveMs = System.currentTimeMillis();
                    byte[] data = readBuf.array();
                    sendTcpPacket(s.remoteIp, s.remotePort, s.clientIp, s.clientPort,
                            s.mySeq, s.clientNextSeq, FLAG_PSH | FLAG_ACK, data, 0, n);
                    s.mySeq = (s.mySeq + n) & 0xFFFFFFFFL;
                } else if (n < 0) {
                    sendTcpPacket(s.remoteIp, s.remotePort, s.clientIp, s.clientPort,
                            s.mySeq, s.clientNextSeq, FLAG_FIN | FLAG_ACK, null, 0, 0);
                    s.mySeq = (s.mySeq + 1L) & 0xFFFFFFFFL;
                    tcpSessions.remove(s.key);
                    closeTcpSession(s);
                }
            }
        } catch (Throwable t) {
            sendTcpPacket(s.remoteIp, s.remotePort, s.clientIp, s.clientPort,
                    s.mySeq, s.clientNextSeq, FLAG_RST | FLAG_ACK, null, 0, 0);
            tcpSessions.remove(s.key);
            closeTcpSession(s);
        }
    }

    private void processUdpKey(SelectionKey sk, UdpSession u, ByteBuffer readBuf) {
        try {
            if (!sk.isReadable()) return;
            readBuf.clear();
            int n = u.channel.read(readBuf);
            if (n > 0) {
                u.lastActiveMs = System.currentTimeMillis();
                sendUdpPacket(u.remoteIp, u.remotePort, u.clientIp, u.clientPort, readBuf.array(), 0, n);
            }
        } catch (Throwable t) {
            udpSessions.remove(u.key);
            closeUdpSession(u);
        }
    }

    private void sweepIdleSessions(long now) {
        for (Map.Entry<String, TcpSession> e : tcpSessions.entrySet()) {
            if (now - e.getValue().lastActiveMs > TCP_IDLE_TIMEOUT_MS) {
                tcpSessions.remove(e.getKey());
                closeTcpSession(e.getValue());
            }
        }
        for (Map.Entry<String, UdpSession> e : udpSessions.entrySet()) {
            if (now - e.getValue().lastActiveMs > UDP_IDLE_TIMEOUT_MS) {
                udpSessions.remove(e.getKey());
                closeUdpSession(e.getValue());
            }
        }
    }

    private void closeTcpSession(TcpSession s) {
        if (s == null) return;
        s.closed = true;
        if (s.channel != null) {
            try { s.channel.close(); } catch (Throwable ignored) {}
        }
    }

    private void closeUdpSession(UdpSession u) {
        if (u == null) return;
        if (u.channel != null) {
            try { u.channel.close(); } catch (Throwable ignored) {}
        }
    }

    private void sendTcpPacket(int srcIp, int srcPort, int dstIp, int dstPort,
                               long seq, long ack, int flags,
                               byte[] payload, int off, int len) {
        int totalLen = 20 + 20 + len;
        byte[] pkt = new byte[totalLen];
        // IPv4 Header
        pkt[0] = 0x45;
        pkt[1] = 0x00;
        writeShort(pkt, 2, totalLen);
        writeShort(pkt, 4, random.nextInt(65535));
        pkt[6] = 0x40; // Don't Fragment
        pkt[7] = 0x00;
        pkt[8] = 64;   // TTL
        pkt[9] = 6;    // TCP
        writeShort(pkt, 10, 0);
        writeInt(pkt, 12, srcIp);
        writeInt(pkt, 16, dstIp);
        writeShort(pkt, 10, ipChecksum(pkt, 0, 20));

        // TCP Header
        writeShort(pkt, 20, srcPort);
        writeShort(pkt, 22, dstPort);
        writeInt(pkt, 24, (int) (seq & 0xFFFFFFFFL));
        writeInt(pkt, 28, (int) (ack & 0xFFFFFFFFL));
        pkt[32] = 0x50; // Data offset = 5 (20 bytes)
        pkt[33] = (byte) (flags & 0x3F);
        writeShort(pkt, 34, 65535); // Window
        writeShort(pkt, 36, 0);     // Checksum placeholder
        writeShort(pkt, 38, 0);     // Urgent ptr

        if (payload != null && len > 0) {
            System.arraycopy(payload, off, pkt, 40, len);
        }
        writeShort(pkt, 36, transportChecksum(srcIp, dstIp, 6, pkt, 20, 20 + len));
        writeToTun(pkt, totalLen);
    }

    private void sendUdpPacket(int srcIp, int srcPort, int dstIp, int dstPort,
                               byte[] payload, int off, int len) {
        int udpLen = 8 + len;
        int totalLen = 20 + udpLen;
        byte[] pkt = new byte[totalLen];
        // IPv4 Header
        pkt[0] = 0x45;
        pkt[1] = 0x00;
        writeShort(pkt, 2, totalLen);
        writeShort(pkt, 4, random.nextInt(65535));
        pkt[6] = 0x40;
        pkt[7] = 0x00;
        pkt[8] = 64;
        pkt[9] = 17; // UDP
        writeShort(pkt, 10, 0);
        writeInt(pkt, 12, srcIp);
        writeInt(pkt, 16, dstIp);
        writeShort(pkt, 10, ipChecksum(pkt, 0, 20));

        // UDP Header
        writeShort(pkt, 20, srcPort);
        writeShort(pkt, 22, dstPort);
        writeShort(pkt, 24, udpLen);
        writeShort(pkt, 26, 0);
        if (payload != null && len > 0) {
            System.arraycopy(payload, off, pkt, 28, len);
        }
        int sum = transportChecksum(srcIp, dstIp, 17, pkt, 20, udpLen);
        writeShort(pkt, 26, sum == 0 ? 0xFFFF : sum);
        writeToTun(pkt, totalLen);
    }

    private void writeToTun(byte[] pkt, int len) {
        FileOutputStream out = tunOut;
        if (out == null || stopping) return;
        synchronized (tunWriteLock) {
            try {
                out.write(pkt, 0, len);
            } catch (Throwable ignored) {}
        }
    }

    private static int ipChecksum(byte[] buf, int off, int len) {
        long sum = 0;
        int i = off;
        int end = off + len;
        while (i + 1 < end) {
            sum += ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (buf[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (int) (~sum & 0xFFFF);
    }

    private static int transportChecksum(int srcIp, int dstIp, int proto, byte[] buf, int off, int len) {
        long sum = 0;
        sum += (srcIp >>> 16) & 0xFFFF;
        sum += srcIp & 0xFFFF;
        sum += (dstIp >>> 16) & 0xFFFF;
        sum += dstIp & 0xFFFF;
        sum += proto & 0xFF;
        sum += len & 0xFFFF;

        int i = off;
        int end = off + len;
        while (i + 1 < end) {
            sum += ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (buf[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (int) (~sum & 0xFFFF);
    }

    private static String sessionKey(int srcIp, int srcPort, int dstIp, int dstPort) {
        return srcIp + ":" + srcPort + "->" + dstIp + ":" + dstPort;
    }

    private static int readInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static long readUInt32(byte[] b, int off) {
        return readInt(b, off) & 0xFFFFFFFFL;
    }

    private static void writeShort(byte[] b, int off, int v) {
        b[off] = (byte) ((v >>> 8) & 0xFF);
        b[off + 1] = (byte) (v & 0xFF);
    }

    private static void writeInt(byte[] b, int off, int v) {
        b[off] = (byte) ((v >>> 24) & 0xFF);
        b[off + 1] = (byte) ((v >>> 16) & 0xFF);
        b[off + 2] = (byte) ((v >>> 8) & 0xFF);
        b[off + 3] = (byte) (v & 0xFF);
    }

    private static InetAddress intToInetAddress(int ip) throws IOException {
        byte[] raw = {
                (byte) ((ip >>> 24) & 0xFF),
                (byte) ((ip >>> 16) & 0xFF),
                (byte) ((ip >>> 8) & 0xFF),
                (byte) (ip & 0xFF)
        };
        return InetAddress.getByAddress(raw);
    }
}
