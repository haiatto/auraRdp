package dev.aurardp;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/** Snapshot of host routes supplied by the active VPN. Never expand a subnet or contact peers. */
final class TailscaleCandidates {
    private static final String DNS="100.100.100.100";
    private static final int LIMIT=100;
    private final ConnectivityManager manager;
    private final Network network;
    final List<InetAddress> addresses;
    final boolean magicDns;
    private ExecutorService worker;

    private TailscaleCandidates(ConnectivityManager manager,Network network,LinkProperties props) {
        this.manager=manager;
        this.network=network;
        addresses=hosts(props);
        magicDns=props.getDnsServers().stream().anyMatch(ip->DNS.equals(ip.getHostAddress()) ||
                "fd7a:115c:a1e0:0:0:0:0:53".equals(ip.getHostAddress()));
    }
    static TailscaleCandidates current(Context context) {
        try {
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            Network network=cm==null ? null : cm.getActiveNetwork();
            if(network==null) return null;
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null;
            LinkProperties props=cm.getLinkProperties(network);
            if(props==null || props.getLinkAddresses().stream().noneMatch(a->inRange(a.getAddress()))) return null;
            TailscaleCandidates result=new TailscaleCandidates(cm,network,props);
            // Shared address space alone does not identify Tailscale.
            boolean tailV6=props.getLinkAddresses().stream().anyMatch(a->
                    a.getAddress().getHostAddress().startsWith("fd7a:115c:a1e0:"));
            return result.magicDns || tailV6 ? result : null;
        } catch(SecurityException | IllegalStateException unavailable) { return null; }
    }
    private static boolean inRange(InetAddress ip) {
        byte[] b=ip.getAddress();
        return ip instanceof Inet4Address && b[0]==100 && (b[1]&0xc0)==0x40;
    }
    static List<InetAddress> hosts(LinkProperties props) {
        Set<InetAddress> skip=new HashSet<>(props.getDnsServers());
        props.getLinkAddresses().forEach(a->skip.add(a.getAddress()));
        Set<InetAddress> result=new LinkedHashSet<>();
        for(RouteInfo route:props.getRoutes()) {
            if(route.getDestination().getPrefixLength()!=32) continue;
            if(android.os.Build.VERSION.SDK_INT>=33 && route.getType()!=RouteInfo.RTN_UNICAST) continue;
            InetAddress ip=route.getDestination().getAddress();
            if(!inRange(ip) || skip.contains(ip) || DNS.equals(ip.getHostAddress())) continue;
            result.add(ip);
            if(result.size()>=LIMIT) break;
        }
        return new ArrayList<>(result);
    }
    static String displayName(String fqdn) {
        String name=fqdn.toLowerCase(Locale.ROOT);
        if(!name.endsWith(".ts.net") && !name.endsWith(".ts.net.")) return "";
        String first=name.substring(0,name.indexOf('.'));
        return first.matches("[a-z0-9][a-z0-9-]{0,62}") ? first : "";
    }
    void resolve(BiConsumer<String,String> onName) {
        if(!magicDns || addresses.isEmpty()) return;
        worker=Executors.newFixedThreadPool(2);
        for(InetAddress ip:addresses) worker.execute(()->{
            try {
                if(Thread.currentThread().isInterrupted() || !network.equals(manager.getActiveNetwork())) return;
                String name=displayName(ip.getCanonicalHostName());
                if(!name.isEmpty() && !Thread.currentThread().isInterrupted() && network.equals(manager.getActiveNetwork()))
                    onName.accept(ip.getHostAddress(),name);
            } catch(RuntimeException unavailable) { /* The literal address remains selectable. */ }
        });
        worker.shutdown();
    }
    void stop() { if(worker!=null) worker.shutdownNow(); }
}
