package dev.aurardp;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/** Private, disposable RDPGFX files. Files are only opened by the RDP worker. */
final class BitmapStore {
    private static final long LIMIT=128L*1024*1024;
    private final File dir;
    BitmapStore(File cache) { dir=new File(cache,"rdpgfx-v3"); }
    String path(String host,int port,String domain,String user) {
        if (!dir.isDirectory() && !dir.mkdirs()) return "";
        String account=PasswordStore.id(host,port,domain,user).replace('/','_').replace('+','-');
        return new File(dir,account+".bin").getAbsolutePath();
    }
    private File[] entries() {
        File[] files=dir.listFiles(f->f.isFile() && f.getName().endsWith(".bin"));
        return files!=null ? files : new File[0];
    }
    boolean clear() {
        boolean ok=true;
        for (File f:entries()) if (!f.delete()) ok=false;
        return ok;
    }
    void trim() {
        File[] files=entries();
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        long remaining=LIMIT;
        for (File f:files) {
            long size=f.length();
            if (size>remaining) {
                if (!f.delete()) remaining=0;
            } else remaining-=size;
        }
    }
}
