/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors */
/* FakeNet - host-ns mode (kernel without a net namespace): registers the Kindle's real network interface with Android's
 * ConnectivityService as an ethernet network, so that Android has a default network and apps do not decide they are offline.
 * Only reflection is used: it compiles without android.jar and runs under app_process as root inside the container.
 * Use: CLASSPATH=/data/local/tmp/fakenet.dex app_process /system/bin FakeNet <ifname> <ip> <prefix_len> <gateway> <dns1[,dns2]>
 * Prints "netid=<N>" once registered, then stays alive: the network exists as long as this process runs.
 * Protocol (NetworkAgent / AsyncChannel handshake) as in AOSP android-7.1.2 frameworks/base/core/java/android/net/NetworkAgent.java
 * (Apache-2.0, The Android Open Source Project): registerNetworkAgent with a Messenger, answer CMD_CHANNEL_FULL_CONNECTION. */
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;

public final class FakeNet {
    private static final int TYPE_ETHERNET = 9;
    private static final int TRANSPORT_ETHERNET = 3;
    private static final int CAP_NOT_METERED = 11, CAP_INTERNET = 12, CAP_NOT_RESTRICTED = 13, CAP_TRUSTED = 14, CAP_NOT_VPN = 15;
    private static final int SCORE = 70;

    private static Class<?> cls(String n) throws Exception { return Class.forName(n); }

    private static int constant(Class<?> c, String n) throws Exception {
        Field f = c.getDeclaredField(n);
        f.setAccessible(true);
        return f.getInt(null);
    }

    private static InetAddress addr(String s) throws Exception { return InetAddress.getByName(s); }

    /* network address of ip/plen (IPv4) */
    private static InetAddress netAddr(String ip, int plen) throws Exception {
        byte[] b = addr(ip).getAddress();
        for (int i = 0; i < b.length; i++) {
            int bits = Math.max(0, Math.min(8, plen - i * 8));
            b[i] = (byte) (b[i] & (0xff << (8 - bits)));
        }
        return InetAddress.getByAddress(b);
    }

    public static void main(String[] a) {
        try {
            run(a);
        } catch (Throwable t) {
            Throwable c = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;
            System.out.println("fakenet: FAILED: " + c);
            c.printStackTrace(System.out);
            System.out.flush();
            System.exit(1);
        }
    }

    private static void run(String[] a) throws Exception {
        if (a.length < 5) { System.out.println("usage: FakeNet <ifname> <ip> <prefix_len> <gateway> <dns1[,dns2]>"); System.exit(2); }
        final String ifc = a[0];
        final String ip = a[1];
        final int plen = Integer.parseInt(a[2]);
        final String gw = a[3];
        final String[] dns = a[4].split(",");

        final Class<?> looperC = cls("android.os.Looper");
        final Class<?> handlerC = cls("android.os.Handler");
        final Class<?> cbC = cls("android.os.Handler$Callback");
        final Class<?> msgC = cls("android.os.Message");
        final Class<?> messengerC = cls("android.os.Messenger");
        final Class<?> acC = cls("com.android.internal.util.AsyncChannel");
        final int fullConn = constant(acC, "CMD_CHANNEL_FULL_CONNECTION");
        final int fullyConnected = constant(acC, "CMD_CHANNEL_FULLY_CONNECTED");
        final int statusOk = constant(acC, "STATUS_SUCCESSFUL");

        looperC.getMethod("prepare").invoke(null);
        Object looper = looperC.getMethod("myLooper").invoke(null);

        final Object[] self = new Object[2];   /* [0] = our Handler, [1] = the AsyncChannel to ConnectivityService */
        Object cb = Proxy.newProxyInstance(FakeNet.class.getClassLoader(), new Class<?>[] { cbC }, new InvocationHandler() {
            public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
                String n = m.getName();
                if (n.equals("hashCode")) return System.identityHashCode(proxy);
                if (n.equals("equals")) return proxy == args[0];
                if (n.equals("toString")) return "FakeNet.Callback";
                Object msg = args[0];
                int what = msgC.getField("what").getInt(msg);
                if (what == fullConn && self[1] == null) {
                    Object ac = acC.getConstructor().newInstance();
                    Object replyTo = msgC.getField("replyTo").get(msg);
                    acC.getMethod("connected", cls("android.content.Context"), handlerC, messengerC).invoke(ac, null, self[0], replyTo);
                    acC.getMethod("replyToMessage", msgC, int.class, int.class).invoke(ac, msg, fullyConnected, statusOk);
                    self[1] = ac;
                    System.out.println("fakenet: channel to ConnectivityService is up");
                    System.out.flush();
                }
                return Boolean.TRUE;   /* every other message (status reports, unwanted, ...) is ignored */
            }
        });
        self[0] = handlerC.getConstructor(looperC, cbC).newInstance(looper, cb);
        Object messenger = messengerC.getConstructor(handlerC).newInstance(self[0]);

