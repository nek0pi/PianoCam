package studio.piano.cam;

import android.graphics.Canvas;
import android.util.*;
import android.os.*;
import java.nio.*;

public class Probe extends Main {
    public void onCreate(Bundle b){
        super.onCreate(b);
        try{
            byte[] desc={9,4,3,1,1,1,2,0,0,7,36,1,1,1,1,0,11,36,2,1,2,2,16,1,68,(byte)172,0};
            if(Input.rate(desc,3,1)!=44100 || Input.rate(desc,3,0)!=0)throw new Exception("Descriptor parsing");
            Input i=new Input(this,null);i.rate=44100;
            VideoMode mode=getIntent().getBooleanExtra("uhd",false)?VideoMode.UHD:VideoMode.FHD;
            for(String id:cm.getCameraIdList())Log.i("Probe",id+" UHD="+VideoMode.UHD.supported(cm.getCameraCharacteristics(id)));
            Take t=new Take(this,i,mode,90);
            int samples=44100/mode.fps;
            i.take=t;t.start();
            new Thread(()->{
                try{
                    Log.i("Probe","sleepUs="+((SystemClock.elapsedRealtimeNanos()-System.nanoTime())/1000));
                    // USB starts before the camera session is configured.
                    for(int n=0;n<25;n++){
                        Thread.sleep(10);
                        i.pcm(new byte[1764],1764);
                    }
                    long begin=System.nanoTime();
                    for(int f=0;f<mode.fps*4;f++){
                        Canvas c=t.surface.lockHardwareCanvas();
                        c.drawColor(0xff112233+f*65536);
                        t.surface.unlockCanvasAndPost(c);
                        ByteBuffer buf=ByteBuffer.allocate(samples*4).order(ByteOrder.LITTLE_ENDIAN);
                        for(int j=0;j<samples;j++){
                            int pos=f*samples+j;
                            // Simulate eight missing 45-frame USB packets.
                            int skip=Math.max(0,Math.min(8,(pos-44100+441)/441));
                            if(skip>0 && pos-44100-(skip-1)*441<45)continue;
                            double x=pos*Math.PI*2/44100;
                            buf.putShort((short)(16000*Math.sin(x*440))).putShort((short)(16000*Math.sin(x*880)));
                        }
                        long wait=(begin+(f+1)*1000000000L/mode.fps-System.nanoTime())/1000000;
                        if(wait>0)Thread.sleep(wait);
                        i.pcm(buf.array(),buf.position());
                    }
                }catch(Exception ex){Log.e("Probe","Generate",ex);}
                t.stop=true;
            }).start();
        }catch(Exception ex){Log.e("Probe","Setup",ex);}
    }
    void start(){}
    void finished(Take t,android.net.Uri u,String error){
        Log.i("Probe","result "+u+" "+error);
        if(u!=null)try{
            Log.i("Probe","burst count="+t.guard.bursts+" repairs="+t.guard.repaired+" frames="+t.frames);
            android.media.MediaExtractor x=new android.media.MediaExtractor();
            x.setDataSource(this,u,null);
            if(x.getTrackCount()!=2)throw new Exception("Missing track");
            for(int n=0;n<x.getTrackCount();n++){
                x.selectTrack(n);
                x.seekTo(0,android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                long start=x.getSampleTime();
                Log.i("Probe","startUs="+start+" "+x.getTrackFormat(n));
                if(start<0 || start>50000)throw new Exception("Bad track start");
                x.unselectTrack(n);
            }
            x.release();
            getContentResolver().delete(u,null,null);
        }catch(Exception e){Log.e("Probe","Read",e);}
        finish();
    }
}
