package studio.piano.cam;

import java.io.ByteArrayOutputStream;
import java.nio.*;
import java.util.Arrays;

public final class GuardTest {
    static byte[] waveform(int count){
        ByteBuffer b=ByteBuffer.allocate(count*4).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<count;i++){
            double t=2*Math.PI*i/44100;
            b.putShort((short)(5000*Math.sin(185*t)+2300*Math.sin(293*t)));
            b.putShort((short)(4500*Math.sin(370*t)+3000*Math.sin(440*t)));
        }
        return b.array();
    }
    public static void main(String[] args){
        byte[] good=waveform(33075);
        for(int phase:new int[]{-1,0,1,11,12,45,362,512,1007,1023}){
            ByteArrayOutputStream input=new ByteArrayOutputStream(),out=new ByteArrayOutputStream();
            int last=0;
            if(phase>=0)for(int k=0;k<8;k++){
                int from=4*(8192+phase+441*k);
                input.write(good,last,from-last);last=from+45*4;
            }
            input.write(good,last,good.length-last);
            WaveGuard g=new WaveGuard();
            byte[] x=input.toByteArray();
            for(int i=0;i<x.length;i+=1764)g.add(Arrays.copyOfRange(x,i,Math.min(i+1764,x.length)),out::writeBytes);
            g.finish(out::writeBytes);
            if(out.size()!=good.length || g.repaired!=(phase<0?0:8))throw new AssertionError("phase="+phase+" gaps="+g.repaired);
            if(phase<0 && !Arrays.equals(good,out.toByteArray()))throw new AssertionError("healthy samples changed");
        }
        System.out.println("Intact PCM and nine burst alignments passed");
    }
}
