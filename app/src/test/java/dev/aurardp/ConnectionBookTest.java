package dev.aurardp;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class ConnectionBookTest {
    @Test public void roundTripAndOverwriteOnlyNamedConfiguration() {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("book",0);
        var book=new ConnectionBook(prefs);
        var one=new ConnectionBook.Profile("office",3389,"user",false,true,false,true,1,150,2,2,32,17,true,true);
        var two=new ConnectionBook.Profile("office",3390,"user2",true,false,true,false,2,100,1,0,16,31,false,true);
        assertFalse(two.gpuStream());
        book.save("仕事",one);
        book.save("事務",two);
        assertEquals(one,new ConnectionBook(prefs).profiles().get("仕事"));
        assertEquals(two,new ConnectionBook(prefs).profiles().get("事務"));
        assertEquals(2,book.suggestions().size());
        book.save("仕事",two);
        assertEquals(1,book.suggestions().size());
        assertEquals(two,book.profiles().get("仕事"));
        book.delete("仕事");
        assertEquals(1,book.profiles().size());
    }
    @Test public void oldProfilesDoNotOptInToGpuStreaming() throws Exception {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("oldBook",0);
        var book=new ConnectionBook(prefs);
        book.save("pc",new ConnectionBook.Profile("pc",3389,"",false,true,true,true,1,100,2,0,32,31,false,true));
        var json=new org.json.JSONObject(prefs.getString("pc/pc",""));
        json.remove("gpuStream");
        prefs.edit().putString("pc/pc",json.toString()).apply();
        assertFalse(book.profiles().get("pc").gpuStream());
    }
    @Test public void cacheIsAccountScopedBoundedAndCanBeCleared() throws Exception {
        var root=java.nio.file.Files.createTempDirectory("rdpgfx-test");
        BitmapStore cache=new BitmapStore(root.toFile());
        String first=cache.path("DESK",3389,"domain","one");
        assertEquals(first,cache.path("desk",3389,"domain","one"));
        assertNotEquals(first,cache.path("desk",3390,"domain","one"));
        String other=cache.path("desk",3389,"domain","two");
        assertNotEquals(first,other);
        try (var file=new java.io.RandomAccessFile(first,"rw")) { file.setLength(129L*1024*1024); }
        java.nio.file.Files.write(java.nio.file.Path.of(other),new byte[]{1,2});
        cache.trim();
        assertFalse(new java.io.File(first).exists());
        assertTrue(new java.io.File(other).exists());
        assertTrue(cache.clear());
        assertFalse(new java.io.File(other).exists());
        java.nio.file.Files.delete(root.resolve("rdpgfx-v3"));
        java.nio.file.Files.delete(root);
    }

    @Test public void recentIsBoundedAndHasPriorityOverSavedLabel() {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("book",0);
        var book=new ConnectionBook(prefs);
        for (int i=0;i<22;i++) book.connected(new ConnectionBook.Pc("","pc"+i,3389));
        book.connected(new ConnectionBook.Pc("Name","PC10",3389));
        book.save("work",new ConnectionBook.Profile("pc10",3389,"",false,true,true,true,1,100,2,0,32,31,false,false));
        var list=new ConnectionBook(prefs).suggestions();
        assertEquals(20,list.size());
        assertEquals("Name  ·  PC10",list.get(0).toString());
        book.clearRecent();
        assertEquals("work  ·  pc10",book.suggestions().get(0).toString());
    }
}
