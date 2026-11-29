package tr.curu.peaqsender;
public final class StreamPlanTest {
    static void require(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args) {
        for(int rate:new int[]{2,5,10}) {
            StreamPlan plan=StreamPlan.of(rate);
            require(plan.frames<=120 && plan.frames*plan.periodMillis==plan.seconds*1000L);
            require(plan.captureIntervalMillis<plan.periodMillis && plan.budgetMillis>plan.frames*plan.periodMillis);
        }
        require(StreamPlan.of(60).frames==600 && StreamPlan.of(60).seconds==10);
        try {StreamPlan.of(120);throw new AssertionError();}catch(IllegalArgumentException expected){}
        FrameDelivery delivery=new FrameDelivery();
        delivery.select(1);require(delivery.frames==0);delivery.complete();
        delivery.select(1);delivery.complete();delivery.select(4);delivery.complete();delivery.select(5);
        require(delivery.frames==3 && delivery.unique==2); // Selected but incomplete frame 5 is excluded.
        System.out.println("PASS: bounded rate plans and completed unique/repeated source accounting");
    }
}
