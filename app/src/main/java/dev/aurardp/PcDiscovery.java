package dev.aurardp;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

/** A short, user-initiated DNS-SD browse. Resolve only the service the user taps. */
final class PcDiscovery implements NsdManager.DiscoveryListener {
    private final Activity activity;
    private final Consumer<ConnectionBook.Pc> select;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final NsdManager manager;
    private final ArrayAdapter<String> names;
    private final LinkedHashMap<String,NsdServiceInfo> records=new LinkedHashMap<>();
    private final AlertDialog dialog;
    private boolean closed,started,resolving;

    PcDiscovery(Activity activity,Consumer<ConnectionBook.Pc> select) {
        this.activity=activity;
        this.select=select;
        manager=activity.getSystemService(NsdManager.class);
        names=new ArrayAdapter<>(activity,android.R.layout.simple_list_item_1);
        dialog=new AlertDialog.Builder(activity).setTitle("LAN の RDP サービスを検索中…")
                .setAdapter(names,null).setNegativeButton("閉じる",null).create();
        dialog.setOnDismissListener(d->stop());
    }
    void start() {
        dialog.show();
        dialog.getListView().setOnItemClickListener((v,row,i,id)->resolve(records.get(names.getItem(i))));
        if (manager==null) { failed(); return; }
        try {
            manager.discoverServices("_rdp._tcp.",NsdManager.PROTOCOL_DNS_SD,this);
            started=true;
            ui.postDelayed(()->{
                if (closed || resolving) return;
                stopBrowse();
                dialog.setTitle(records.isEmpty() ? "公開中の PC が見つかりません" : "見つかった PC");
                if (records.isEmpty()) Toast.makeText(activity,"公開していない PC は名前か IP で指定してください。",Toast.LENGTH_LONG).show();
            },10000);
        } catch (RuntimeException e) { failed(); }
    }
    void stop() {
        if (closed) return;
        closed=true;
        ui.removeCallbacksAndMessages(null);
        stopBrowse();
        dialog.dismiss();
    }
    private void stopBrowse() {
        if (!started) return;
        started=false;
        try { manager.stopServiceDiscovery(this); } catch (RuntimeException ignored) { }
    }
    private void failed() {
        if (closed) return;
        stop();
        Toast.makeText(activity,"検索できません。PC 名または IP を入力してください。",Toast.LENGTH_LONG).show();
    }
    @SuppressWarnings("deprecation") // API 31–33 support
    private void resolve(NsdServiceInfo info) {
        if (info==null || resolving || closed) return;
        resolving=true;
        stopBrowse();
        dialog.setTitle("接続先を確認中…");
        ui.postDelayed(this::failed,7000);
        try {
            manager.resolveService(info,new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo s,int code) { ui.post(PcDiscovery.this::failed); }
                @Override public void onServiceResolved(NsdServiceInfo s) {
                    ui.post(()->{
                        if (closed) return;
                        if (s.getHost()==null || s.getPort()<1 || s.getPort()>65535) { failed(); return; }
                        stop();
                        select.accept(new ConnectionBook.Pc(s.getServiceName(),s.getHost().getHostAddress(),s.getPort()));
                    });
                }
            });
        } catch (RuntimeException e) { failed(); }
    }
    @Override public void onDiscoveryStarted(String type) {}
    @Override public void onDiscoveryStopped(String type) {}
    @Override public void onStartDiscoveryFailed(String type,int error) { ui.post(()->{ if (started) failed(); }); }
    @Override public void onStopDiscoveryFailed(String type,int error) {}
    @Override public void onServiceFound(NsdServiceInfo info) {
        ui.post(()->{
            if (!started || closed || records.size()>=100) return;
            String name=info.getServiceName();
            if (name!=null && records.put(name,info)==null) names.add(name);
        });
    }
    @Override public void onServiceLost(NsdServiceInfo info) {
        ui.post(()->{
            if (started && records.remove(info.getServiceName())!=null) names.remove(info.getServiceName());
        });
    }
}
