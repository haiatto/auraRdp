package dev.aurardp;

import android.net.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.net.InetAddress;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class TailscaleCandidatesTest {
    private static void route(LinkProperties props,String ip,int prefix) throws Exception {
        props.addRoute(RouteInfo.class.getConstructor(IpPrefix.class,InetAddress.class,String.class)
                .newInstance(new IpPrefix(InetAddress.getByName(ip),prefix),null,null));
    }
    private static LinkProperties fixture() throws Exception {
        LinkProperties props=new LinkProperties();
        props.setLinkAddresses(List.of(LinkAddress.class.getConstructor(String.class).newInstance("100.70.1.2/32"),
                LinkAddress.class.getConstructor(String.class).newInstance("fd7a:115c:a1e0::1/128")));
        route(props,"100.70.1.2",32);
        route(props,"100.100.100.100",32);
        route(props,"100.70.1.3",32);
        route(props,"100.64.0.0",10);
        route(props,"100.70.1.4",31);
        route(props,"100.128.0.1",32);
        route(props,"192.0.2.1",32);
        route(props,"0.0.0.0",0);
        return props;
    }
    @Test public void hostRoutesOnly() throws Exception {
        var props=fixture();
        assertEquals(List.of(InetAddress.getByName("100.70.1.3")),TailscaleCandidates.hosts(props));
        props.setDnsServers(List.of(InetAddress.getByName("100.70.1.3")));
        assertTrue(TailscaleCandidates.hosts(props).isEmpty());
    }
    @Test public void displayOnlySafeMagicNames() {
        assertEquals("test-pc",TailscaleCandidates.displayName("Test-PC.example.ts.net."));
        for(String s:List.of("100.70.1.3","test.example.org","bad\nname.example.ts.net","pc.example.ts.net.invalid"))
            assertEquals("",TailscaleCandidates.displayName(s));
    }
    private static TextView find(View v,String name) {
        if(v instanceof TextView t && (name.contentEquals(t.getText()) || name.equals(t.getHint()))) return t;
        if(v instanceof ViewGroup g) for(int i=0;i<g.getChildCount();i++) {
            var item=find(g.getChildAt(i),name);
            if(item!=null) return item;
        }
        return null;
    }
    @Test public void vpnSelectionOnlyFillsHost() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            var activity=controller.get();
            var cm=activity.getSystemService(ConnectivityManager.class);
            var net=cm.getActiveNetwork();
            var caps=ShadowNetworkCapabilities.newInstance();
            shadowOf(cm).setNetworkCapabilities(net,caps);
            shadowOf(cm).setLinkProperties(net,fixture());
            assertNull(TailscaleCandidates.current(activity));
            shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_VPN);
            shadowOf(cm).setNetworkCapabilities(net,caps);
            assertNotNull(TailscaleCandidates.current(activity));
            View root=activity.findViewById(android.R.id.content);
            find(root,"PC 候補").performClick();
            var list=ShadowAlertDialog.getLatestAlertDialog().getListView();
            assertEquals(1,list.getCount());
            assertEquals("Tailscale  ·  100.70.1.3",list.getItemAtPosition(0));
            list.performItemClick(null,0,0);
            assertEquals("100.70.1.3",find(root,"192.168.1.10").getText().toString());
            assertNotNull(find(root,"接続する"));
        }
    }
}