        /* NetworkInfo: ethernet, CONNECTED */
        Class<?> niC = cls("android.net.NetworkInfo");
        Object ni = niC.getConstructor(int.class, int.class, String.class, String.class).newInstance(TYPE_ETHERNET, 0, "ETHERNET", "");
        Class<?> dsC = cls("android.net.NetworkInfo$DetailedState");
        @SuppressWarnings({ "unchecked", "rawtypes" })
        Object connected = Enum.valueOf((Class) dsC, "CONNECTED");
        niC.getMethod("setDetailedState", dsC, String.class, String.class).invoke(ni, connected, null, null);
        niC.getMethod("setIsAvailable", boolean.class).invoke(ni, true);

        /* NetworkCapabilities: ethernet + internet, not metered, not restricted, trusted */
        Class<?> ncC = cls("android.net.NetworkCapabilities");
        Object nc = ncC.getConstructor().newInstance();
        ncC.getMethod("addTransportType", int.class).invoke(nc, TRANSPORT_ETHERNET);
        Method addCap = ncC.getMethod("addCapability", int.class);
        int[] caps = { CAP_NOT_METERED, CAP_INTERNET, CAP_NOT_RESTRICTED, CAP_TRUSTED, CAP_NOT_VPN };
        for (int i = 0; i < caps.length; i++) addCap.invoke(nc, caps[i]);

        /* LinkProperties: interface, address, connected route, default route, DNS */
        Class<?> lpC = cls("android.net.LinkProperties");
        Class<?> laC = cls("android.net.LinkAddress");
        Class<?> ipxC = cls("android.net.IpPrefix");
        Class<?> riC = cls("android.net.RouteInfo");
        Object lp = lpC.getConstructor().newInstance();
        lpC.getMethod("setInterfaceName", String.class).invoke(lp, ifc);
        lpC.getMethod("addLinkAddress", laC).invoke(lp, laC.getConstructor(InetAddress.class, int.class).newInstance(addr(ip), plen));
        java.lang.reflect.Constructor<?> riCtor = riC.getConstructor(ipxC, InetAddress.class, String.class);
        Method addRoute = lpC.getMethod("addRoute", riC);
        addRoute.invoke(lp, riCtor.newInstance(ipxC.getConstructor(InetAddress.class, int.class).newInstance(netAddr(ip, plen), plen), null, ifc));
        addRoute.invoke(lp, riCtor.newInstance(ipxC.getConstructor(InetAddress.class, int.class).newInstance(addr("0.0.0.0"), 0), addr(gw), ifc));
        Method addDns = lpC.getMethod("addDnsServer", InetAddress.class);
        for (int i = 0; i < dns.length; i++) if (dns[i].length() > 0) addDns.invoke(lp, addr(dns[i]));

        /* register: IConnectivityManager.registerNetworkAgent(Messenger, NetworkInfo, LinkProperties, NetworkCapabilities, int, NetworkMisc) -> netId */
        Object binder = cls("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "connectivity");
        if (binder == null) throw new IllegalStateException("no connectivity service");
        Object cm = cls("android.net.IConnectivityManager$Stub").getMethod("asInterface", cls("android.os.IBinder")).invoke(null, binder);
        Object misc = cls("android.net.NetworkMisc").getConstructor().newInstance();
        Method reg = cls("android.net.IConnectivityManager").getMethod("registerNetworkAgent", messengerC, niC, lpC, ncC, int.class, misc.getClass());
        Object netId = reg.invoke(cm, messenger, ni, lp, nc, SCORE, misc);
        System.out.println("netid=" + netId);
        System.out.flush();

        looperC.getMethod("loop").invoke(null);
    }
}