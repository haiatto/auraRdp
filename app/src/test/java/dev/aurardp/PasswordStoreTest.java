package dev.aurardp;

import static org.junit.Assert.*;
import java.security.GeneralSecurityException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class PasswordStoreTest {
    @Test public void savedOnlyAfterSuccessAndNeverStoredInClear() throws Exception {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("fixture",0);
        SecretKey key=KeyGenerator.getInstance("AES").generateKey();
        var store=new PasswordStore(prefs,c->key);
        String id=PasswordStore.id("pc",3389,"","user");
        char[] original=" 日本語 🔑 !  ".toCharArray();
        var staged=store.prepare(id,original);
        assertFalse(store.has(id));
        assertFalse(store.any());
        store.save(staged);
        assertTrue(store.has(id));
        assertFalse(prefs.getAll().toString().contains("日本語"));
        assertArrayEquals(original,store.load(id));
        var replacement=store.prepare(id,"replacement".toCharArray());
        assertArrayEquals(original,store.load(id));
        store.save(replacement);
        assertArrayEquals("replacement".toCharArray(),store.load(id));
        store.remove(id);
        assertFalse(store.has(id));
        assertThrows(GeneralSecurityException.class,()->store.load(id));
    }

    @Test public void separateHostsPortsDomainsAndUsers() throws Exception {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("fixture",0);
        SecretKey key=KeyGenerator.getInstance("AES").generateKey();
        var store=new PasswordStore(prefs,c->key);
        String id=PasswordStore.id("pc",3389,"org","me");
        store.save(store.prepare(id,"one".toCharArray()));
        assertTrue(store.has(PasswordStore.id("PC",3389,"org","me")));
        assertFalse(store.has(PasswordStore.id("other",3389,"org","me")));
        assertFalse(store.has(PasswordStore.id("pc",3390,"org","me")));
        assertFalse(store.has(PasswordStore.id("pc",3389,"","me")));
        String second=PasswordStore.id("pc",3389,"org","another");
        assertFalse(store.has(second));
        store.save(store.prepare(second,"two".toCharArray()));
        store.remove(id);
        assertArrayEquals("two".toCharArray(),store.load(second));
        store.removeAll();
        assertFalse(store.any());
    }
}
