package studio.piano.cam;

import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

final class Take extends Thread {
    final Main main;
    final Input input;
    final int rate;
    final MediaCodec[] codec=new MediaCodec[2];
    final int[] tracks={-1,-1};
    final boolean[] done=new boolean[2];
    final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(512);
    final ArrayDeque<byte[]> encodedInput=new ArrayDeque<>();
    final WaveGuard guard;
    final ArrayList<Sample> pending=new ArrayList<>();
    Surface surface;
    MediaMuxer mux;
    Uri uri;
    boolean started,wroteVideo,wroteAudio;
    volatile boolean stop,overflow;
    volatile long firstAudio;
    long frames,origin;
    final long begin=System.nanoTime();
    Take(Main m,Input in,VideoMode mode,int orientation) throws Exception{
        main=m; input=in; rate=in.rate;
        guard=rate==44100 && (in.device==null || in.device.getProductId()==0x1718)?new WaveGuard():null;
        try{
            MediaFormat v=mode.format();
            String encoder=mode.encoder();
            if(encoder==null)throw new Exception("No compatible video encoder");
            MediaFormat a=MediaFormat.createAudioFormat("audio/mp4a-latm",rate,2);
            a.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            a.setInteger(MediaFormat.KEY_BIT_RATE,320000);
            for(int i=0;i<2;i++){
                MediaFormat f=i==0?v:a;
                codec[i]=i==0?MediaCodec.createByCodecName(encoder):MediaCodec.createEncoderByType(f.getString(MediaFormat.KEY_MIME));
                codec[i].configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                if(i==0) surface=codec[i].createInputSurface();
                codec[i].start();
            }
            ContentValues cv=new ContentValues();
            cv.put("_display_name","Piano_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+".mp4");
            cv.put("mime_type","video/mp4");
            cv.put("relative_path","Movies/PianoCam");
            cv.put("is_pending",1);
            uri=m.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,cv);
            try(ParcelFileDescriptor fd=m.getContentResolver().openFileDescriptor(uri,"rw")){
                mux=new MediaMuxer(fd.getFileDescriptor(),0);
            }
            mux.setOrientationHint(orientation);
        }catch(Exception e){release(false);throw e;}
    }
    synchronized void audio(byte[] data,int n,long now){
        if(stop) return;
        if(firstAudio==0) firstAudio=now/1000-n*250000L/rate;
        for(int i=0;i<n;i+=2048)
            if(!queue.offer(Arrays.copyOfRange(data,i,Math.min(i+2048,n)))) overflow=true;
    }
    void enqueue(byte[] bytes){
        for(int start=0;start<bytes.length;start+=2048)
            encodedInput.add(start==0 && bytes.length<=2048?bytes:Arrays.copyOfRange(bytes,start,Math.min(start+2048,bytes.length)));
    }
    static class Sample{
        int kind;
        byte[] bytes;
        MediaCodec.BufferInfo info;
        Sample(int k,ByteBuffer b,MediaCodec.BufferInfo bi){
            kind=k; info=bi; bytes=new byte[bi.size]; b.get(bytes); bi.offset=0;
        }
    }
    void write(int k,ByteBuffer b,MediaCodec.BufferInfo bi){
        if(bi.presentationTimeUs<origin) return;
        bi.presentationTimeUs-=origin;
        if(k==1 && !wroteAudio && bi.presentationTimeUs>1000000L)
            throw new IllegalStateException("Audio and video clocks disagree");
        mux.writeSampleData(tracks[k],b,bi);
        if(k==0) wroteVideo=true; else wroteAudio=true;
    }
    void drain(int k){
        MediaCodec c=codec[k];
        while(!done[k]){
            MediaCodec.BufferInfo bi=new MediaCodec.BufferInfo();
            int index=c.dequeueOutputBuffer(bi,0);
            if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                tracks[k]=mux.addTrack(c.getOutputFormat());
                if(tracks[0]>=0 && tracks[1]>=0){mux.start();started=true;}
                continue;
            }
            if(index<0) break;
            if(bi.size>0 && (bi.flags&2)==0){
                ByteBuffer b=c.getOutputBuffer(index);
                if(k==0 && origin==0) origin=bi.presentationTimeUs;
                if(started && origin!=0){
                    for(Sample s:pending) write(s.kind,ByteBuffer.wrap(s.bytes),s.info);
                    pending.clear();
                    write(k,b,bi);
                }else pending.add(new Sample(k,b,bi));
            }
            done[k]=(bi.flags&4)!=0;
            c.releaseOutputBuffer(index,false);
        }
    }
    public void run(){
        boolean ok=false,eos=false,flushed=false;
        long deadline=0;
        String error=null;
        try{
            while(!done[0] || !done[1]){
                if(overflow) throw new Exception("Audio encoder fell behind");
                if(!stop && !wroteVideo && System.nanoTime()-begin>7000000000L) throw new Exception("Camera or USB did not start");
                if(stop && deadline==0){
                    codec[0].signalEndOfInputStream();
                    deadline=System.nanoTime()+5000000000L;
                }
                if(deadline!=0 && System.nanoTime()>deadline) throw new Exception("Encoder timeout");
                drain(0);drain(1);
                // Keep prediction off the USB thread. Drain its final block before EOS.
                if(!flushed && encodedInput.size()<8){
                    byte[] block=queue.poll();
                    if(block!=null){
                        if(guard!=null)guard.add(block,this::enqueue);else enqueue(block);
                    }else if(stop){
                        synchronized(this){
                            if(queue.isEmpty()){
                                if(guard!=null)guard.finish(this::enqueue);
                                flushed=true;
                            }
                        }
                    }
                }
                if(!eos && (flushed || !encodedInput.isEmpty())){
                    int index=codec[1].dequeueInputBuffer(1000);
                    if(index>=0){
                        ByteBuffer b=codec[1].getInputBuffer(index);
                        while(encodedInput.peek()!=null && b.remaining()>=encodedInput.peek().length)b.put(encodedInput.remove());
                        int n=b.position();
                        eos=flushed && n==0;
                        codec[1].queueInputBuffer(index,0,n,firstAudio+frames*1000000L/rate,eos?4:0);
                        frames+=n/4;
                    }
                }else if(queue.isEmpty())Thread.sleep(2);
            }
            if(!wroteVideo || !wroteAudio) throw new Exception("No complete take");
            mux.stop();
            String report="Last take · "+input.path+" · "+rate+" Hz\n"+frames+" stereo frames"+
                (guard==null?"":"\n"+guard.bursts+" click bursts · "+guard.repaired+" gaps estimated");
            main.getPreferences(0).edit().putString("audioReport",report).apply();
            ok=true;
        }catch(Exception e){Log.e("PianoCam","Recording",e);error=e.getMessage();}
        input.take=null;
        try{release(ok);}catch(Exception e){ok=false;error=e.toString();}
        Uri result=ok?uri:null;
        String note=error;
        main.runOnUiThread(()->main.finished(this,result,note));
    }
    void release(boolean publish){
        for(MediaCodec c:codec) if(c!=null) c.release();
        if(surface!=null) surface.release();
        if(mux!=null) try{mux.release();}catch(Exception ignored){}
        if(uri==null) return;
        if(publish){
            ContentValues v=new ContentValues();v.put("is_pending",0);
            main.getContentResolver().update(uri,v,null,null);
        }else main.getContentResolver().delete(uri,null,null);
    }
}
