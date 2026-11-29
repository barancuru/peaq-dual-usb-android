package tr.curu.peaqsender;

/** 0.44: yeni kareler fps'e kadar, değişmeyen kare yalnız 10/s tekrar. java -ea -cp out tr.curu.peaqsender.KeepAliveTest */
public final class KeepAliveTest {
    public static void main(String[] args) throws Exception {
        // Tek kare, 2 sn, 30 fps: tekrar ~10/s olmalı (eski davranışta 30/s olurdu).
        LiveStreamRunner.Result r=LiveStreamRunner.run((after,stop)->after<1?new LiveStreamRunner.Packet(1,new byte[1000]):null,
            (d,o,n,t)->n,null,30,2,()->false,true);
        LiveStreamRunner.Channel c=r.channels[0];
        assert c.uniqueFrames==1 : "unique "+c.uniqueFrames;
        assert c.repeatedFrames>=15 && c.repeatedFrames<=23 : "repeats "+c.repeatedFrames;
        // Her çağrıda yeni kare, 1 sn, 30 fps: ~30 yeni kare gitmeli (eski sınır 10).
        long[] seq={0};
        LiveStreamRunner.Result f=LiveStreamRunner.run((after,stop)->{try{Thread.sleep(5);}catch(InterruptedException e){throw new java.io.IOException(e);}return new LiveStreamRunner.Packet(++seq[0],new byte[1000]);},
            (d,o,n,t)->n,null,30,1,()->false,true);
        assert f.channels[0].uniqueFrames>=25 && f.channels[0].uniqueFrames<=31 : "fresh "+f.channels[0].uniqueFrames;
        // 0.59 ısı sınırı: 42 °C üstü 20, 40 °C altı tam hız, arada değişmez, bilinmeyen sıcaklık değişmez.
        assert LiveStreamRunner.thermalFps(425,30,30)==20 && LiveStreamRunner.thermalFps(410,20,30)==20
            && LiveStreamRunner.thermalFps(410,30,30)==30 && LiveStreamRunner.thermalFps(395,20,30)==30
            && LiveStreamRunner.thermalFps(0,20,30)==20 : "ısı sınırı";
        System.out.println("PASS: keep-alive 10/s on unchanged frame ("+c.repeatedFrames+" in 2 s), fresh frames up to 30 fps ("+f.channels[0].uniqueFrames+" in 1 s)");
    }
}
