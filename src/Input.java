package studio.piano.cam;

import android.hardware.usb.*;
import android.media.*;
import android.os.Process;
import android.util.Log;
import java.util.*;

final class Input extends Thread {
    static { System.loadLibrary("piano"); }
    private static native long allocate();
    private static native void destroy(long p);
    private native int stream(long p,int fd,int ep,int size);
    final Main main;
    final UsbDevice device;
    volatile boolean quit,ready;
    volatile float peak;
    volatile int rate;
    volatile String path="Direct";
    volatile Take take;
    long lastPacket=System.nanoTime();
    Input(Main m,UsbDevice d){main=m;device=d;}

    // UAC1 AudioStreaming FORMAT_TYPE_I: stereo signed 16-bit little endian PCM.
    static int rate(byte[] raw,int id,int alt){
        boolean match=false,pcm=false;
        for(int i=0;i+2<=raw.length;){
            int n=raw[i]&255,t=raw[i+1]&255;
            if(n<2 || i+n>raw.length) break;
            if(t==4){
                match=n>=9 && (raw[i+2]&255)==id && (raw[i+3]&255)==alt;
                pcm=false;
            }
            if(match && t==36 && n>=7){
                if(raw[i+2]==1) pcm=raw[i+5]==1 && raw[i+6]==0;
                if(pcm && raw[i+2]==2 && n>=11 && raw[i+3]==1 && raw[i+4]==2 && raw[i+5]==2 && raw[i+6]==16){
                    int count=raw[i+7]&255;
                    if(count==0 && n>=14){
                        for(int r:new int[]{48000,44100}) if(le(raw,i+8)<=r && le(raw,i+11)>=r) return r;
                    }
                    int best=0;
                    for(int j=0;j<count && 11+j*3<=n;j++){
                        int r=le(raw,i+8+j*3);
                        if(r==48000 || r==44100) best=Math.max(best,r);
                    }
                    return best;
                }
            }
            i+=n;
        }
        return 0;
    }
    static int le(byte[] a,int i){return (a[i]&255)|((a[i+1]&255)<<8)|((a[i+2]&255)<<16);}
    void direct() throws Exception {
        UsbDeviceConnection c=main.usb.openDevice(device);
        if(c==null) throw new Exception("USB access denied");
        long pool=allocate();
        UsbInterface claimed=null;
        try{
            byte[] raw=c.getRawDescriptors();
            for(int i=0;i<device.getInterfaceCount();i++){
                UsbInterface f=device.getInterface(i);
                if(f.getInterfaceClass()!=1 || f.getInterfaceSubclass()!=2) continue;
                rate=rate(raw,f.getId(),f.getAlternateSetting());
                if(rate==0) continue;
                for(int j=0;j<f.getEndpointCount();j++){
                    UsbEndpoint ep=f.getEndpoint(j);
                    if(ep.getDirection()!=128 || ep.getType()!=1 || (ep.getAttributes()&48)==16 || ep.getMaxPacketSize()<24) continue;
                    if(!c.claimInterface(f,true)) throw new Exception("USB busy");
                    claimed=f;
                    if(!c.setInterface(f)) throw new Exception("USB alternate setting failed");
                    int addr=ep.getAddress();
                    byte[] hz={(byte)rate,(byte)(rate>>8),0};
                    // Fixed-rate devices can stall SET_CUR and GET_CUR.
                    c.controlTransfer(0x22,1,256,addr,hz,3,300);
                    if(c.controlTransfer(0xa2,129,256,addr,hz,3,300)==3 && (le(hz,0)==44100 || le(hz,0)==48000)) rate=le(hz,0);
                    lastPacket=System.nanoTime();
                    int rc=stream(pool,c.getFileDescriptor(),addr,ep.getMaxPacketSize());
                    if(!quit) throw new Exception("USB stream stopped ("+rc+")");
                    return;
                }
            }
            throw new Exception("No supported stereo USB audio");
        }finally{
            if(claimed!=null) c.releaseInterface(claimed);
            c.close();
            destroy(pool);
        }
    }
    void routed() throws Exception{
        AudioManager am=main.getSystemService(AudioManager.class);
        for(AudioDeviceInfo d:am.getDevices(AudioManager.GET_DEVICES_INPUTS)){
            if((d.getType()!=11 && d.getType()!=22) || !Main.yamaha(d.getProductName().toString())) continue;
            rate=44100;
            if(d.getSampleRates().length>0 && Arrays.stream(d.getSampleRates()).noneMatch(r->r==44100))rate=48000;
            AudioFormat format=new AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
            AudioRecord rec=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.UNPROCESSED).setAudioFormat(format).setBufferSizeInBytes(32768).build();
            try{
                if(!rec.setPreferredDevice(d)) continue;
                rec.startRecording();
                path="Android USB";
                byte[] buf=new byte[rate/100*4];
                while(!quit){
                    int n=rec.read(buf,0,buf.length);
                    AudioDeviceInfo route=rec.getRoutedDevice();
                    if(n<=0)throw new Exception("USB audio read failed");
                    if(route==null || route.getId()!=d.getId()){
                        if(!ready && System.nanoTime()-lastPacket<2200000000L)continue;
                        throw new Exception("Yamaha audio route lost");
                    }
                    if(!pcm(buf,n)) break;
                }
                return;
            }finally{rec.release();}
        }
        throw new Exception("Yamaha stereo unavailable");
    }
    final UsbPcm usbPcm=new UsbPcm();
    boolean bypass;
    boolean packets(byte[] data,int n,int[] sizes){
        if(quit)return false;
        if(rate!=44100 || bypass)return pcm(data,n);
        for(int size:sizes)if(size>48 || (size>0 && size<40)){
            // Other USB service intervals use the unmodified byte stream.
            bypass=true;
            if(usbPcm.pending!=0){
                int bytes=usbPcm.pending*4;
                System.arraycopy(usbPcm.data,UsbPcm.SIDE*4,usbPcm.output,0,bytes);
                if(!deliver(usbPcm.output,bytes,System.nanoTime()-n*250000000L/rate))return false;
            }
            return pcm(data,n);
        }
        if(n==0)return pcm(data,0);
        int bytes=usbPcm.accept(data,sizes);
        if(usbPcm.blocks%500==0){
            Log.i("PianoCam","USB frames="+usbPcm.frames+" empty="+usbPcm.empty+" repaired="+usbPcm.repaired);
            usbPcm.frames=0;
        }
        return bytes==0 || deliver(usbPcm.output,bytes,System.nanoTime()-usbPcm.pending*1000000000L/rate);
    }
    boolean pcm(byte[] data,int n){
        return deliver(data,n,System.nanoTime());
    }
    boolean deliver(byte[] data,int n,long now){
        if(quit) return false;
        if(n==0) return now-lastPacket<600000000L;
        lastPacket=now;
        int max=0;
        for(int i=0;i<n-1;i+=2) max=Math.max(max,Math.abs((data[i+1]<<8)|(data[i]&255)));
        peak=Math.max(peak*.92f,max/32768f);
        ready=true;
        Take t=take;
        if(t!=null) t.audio(data,n,now);
        return true;
    }
    public void run(){
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        try{
            // Give Android time to enumerate the ALSA input before claiming USB.
            if(device.getProductId()==0x1718 && !main.getPreferences(0).getBoolean("direct",false)){
                for(int i=0;i<8 && !quit;i++){
                    try{routed();return;}
                    catch(Exception e){
                        if(ready || quit)throw e;
                        if(i==7)Log.w("PianoCam","Android USB unavailable",e);
                        Thread.sleep(150);
                    }
                }
            }
            if(quit)return;
            path="Direct";
            try{direct();}
            catch(Exception e){
                Log.w("PianoCam","Direct audio",e);
                if(ready || quit) throw e;
                routed();
            }
        }catch(Exception e){
            if(!quit) main.runOnUiThread(()->main.lost(this,e.getMessage()));
        }finally{ready=false;}
    }
}
