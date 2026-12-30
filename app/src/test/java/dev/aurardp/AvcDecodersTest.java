package dev.aurardp;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

public class AvcDecodersTest {
    @Test public void prioritizeLowLatencyHardwareAndKeepSoftwareFallback() {
        var result = AvcDecoders.choose(List.of(
            new AvcDecoders.Candidate("software",false,true,false),
            new AvcDecoders.Candidate("regular",true,false,false),
            new AvcDecoders.Candidate("realtime",true,false,true),
            new AvcDecoders.Candidate("also-fast",true,false,true)));
        assertEquals("realtime",result.hardware());
        assertEquals("software",result.software());
        assertEquals("MediaCodec",result.label(0));
        assertEquals("HW realtime",result.label(1));
        assertEquals("SW software",result.label(2));
    }

    @Test public void unknownOrMissingDecoderIsNeverLabelledHardware() {
        var result = AvcDecoders.choose(List.of(new AvcDecoders.Candidate("unknown",false,false,true)));
        assertEquals(AvcDecoders.AUTO,result);
        assertEquals("MediaCodec",result.label(1));
        assertEquals("MediaCodec",result.label(2));
        assertEquals("MediaCodec",result.label(-1));
    }
}
