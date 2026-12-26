package studio.piano.cam;

import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.util.*;
import java.util.Arrays;

enum VideoMode {
    FHD("Full HD",1920,1080,30,24_000_000),
    UHD("4K",3840,2160,60,90_000_000);

    final Size size;
    final int fps,bitrate;
    final String name;
    final Range<Integer> range;

    VideoMode(String name,int width,int height,int fps,int bitrate){
        this.name=name;
        size=new Size(width,height);
        this.fps=fps;
        this.bitrate=bitrate;
        range=new Range<>(fps,fps);
    }
    MediaFormat format(){
        MediaFormat v=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,size.getWidth(),size.getHeight());
        v.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        v.setInteger(MediaFormat.KEY_BIT_RATE,bitrate);
        v.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
        v.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
        v.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
        return v;
    }
    String encoder(){
        return new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format());
    }
    boolean supported(CameraCharacteristics c){
        StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Range<Integer>[] ranges=c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if(map==null || ranges==null || !Arrays.asList(ranges).contains(range))return false;
        try{
            return Arrays.asList(map.getOutputSizes(MediaCodec.class)).contains(size)
                && map.getOutputMinFrameDuration(MediaCodec.class,size)<=Math.round(1e9/fps)
                && map.getOutputMinFrameDuration(SurfaceTexture.class,FHD.size)<=Math.round(1e9/fps)
                && encoder()!=null;
        }catch(IllegalArgumentException e){return false;}
    }
}
