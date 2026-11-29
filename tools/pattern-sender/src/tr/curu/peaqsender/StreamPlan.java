package tr.curu.peaqsender;

/** Allowlisted bounded live tests, with source sampling faster than delivery. */
public final class StreamPlan {
    public final int fps,frames,seconds;
    public final long periodMillis,captureIntervalMillis,budgetMillis;
    private StreamPlan(int rate) {
        fps=rate;seconds=rate>=10?10:20;frames=rate*seconds;
        periodMillis=1000/rate;captureIntervalMillis=500/rate;budgetMillis=seconds*1000L+2000;
    }
    public static StreamPlan of(int fps) {
        if(fps!=2 && fps!=5 && fps!=10 && fps!=60)throw new IllegalArgumentException("Unsupported live test rate");
        return new StreamPlan(fps);
    }
}
