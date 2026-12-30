package dev.aurardp;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

// ADB test helper. Only match an existing destination, never read credentials
// or certificate decisions from the marker or from an external intent.
final class TrialReconnect {
    static boolean requested(Context context,String address) {
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE)==0) return false;
        File marker=new File(context.getFilesDir(),"stream-trial.once");
        if (!marker.isFile()) return false;
        long age=System.currentTimeMillis()-marker.lastModified();
        String targets;
        try { targets=new String(Files.readAllBytes(marker.toPath()),StandardCharsets.UTF_8).trim(); }
        catch (IOException e) { return false; }
        if (!marker.delete() || age<0 || age>30000 || address.isEmpty()) return false;
        for(String allowed:targets.split(" ")) if(allowed.equalsIgnoreCase(address)) return true;
        return false;
    }
}
