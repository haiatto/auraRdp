package dev.aurardp;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.system.Os;

/** Offline by default. The optional transport test only accepts a loopback endpoint. */
public final class DecoderProbe extends Instrumentation {
    private static native String decode();
    private Bundle args;

    // Synthetic record, isolated from all user entries even on an existing install.
    private void checkPasswordStore() throws Exception {
        var prefs = getTargetContext().getSharedPreferences("probe_only",0);
        var store = new PasswordStore(prefs,PasswordStore::deviceKey);
        String id = PasswordStore.id("fixture.invalid",3389,"","test");
        char[] fixture = " 試験のみ 🔑 ".toCharArray();
        try {
            store.removeAll();
            var staged = store.prepare(id,fixture);
            if (store.has(id)) throw new IllegalStateException("premature save");
            store.save(staged);
            char[] read = new PasswordStore(prefs,PasswordStore::deviceKey).load(id);
            if (!java.util.Arrays.equals(read,fixture)) throw new IllegalStateException("read mismatch");
            java.util.Arrays.fill(read,(char)0);
            store.remove(id);
            if (store.any()) throw new IllegalStateException("delete failed");
        } finally { store.removeAll(); }
    }

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }

    @Override public void onStart() {
        String report;
        try {
            checkPasswordStore();
            if (args != null && "true".equals(args.getString("storeOnly"))) {
                report = "PASS AndroidKeyStore";
            } else if (args != null && args.containsKey("testport")) {
                int port = Integer.parseInt(args.getString("testport"));
                String fp = args.getString("testfp");
                String home = getTargetContext().getDir("synthetic",0).getAbsolutePath();
                String token = args.getString("testtoken");
                if ("true".equals(args.getString("compare"))) {
                    report = "PASS comparison " + new TransportProbe(fp).run(home,port,3,token.toCharArray());
                } else {
                    String standard = new TransportProbe(fp).run(home,port,1,token.toCharArray());
                    String quality = new TransportProbe(fp).run(home,port,2,token.toCharArray());
                    report = "PASS transport " + standard + " / " + quality;
                }
            } else {
                AvcDecoders selected = AvcDecoders.find(1920,1080);
                Os.setenv("AURARDP_AVC_DECODER",selected.hardware(),true);
                Os.setenv("AURARDP_AVC_SOFTWARE",selected.software(),true);
                System.loadLibrary("auraprobe");
                report = decode();
                if (report.startsWith("PASS MediaCodec/HW")) report += " " + selected.hardware();
                if (report.startsWith("PASS MediaCodec/SW")) report += " " + selected.software();
            }
        } catch (Exception | LinkageError error) {
            report = "FAIL " + error;
        }
        Bundle data = new Bundle();
        data.putString("stream","\n" + report + "\n");
        finish(report.startsWith("PASS ") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, data);
    }
}
