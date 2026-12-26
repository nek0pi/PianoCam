package studio.piano.cam;
import java.io.*;
import java.util.*;
public class Replay {
    public static void main(String[] args)throws Exception{
        WaveGuard g=new WaveGuard();
        try(FileInputStream in=new FileInputStream(args[0]);PrintStream out=new PrintStream(args[1])){
            byte[] b;
            while((b=in.readNBytes(1764)).length>0)g.add(b,out::writeBytes);
            g.finish(out::writeBytes);
        }
        System.out.println("bursts="+g.bursts+" holes="+g.repaired);
    }
}
