package dev.aurardp;

import android.net.TrafficStats;
import android.os.Process;
import java.util.Locale;

/** One RDP connection at a time. Sample only the app UID, across all transports. */
record SessionTraffic(long rx, long tx) {
    static SessionTraffic now() {
        int uid=Process.myUid();
        return new SessionTraffic(TrafficStats.getUidRxBytes(uid),TrafficStats.getUidTxBytes(uid));
    }
    SessionTraffic since(SessionTraffic start) {
        if (start.rx<0 || start.tx<0 || rx<start.rx || tx<start.tx) return null;
        return new SessionTraffic(rx-start.rx,tx-start.tx);
    }
    String total() { return bytes(rx+tx); }
    String details() {
        return "合計　"+total()+"\n\n受信　"+bytes(rx)+"\n送信　"+bytes(tx);
    }
    static String bytes(long count) {
        if (count<1000) return count+" B";
        if (count<1_000_000) return String.format(Locale.ROOT,"%.1f KB",count/1000.0);
        if (count<1_000_000_000) return String.format(Locale.ROOT,"%.2f MB",count/1e6);
        return String.format(Locale.ROOT,"%.2f GB",count/1e9);
    }
}
