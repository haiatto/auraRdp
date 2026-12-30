package dev.aurardp;

import org.junit.Test;
import static org.junit.Assert.*;

public class LoginNameTest {
    @Test public void preservesLocalAndUpn() {
        assertEquals(new LoginName("","user"),LoginName.parse(" user ",false));
        assertEquals(new LoginName("","user@example.test"),LoginName.parse("user@example.test",false));
        assertEquals(new LoginName(".","user"),LoginName.parse(".\\user",false));
    }

    @Test public void handlesJapaneseSeparators() {
        for (char sep : new char[]{'\\','¥','￥','＼'})
            assertEquals(new LoginName("LAB","山田"),LoginName.parse("LAB"+sep+"山田",false));
    }

    @Test public void microsoftIsOptInAndPrefixIsNotDuplicated() {
        var expected=new LoginName("MicrosoftAccount","user@example.test");
        assertEquals(expected,LoginName.parse("user@example.test",true));
        assertEquals(expected,LoginName.parse("MicrosoftAccount\\user@example.test",true));
        assertEquals(expected,LoginName.parse("MicrosoftAccount￥user@example.test",false));
    }

    @Test public void refusesAmbiguousNamesBeforeNla() {
        for (String s : new String[]{"\\user","org\\","org\\u\\2"," "})
            assertThrows(IllegalArgumentException.class,()->LoginName.parse(s,false));
        for (String s : new String[]{"user","LAB\\user@example.test","user@","user@@example.test"})
            assertThrows(IllegalArgumentException.class,()->LoginName.parse(s,true));
    }
}
