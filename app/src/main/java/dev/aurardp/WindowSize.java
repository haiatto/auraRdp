package dev.aurardp;

/** RDP display dimensions, in pixels. Preserve the viewport ratio up to 4K. */
record WindowSize(int width,int height) {
    static WindowSize fit(int w,int h) {
        if (w<64 || h<64) return null;
        double max=Math.min(3840.0/Math.max(w,h),2160.0/Math.min(w,h));
        double min=Math.max(320.0/w,240.0/h);
        double scale=Math.min(max,Math.max(1.0,min));
        return new WindowSize(Math.max(320,even(w*scale)),Math.max(240,even(h*scale)));
    }
    private static int even(double value) { return 2*(int)Math.round(value/2); }
}
