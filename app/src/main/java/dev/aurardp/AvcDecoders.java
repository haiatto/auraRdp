package dev.aurardp;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import java.util.ArrayList;
import java.util.List;

/** Only advertise a named decoder as hardware when Android classifies it as such. */
record AvcDecoders(String hardware, String software) {
    static final AvcDecoders AUTO = new AvcDecoders("", "");
    record Candidate(String name, boolean hardware, boolean software, boolean lowLatency) {}

    static AvcDecoders choose(List<Candidate> candidates) {
        Candidate hw = null, sw = null;
        for (Candidate c : candidates) {
            if (c.hardware && (hw == null || (!hw.lowLatency && c.lowLatency))) hw = c;
            if (c.software && !c.hardware && sw == null) sw = c;
        }
        return new AvcDecoders(hw == null ? "" : hw.name, sw == null ? "" : sw.name);
    }

    static AvcDecoders find(int w, int h) {
        List<Candidate> choices = new ArrayList<>();
        MediaCodecInfo[] codecs;
        try {
            codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        } catch (RuntimeException e) { return AUTO; }
        for (MediaCodecInfo codec : codecs) {
            try {
                if (codec.isEncoder() || codec.isAlias()) continue;
                for (String mime : codec.getSupportedTypes()) {
                    if (!mime.equalsIgnoreCase("video/avc")) continue;
                    var caps = codec.getCapabilitiesForType(mime);
                    if (caps.getVideoCapabilities().isSizeSupported(w,h)) {
                        choices.add(new Candidate(codec.getName(),codec.isHardwareAccelerated(),
                                codec.isSoftwareOnly(),caps.isFeatureSupported(
                                        MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)));
                    }
                }
            } catch (RuntimeException ignored) { /* Keep the other device entries. */ }
        }
        return choose(choices);
    }

    String label(int backend) {
        return switch (backend) {
            case 1 -> hardware.isEmpty() ? "MediaCodec" : "HW "+hardware;
            case 2 -> software.isEmpty() ? "MediaCodec" : "SW "+software;
            default -> "MediaCodec";
        };
    }
}
