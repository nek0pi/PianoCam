package studio.piano.cam;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.usb.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.util.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static android.view.Gravity.*;

public class Main extends Activity implements TextureView.SurfaceTextureListener {
    final Handler ui=new Handler(Looper.getMainLooper());
    UsbManager usb;
    Input input;
    Take take;
    CameraManager cm;
    CameraDevice camera;
    CameraCaptureSession session;
    Surface preview;
    TextureView texture;
    VideoMode mode=VideoMode.FHD;
    boolean front,active,opening,live,canUhd;
    long nextScan;
    String lastDevices="";
    int sensor,rotation,generation;
    float zoom=1;
    Range<Float> zoomRange;
    OrientationEventListener orientation;
    TextView status,quality,timer,flip,share,lens;
    ImageView gallery;
    Meter meter;
    View shutter;
    Uri latest;
    String message="Connect Yamaha via USB";
    static final String USB="studio.piano.cam.USB";
    static boolean yamaha(String name){
        String s=name.toLowerCase(Locale.ROOT);
        return s.contains("yamaha") || s.contains("p-125") || s.contains("p125") || s.contains("digital piano");
    }
    int dp(int d){return Math.round(d*getResources().getDisplayMetrics().density);}
    GradientDrawable pill(int color,int radius){
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    FrameLayout root;
    void add(View v,int w,int h,int where,int x,int y){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h),where);
        p.leftMargin=dp(x);p.rightMargin=dp(x);p.topMargin=dp(y);p.bottomMargin=dp(y);
        root.addView(v,p);
    }
    TextView label(String text,int font,int w,int h,int g,int x,int y){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(font);t.setGravity(CENTER);
        t.setTextColor(Color.WHITE);t.setTypeface(Typeface.create("sans-serif-medium",0));
        t.setBackground(pill(0xbe212226,28));add(t,w,h,g,x,y);return t;
    }
    class Meter extends View{
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Meter(){super(Main.this);}
        protected void onDraw(Canvas c){
            float level=input==null?0:input.peak;
            double amount=level==0?0:1+Math.log10(level)/3;
            float step=getWidth()/32f;
            for(int i=0;i<32;i++){
                p.setColor(i>=amount*32?0x77ffffff:i>=30?0xffff544d:i>=26?0xffffcb65:0xff90efbd);
                c.drawRoundRect(i*step,0,(i+0.67f)*step,getHeight(),3,3,p);
            }
        }
    }
    public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
        getWindow().getInsetsController().setSystemBarsBehavior(2);
        root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);setContentView(root);
        usb=getSystemService(UsbManager.class);cm=getSystemService(CameraManager.class);
        texture=new TextureView(this);texture.setSurfaceTextureListener(this);
        add(texture,-1,-1,CENTER,0,0);
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int w=Math.min(r-l,(b-t-dp(150))*9/16);
            if(w<=0) return;
            FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)texture.getLayoutParams();
            if(p.width!=w){p.width=w;p.height=w*16/9;p.gravity=TOP|CENTER_HORIZONTAL;p.topMargin=(b-t-dp(150)-p.height)/2;texture.setLayoutParams(p);}
        });
        status=label(message,14,-2,40,TOP|CENTER_HORIZONTAL,8,51);
        status.setPadding(dp(16),0,dp(16),0);
        status.setOnLongClickListener(v->{
            StringBuilder info=new StringBuilder(status.getText());
            if(input!=null)info.append("\n").append(input.path).append(" ").append(input.rate).append(" Hz");
            if(input!=null)info.append("\nEmpty packets ").append(input.usbPcm.empty).append(" · Bridged ").append(input.usbPcm.repaired);
            for(UsbDevice d:usb.getDeviceList().values()){
                info.append(String.format(Locale.US,"\n%s %04x:%04x",d.getProductName(),d.getVendorId(),d.getProductId()));
                if(d.getVendorId()!=0x0499)continue;
                for(int i=0;i<d.getInterfaceCount();i++){
                    UsbInterface f=d.getInterface(i);
                    info.append("\nInterface ").append(f.getId()).append("/").append(f.getAlternateSetting()).append(" class ").append(f.getInterfaceClass()).append(".").append(f.getInterfaceSubclass());
                    for(int j=0;j<f.getEndpointCount();j++){
                        UsbEndpoint ep=f.getEndpoint(j);
                        info.append(" EP ").append(ep.getAddress()).append(" (").append(ep.getMaxPacketSize()).append(" B)");
                    }
                }
            }
            info.append("\n\n").append(getPreferences(0).getString("audioReport",""));
            boolean direct=getPreferences(0).getBoolean("direct",false);
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("USB audio")
                .setMessage(info.toString()).setPositiveButton("Close",null);
            if(take==null)dialog.setNeutralButton(direct?"Prefer Android USB":"Prefer direct USB",(dlg,which)->{
                getPreferences(0).edit().putBoolean("direct",!direct).apply();
                toast("Reconnect the piano to switch drivers");
            });
            dialog.show();
            return true;
        });
        status.setOnClickListener(v->{if(input==null) scan();});
        meter=new Meter();add(meter,158,6,TOP|CENTER_HORIZONTAL,0,98);
        timer=label("",15,100,34,TOP|CENTER_HORIZONTAL,0,116);
        timer.setBackground(pill(0xffb32e25,20));
        lens=label("1×",16,52,44,BOTTOM|CENTER_HORIZONTAL,0,169);
        lens.setTextColor(0xffffd987);
        lens.setOnClickListener(v->{
            if(zoomRange==null) return;
            zoom=zoom==1 && zoomRange.contains(2f)?2:zoom==2 && zoomRange.contains(.5f)?.5f:1;
            lens.setText(zoom==1?"1×":zoom==2?"2×":"0.5×");repeat();
        });
        flip=label("⟳",32,56,56,BOTTOM|RIGHT,35,71);
        flip.setContentDescription("Switch camera");
        flip.setOnClickListener(v->{if(take==null){front=!front;restart();}});
        gallery=new ImageView(this);gallery.setBackground(pill(0xff292a2d,30));gallery.setClipToOutline(true);
        gallery.setScaleType(ImageView.ScaleType.CENTER_CROP);gallery.setImageResource(android.R.drawable.ic_menu_gallery);
        add(gallery,56,56,BOTTOM|LEFT,35,71);gallery.setContentDescription("Open last video");
        gallery.setOnClickListener(v->{if(latest!=null) send(false);else toast("Record a take first");});
        shutter=new View(this){
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas c){
                float m=getWidth()/2f;
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(4));p.setColor(Color.WHITE);
                c.drawCircle(m,m,m-dp(3),p);
                p.setStyle(Paint.Style.FILL);p.setColor(0xffff5049);
                if(take==null)c.drawCircle(m,m,m-dp(10),p);
                else c.drawRoundRect(m-dp(16),m-dp(16),m+dp(16),m+dp(16),dp(5),dp(5),p);
            }
        };
        add(shutter,84,84,BOTTOM|CENTER_HORIZONTAL,0,57);
        shutter.setOnClickListener(v->record());
        quality=label("FHD · 30 ▴",13,112,38,BOTTOM|CENTER_HORIZONTAL,0,9);
        quality.setOnClickListener(v->{
            if(take!=null || !live)return;
            PopupMenu menu=new PopupMenu(this,quality);
            for(VideoMode option:VideoMode.values()){
                boolean enabled=option==VideoMode.FHD || canUhd;
                menu.getMenu().add(0,option.ordinal(),option.ordinal(),
                    option.name+" · "+option.fps+" fps"+(enabled?"":" (unavailable)"))
                    .setEnabled(enabled).setCheckable(true).setChecked(option==mode);
            }
            menu.getMenu().setGroupCheckable(0,true,true);
            menu.setOnMenuItemClickListener(item->{
                VideoMode selected=VideoMode.values()[item.getItemId()];
                if(selected!=mode && take==null){mode=selected;restart();}
                return true;
            });
            menu.show();
        });
        share=label("Share",14,82,36,BOTTOM|LEFT,22,9);
        share.setOnClickListener(v->send(true));
        String saved=getPreferences(0).getString("last",null);
        if(saved!=null) thumbnail(Uri.parse(saved));
        orientation=new OrientationEventListener(this){
            public void onOrientationChanged(int a){if(a>=0 && (a+15)%90<=30) rotation=((a+45)/90*90)%360;}
        };
        IntentFilter filter=new IntentFilter(USB);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(receiver,filter,RECEIVER_NOT_EXPORTED);
        if(!granted()) requestPermissions(new String[]{"android.permission.CAMERA","android.permission.RECORD_AUDIO"},4);
    }
    boolean granted(){return checkSelfPermission("android.permission.CAMERA")==0 && checkSelfPermission("android.permission.RECORD_AUDIO")==0;}
    void thumbnail(Uri u){
        latest=u;
        new Thread(()->{
            try{Bitmap b=getContentResolver().loadThumbnail(u,new Size(220,220),null);ui.post(()->gallery.setImageBitmap(b));}
            catch(Exception e){ui.post(()->{if(latest==u)latest=null;});}
        }).start();
    }
    void send(boolean sharing){
        Intent i=new Intent(sharing?Intent.ACTION_SEND:Intent.ACTION_VIEW);
        if(sharing)i.setType("video/mp4").putExtra(Intent.EXTRA_STREAM,latest);
        else i.setDataAndType(latest,"video/mp4");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivity(sharing?Intent.createChooser(i,"Share performance"):i);}catch(Exception e){toast("No video app available");}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    final Runnable tick=new Runnable(){
        public void run(){
            if(granted() && SystemClock.uptimeMillis()>=nextScan){
                nextScan=SystemClock.uptimeMillis()+1000;
                Map<String,UsbDevice> devices=usb.getDeviceList();
                if(input!=null && !devices.containsKey(input.device.getDeviceName())) lost(input,"USB disconnected");
                if(input==null && !devices.keySet().toString().equals(lastDevices))scan();
            }
            boolean rec=take!=null,ready=input!=null && input.ready;
            status.setText(ready?"♫   Yamaha  ·  "+input.path+"  ·  "+(input.rate==44100?"44.1":"48")+" kHz":message);
            status.setTextColor(ready?0xffa5f5cd:Color.WHITE);
            timer.setVisibility(rec?0:4);
            if(rec){
                long sec=(System.nanoTime()-take.begin)/1000000000;
                timer.setText(take.stop?"Saving…":String.format(Locale.US,"●  %02d:%02d",sec/60,sec%60));
            }
            shutter.setAlpha(rec || (ready && live)?1:.47f);
            shutter.setContentDescription(rec?"Stop":"Record");
            shutter.invalidate();meter.invalidate();
            flip.setVisibility(rec?4:0);gallery.setVisibility(rec?4:0);share.setVisibility(rec || latest==null?4:0);
            if(active) ui.postDelayed(this,80);
        }
    };
    public void onResume(){super.onResume();active=true;orientation.enable();tick.run();start();}
    void start(){if(active && granted()){open();scan();}else message="Allow camera and audio in Settings";}
    public void onRequestPermissionsResult(int id,String[] p,int[] r){super.onRequestPermissionsResult(id,p,r);start();}
    public void onPause(){
        active=false;orientation.disable();ui.removeCallbacks(tick);
        close();if(input!=null)input.quit=true;input=null;super.onPause();
    }
    public void onDestroy(){unregisterReceiver(receiver);super.onDestroy();}
    final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            if(USB.equals(i.getAction()) && !i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false) && usb.getDeviceList().values().stream().noneMatch(d->d.getVendorId()==0x0499 && usb.hasPermission(d))){message="Tap to allow Yamaha USB";return;}
            if(input!=null && !usb.getDeviceList().containsKey(input.device.getDeviceName())) lost(input,"USB disconnected");
            if(active && granted()) scan();
        }
    };
    void scan(){
        if(input!=null || !active || !granted())return;
        message="Connect Yamaha via USB";
        Map<String,UsbDevice> devices=usb.getDeviceList();
        lastDevices=devices.keySet().toString();
        for(UsbDevice d:devices.values()){
            if(d.getVendorId()!=0x0499)continue;
            if(!usb.hasPermission(d)){
                message="Allow Yamaha USB access";
                usb.requestPermission(d,PendingIntent.getBroadcast(this,0,new Intent(USB).setPackage(getPackageName()),PendingIntent.FLAG_MUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));return;
            }
            message="Opening Yamaha…";
            input=new Input(this,d);input.start();return;
        }
    }
    void lost(Input in,String reason){
        if(input!=in)return;
        in.quit=true;input=null;message=reason+" · Tap to retry";
        if(take!=null){toast("Yamaha disconnected · stopping");stop();}
    }
    void restart(){close();zoom=1;lens.setText("1×");open();}
    void close(){
        generation++;opening=false;live=false;
        if(session!=null)session.close();session=null;
        if(camera!=null)camera.close();camera=null;
        if(preview!=null)preview.release();preview=null;
        if(take!=null)take.stop=true;
    }
    void open(){
        if(!active || !granted() || camera!=null || opening || !texture.isAvailable() || take!=null)return;
        int gen=++generation;
        try{
            for(String id:cm.getCameraIdList()){
                CameraCharacteristics c=cm.getCameraCharacteristics(id);
                if(c.get(CameraCharacteristics.LENS_FACING)!=(front?0:1))continue;
                sensor=c.get(CameraCharacteristics.SENSOR_ORIENTATION);
                zoomRange=c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                canUhd=VideoMode.UHD.supported(c);
                if(!canUhd && mode==VideoMode.UHD){
                    mode=VideoMode.FHD;
                    toast("4K 60 unavailable on this camera · using Full HD");
                }
                quality.setText(mode==VideoMode.FHD?"FHD · 30 ▴":"4K · 60 ▴");
                quality.setContentDescription("Video quality, "+mode.name+", "+mode.fps+" fps");
                opening=true;
                cm.openCamera(id,new CameraDevice.StateCallback(){
                    public void onOpened(CameraDevice d){
                        if(gen!=generation){d.close();return;}
                        camera=d;opening=false;
                        SurfaceTexture st=texture.getSurfaceTexture();
                        st.setDefaultBufferSize(1920,1080);
                        preview=new Surface(st);configure(null);
                    }
                    public void onDisconnected(CameraDevice d){d.close();if(gen==generation)close();}
                    public void onError(CameraDevice d,int e){onDisconnected(d);toast("Camera error "+e);}
                },ui);
                return;
            }
        }catch(Exception e){opening=false;fail(e);}
    }
    void configure(Take t){
        live=false;
        if(session!=null)session.close();
        session=null;
        int gen=generation;
        try{
            ArrayList<OutputConfiguration> outputs=new ArrayList<>();
            outputs.add(new OutputConfiguration(preview));
            if(t!=null){
                // Match USB System.nanoTime() even when sensor timestamps include deep sleep.
                OutputConfiguration video=new OutputConfiguration(t.surface);
                video.setTimestampBase(OutputConfiguration.TIMESTAMP_BASE_MONOTONIC);
                outputs.add(video);
            }
            SessionConfiguration config=new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    outputs,getMainExecutor(),new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    if(gen!=generation || take!=t || (t!=null && t.stop)){s.close();return;}
                    session=s;live=true;repeat();
                }
                public void onConfigureFailed(CameraCaptureSession s){
                    if(gen==generation){toast("Session failed · try FHD");if(t!=null)t.stop=true;}
                }
            });
            CaptureRequest.Builder params=camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            params.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,mode.range);
            config.setSessionParameters(params.build());
            camera.createCaptureSession(config);
        }catch(Exception e){fail(e);if(t!=null)t.stop=true;}
    }
    void repeat(){
        if(session==null || !live)return;
        try{
            CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(preview);
            if(take!=null)b.addTarget(take.surface);
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,mode.range);
            b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            if(zoomRange!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoom);
            session.setRepeatingRequest(b.build(),null,ui);
        }catch(Exception e){fail(e);if(take!=null)stop();}
    }
    void fail(Exception e){Log.e("PianoCam","Capture",e);toast(e.toString());}
    void record(){
        if(take!=null){stop();return;}
        if(input==null || !input.ready){toast(message);scan();return;}
        if(!live){toast("Waiting for camera");return;}
        try{
            take=new Take(this,input,mode,(sensor+(front?-rotation:rotation)+360)%360);
            input.take=take;take.start();configure(take);
        }catch(Exception e){fail(e);}
    }
    void stop(){
        live=false;
        if(session!=null)session.close();session=null;
        if(take!=null)take.stop=true;
    }
    void finished(Take t,Uri u,String error){
        if(t!=take)return;
        take=null;
        if(u!=null){
            getPreferences(0).edit().putString("last",u.toString()).apply();
            thumbnail(u);toast("Saved to Movies/PianoCam");
        }else toast("Take failed · "+error);
        if(active){if(camera!=null)configure(null);else open();}
    }
    public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){open();}
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){close();return true;}
    public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
    public void onSurfaceTextureUpdated(SurfaceTexture s){}
}
